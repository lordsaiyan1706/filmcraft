package com.filmcraft.camera.session

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.view.Surface
import android.media.ExifInterface
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.filmcraft.camera.capabilities.SizeI
import com.filmcraft.camera.controls.AePlan
import com.filmcraft.camera.controls.RequestPlan
import com.filmcraft.camera.controls.StillNr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Owns the Camera2 device and capture session. All Camera2 callbacks run on a dedicated
 * [HandlerThread]; public suspend functions are serialised by a mutex so open/close/capture can
 * never interleave. The preview stream is consumed by the GPU renderer's SurfaceTexture, so
 * nothing in here ever touches pixels on the preview path.
 */
@Singleton
class Camera2Session @Inject constructor(private val manager: CameraManager) {
    private val thread = HandlerThread("Camera2").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private val mutex = Mutex()

    private val _state = MutableStateFlow<SessionState>(SessionState.Closed)
    val state: StateFlow<SessionState> = _state.asStateFlow()
    private val _live = MutableStateFlow(LiveMetadata())
    val live: StateFlow<LiveMetadata> = _live.asStateFlow()

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var spec: SessionSpec? = null
    private var characteristics: CameraCharacteristics? = null
    private var yuvReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    @Volatile private var plan: RequestPlan? = null
    private var lastTriggerId = 0L

    // Still capture matching: images and results keyed by sensor timestamp.
    // One stash per stream: YUV and RAW frames of a shot share a timestamp.
    private val pendingImages = FrameStash<Image>(keep = 2) { runCatching { it.close() } }
    private val pendingRaw = FrameStash<Image>(keep = 1) { runCatching { it.close() } }

    /** Zero-shutter-lag ring (multi-frame HDR): full-res frames streamed while framing. */
    private val ring = ZslRing<Image>(ZSL_CAPACITY) { runCatching { it.close() } }
    /** Vendor extension session (Night), used instead of [session] when running. */
    private var extSession: CameraExtensionSession? = null
    private var extKeys: Set<CaptureRequest.Key<*>> = emptySet()
    /** The extension still being waited for (images arrive without a matching timestamp). */
    @Volatile private var extStill: CompletableDeferred<Image>? = null
    private val _extensionProgress = MutableStateFlow<Int?>(null)
    /** Progress (0..100) of an extension still being processed, when the camera reports it. */
    val extensionProgress: StateFlow<Int?> = _extensionProgress.asStateFlow()

    @Volatile private var zslMode = ZslMode.OFF
    private val zslEnabled: Boolean get() = zslMode != ZslMode.OFF

    /** Physical sensor the streams are bound to (forced lens), and its characteristics. */
    @Volatile private var physicalId: String? = null
    private var physicalCharacteristics: CameraCharacteristics? = null

    /** For a forced lens, RAW data and DNG metadata must come from that sensor's own result. */
    private val characteristicsCache = java.util.concurrent.ConcurrentHashMap<String, CameraCharacteristics>()

    /**
     * Result and characteristics describing the sensor that produced a RAW frame. With a forced
     * lens that is the bound physical sensor. Otherwise, on a logical camera the HAL may have
     * switched sensors (e.g. 3x via zoom ratio); the frame's active physical id then selects that
     * sensor's characteristics — its CFA layout and colour calibration can differ from the logical
     * camera's (S25 Ultra: main GBRG, ultra-wide/tele GRBG).
     */
    private fun rawSource(result: TotalCaptureResult): Pair<CaptureResult, CameraCharacteristics?> {
        physicalId?.let { id ->
            val r = physicalResult(result, id) ?: result
            return r to (physicalCharacteristics ?: characteristics)
        }
        val active = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull()
        if (active == null || spec?.module?.isLogicalMultiCamera != true) return result to characteristics
        val ch = characteristicsCache.getOrPut(active) { runCatching { manager.getCameraCharacteristics(active) }.getOrNull() ?: return result to characteristics }
        val r = physicalResult(result, active) ?: result
        return r to ch
    }

    /** A physical sensor's own result inside a logical camera's (Android 12+; else none). */
    private fun physicalResult(result: TotalCaptureResult, id: String): CaptureResult? =
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { result.physicalCameraTotalResults[id] }.getOrNull() else null

    // Frame-rate measurement.
    private var fpsWindowStart = 0L
    private var fpsFrames = 0
    private var lastFps = 0f
    private var frameCounter = 0

    /** Opens the camera in [newSpec], closing any current one. Returns the configured streams. */
    suspend fun open(newSpec: SessionSpec): ConfiguredStreams = mutex.withLock {
        closeLocked()
        _state.value = SessionState.Opening(newSpec.lens.key)
        try {
            val dev = openDevice(newSpec.lens.openCameraId)
            device = dev
            characteristics = manager.getCameraCharacteristics(newSpec.lens.openCameraId)
            spec = newSpec
            val streams = if (newSpec.extension != null && android.os.Build.VERSION.SDK_INT >= 31) configureExtension(dev, newSpec, newSpec.extension)
                else configure(dev, newSpec)
            _state.value = SessionState.Active(newSpec.lens.key, newSpec.lens.openCameraId, streams)
            plan?.let { startRepeating(it) }
            streams
        } catch (t: Throwable) {
            Log.e(TAG, "open failed", t)
            closeLocked()
            _state.value = SessionState.Error(describe(t), recoverable = t !is SecurityException)
            throw t
        }
    }

    suspend fun close() = mutex.withLock { closeLocked() }

    /**
     * Turns the zero-shutter-lag stream on or off. While on, full-resolution frames are streamed
     * into [ring] (every other frame) so multi-frame shots need no burst after the press.
     */
    fun setZsl(enabled: Boolean) = setZsl(if (enabled) ZslMode.YUV else ZslMode.OFF)

    /** Chooses what the zero-shutter-lag ring holds (RAW requires a configured RAW stream). */
    fun setZsl(mode: ZslMode) {
        val effective = when {
            extSession != null -> ZslMode.OFF
            mode == ZslMode.RAW && rawReader == null -> ZslMode.YUV
            else -> mode
        }
        if (effective == zslMode) return
        zslMode = effective
        handler.post {
            ring.clear()
            plan?.let { startRepeating(it) }
            redrain()
        }
    }

    /** Frames currently in the ring (diagnostics). */
    val zslFrames: Int get() = ring.size

    /**
     * Takes up to [frames] of the newest mergeable frames from the ring and copies them out of the
     * camera buffers. Returns null when fewer than two are available (e.g. ZSL just started);
     * the caller then takes a normal single shot.
     */
    suspend fun captureZsl(
        stillPlan: RequestPlan, frames: Int, rotationDegrees: Int, lensLabel: String, equivalentFocal: Float?,
    ): BurstCapture? = mutex.withLock {
        val t0 = SystemClock.elapsedRealtime()
        val s = spec ?: return@withLock null
        val picked = ring.takeNewest(frames)
        if (picked.size < 2) {
            picked.forEach { runCatching { it.first.close() } }
            return@withLock null
        }
        val copies = try {
            kotlinx.coroutines.coroutineScope {
                picked.map { (img, _) -> async(Dispatchers.Default) { copyYuv(img) } }.map { it.await() }
            }
        } finally {
            picked.forEach { runCatching { it.first.close() } }
            redrain()
        }
        val (_, m) = picked.first()
        val meta = CaptureMetadata(
            timestampNs = picked.first().first.let { runCatching { it.timestamp }.getOrDefault(0L) },
            wallTimeMs = System.currentTimeMillis(),
            cameraId = s.lens.openCameraId,
            physicalId = m.physicalId,
            lensLabel = lensLabel,
            iso = m.iso,
            exposureTimeNs = m.exposureNs,
            focalLengthMm = m.focalLengthMm,
            equivalentFocalMm = equivalentFocal,
            aperture = m.aperture,
            focusDistance = m.focusDistance,
            flashFired = false,
            rotationDegrees = rotationDegrees,
            mirror = s.module.facing == com.filmcraft.camera.capabilities.Facing.FRONT,
            appliedDrStops = stillPlan.appliedDrStops,
        )
        BurstCapture(copies, meta, SystemClock.elapsedRealtime() - t0)
    }

    /** Current ring content (the VM uses it to pick the merge path). */
    val currentZslMode: ZslMode get() = zslMode

    /**
     * RAW counterpart of [captureZsl]: takes up to [frames] mergeable RAW frames from the ring and
     * extracts each with its own capture result (levels, gains, matrix, noise, shading).
     * Returns null when fewer than two frames are usable.
     */
    suspend fun captureZslRaw(
        stillPlan: RequestPlan, frames: Int, rotationDegrees: Int, lensLabel: String, equivalentFocal: Float?,
    ): RawBurstCapture? = mutex.withLock {
        val t0 = SystemClock.elapsedRealtime()
        val s = spec ?: return@withLock null
        if (zslMode != ZslMode.RAW) return@withLock null
        val picked = ring.takeNewest(frames).filter { it.second.result is TotalCaptureResult }
        val ch = physicalCharacteristics ?: characteristics
        if (picked.size < 2 || ch == null) {
            picked.forEach { runCatching { it.first.close() } }
            return@withLock null
        }
        val extracted = try {
            kotlinx.coroutines.coroutineScope {
                picked.map { (img, m) ->
                    async(Dispatchers.Default) {
                        val (r, c) = rawSource(m.result as TotalCaptureResult)
                        RawExtractor.extract(img, r, c ?: ch)
                    }
                }.map { it.await() }
            }
        } finally {
            picked.forEach { runCatching { it.first.close() } }
            redrain()
        }
        val frames2 = extracted.mapNotNull { (it as? RawExtractor.Result.Ok)?.frame }
        if (frames2.size < 2) return@withLock null
        val (_, m) = picked.first()
        val meta = CaptureMetadata(
            timestampNs = 0, wallTimeMs = System.currentTimeMillis(), cameraId = s.lens.openCameraId, physicalId = m.physicalId,
            lensLabel = lensLabel, iso = m.iso, exposureTimeNs = m.exposureNs, focalLengthMm = m.focalLengthMm,
            equivalentFocalMm = equivalentFocal, aperture = m.aperture, focusDistance = m.focusDistance, flashFired = false,
            rotationDegrees = rotationDegrees, mirror = s.module.facing == com.filmcraft.camera.capabilities.Facing.FRONT,
            appliedDrStops = stillPlan.appliedDrStops,
        )
        RawBurstCapture(frames2, meta, SystemClock.elapsedRealtime() - t0)
    }

    /** Updates the repeating request. Cheap: no session reconfiguration. */
    fun update(newPlan: RequestPlan) {
        plan = newPlan
        handler.post { if (session != null) startRepeating(newPlan) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openDevice(id: String): CameraDevice = suspendCancellableCoroutine { cont ->
        try {
            manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cont.isActive) cont.resume(camera) else camera.close()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cont.isActive) cont.resumeWithException(CameraAccessException(CameraAccessException.CAMERA_DISCONNECTED))
                    else onDeviceLost("Camera disconnected (another app may be using it)", recoverable = true)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    val msg = deviceErrorName(error)
                    if (cont.isActive) cont.resumeWithException(IllegalStateException(msg))
                    else onDeviceLost(msg, recoverable = error != ERROR_CAMERA_DISABLED)
                }
            })
        } catch (t: Throwable) {
            if (cont.isActive) cont.resumeWithException(t)
        }
    }

    private fun onDeviceLost(msg: String, recoverable: Boolean) {
        Log.w(TAG, "device lost: $msg")
        session = null; device = null
        _state.value = SessionState.Error(msg, recoverable)
    }

    /**
     * Configures outputs, trying progressively simpler stream combinations until the HAL accepts
     * one (checked with isSessionConfigurationSupported where available, otherwise by attempting).
     */
    private data class Attempt(val yuv: SizeI?, val raw: SizeI?, val physicalId: String?, val label: String)

    private suspend fun configure(dev: CameraDevice, s: SessionSpec): ConfiguredStreams {
        val attempts = buildList {
            s.physical?.let { p ->
                add(Attempt(p.yuvSize, p.rawSize, p.id, "lens forced"))
                if (p.rawSize != null) add(Attempt(p.yuvSize, null, p.id, "lens forced, RAW not available on this lens"))
            }
            val tag = if (s.physical != null) "lens could not be forced; " else ""
            add(Attempt(s.yuvSize, s.rawSize, null, if (s.physical != null) "${tag}camera chooses the sensor" else "requested"))
            if (s.rawSize != null) add(Attempt(s.yuvSize, null, null, "${tag}without RAW"))
            if (s.yuvSize != null) add(Attempt(s.previewSize, null, null, "${tag}YUV reduced to preview size"))
            add(Attempt(null, null, null, "${tag}preview only"))
        }.distinct()
        val notes = mutableListOf<String>()
        // Each stream layout is tried in Display P3 first when asked, then in the default sRGB.
        val colourOptions = if (s.displayP3) listOf(true, false) else listOf(false)
        for (a in attempts) for (p3 in colourOptions) {
            val yuvR = a.yuv?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.YUV_420_888, YUV_MAX_IMAGES) }
            val rawR = a.raw?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.RAW_SENSOR, RAW_MAX_IMAGES) }
            fun out(surface: Surface) = OutputConfiguration(surface).apply { a.physicalId?.let { setPhysicalCameraId(it) } }
            val outputs = buildList {
                add(out(s.previewSurface))
                yuvR?.let { add(out(it.surface)) }
                rawR?.let { add(out(it.surface)) }
            }
            val ok = try {
                val created = createSession(dev, outputs, p3)
                session = created
                true
            } catch (t: Throwable) {
                Log.w(TAG, "session config '${a.label}' rejected: ${t.message}")
                false
            }
            if (ok) {
                yuvR?.setOnImageAvailableListener({ r -> drain(r, ::routeYuv) }, handler)
                rawR?.setOnImageAvailableListener({ r -> drain(r, ::routeRaw) }, handler)
                yuvReader = yuvR; rawReader = rawR
                physicalId = a.physicalId
                physicalCharacteristics = a.physicalId?.let { runCatching { manager.getCameraCharacteristics(it) }.getOrNull() }
                if (a.label != "requested" && a.label != "lens forced") notes += "Streams: ${a.label}"
                if (s.displayP3 && !p3) notes += "Wide colour (Display P3) not available with this configuration; using sRGB"
                return ConfiguredStreams(s.previewSize, a.yuv, a.raw, notes, a.physicalId, displayP3 = p3)
            }
            yuvR?.close(); rawR?.close()
        }
        throw IllegalStateException("No supported stream configuration")
    }

    /** Whether the running extension accepts zoom-ratio requests (lens changes on a logical camera). */
    val extensionAcceptsZoom: Boolean get() = CaptureRequest.CONTROL_ZOOM_RATIO in extKeys

    /** Sizes [extension] supports on [cameraId], or null if the camera does not offer it. */
    fun extensionSizes(cameraId: String, extension: Int): ExtensionSizes? = if (android.os.Build.VERSION.SDK_INT < 31) null else runCatching {
        val ec = manager.getCameraExtensionCharacteristics(cameraId)
        if (extension !in ec.supportedExtensions) return null
        ExtensionSizes(
            ec.getExtensionSupportedSizes(extension, android.graphics.SurfaceTexture::class.java).map { SizeI(it.width, it.height) },
            ec.getExtensionSupportedSizes(extension, ImageFormat.YUV_420_888).map { SizeI(it.width, it.height) },
        )
    }.getOrNull()

    @android.annotation.TargetApi(31)
    private suspend fun configureExtension(dev: CameraDevice, s: SessionSpec, extension: Int): ConfiguredStreams {
        val ec = manager.getCameraExtensionCharacteristics(s.lens.openCameraId)
        val yuvSize = s.yuvSize ?: error("Extension needs a YUV still size")
        val yuvR = ImageReader.newInstance(yuvSize.width, yuvSize.height, ImageFormat.YUV_420_888, 2)
        val outputs = listOf(OutputConfiguration(s.previewSurface), OutputConfiguration(yuvR.surface))
        val created = try {
            suspendCancellableCoroutine<CameraExtensionSession> { cont ->
                val config = ExtensionSessionConfiguration(extension, outputs, executor, object : CameraExtensionSession.StateCallback() {
                    override fun onConfigured(session: CameraExtensionSession) { if (cont.isActive) cont.resume(session) }
                    override fun onConfigureFailed(session: CameraExtensionSession) {
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("Night mode could not be started"))
                    }
                })
                try { dev.createExtensionSession(config) } catch (t: Throwable) { if (cont.isActive) cont.resumeWithException(t) }
            }
        } catch (t: Throwable) {
            yuvR.close(); throw t
        }
        extSession = created
        // Android 12 cannot list the keys an extension accepts: send none (the extension's defaults).
        extKeys = if (android.os.Build.VERSION.SDK_INT >= 33) runCatching { ec.getAvailableCaptureRequestKeys(extension) }.getOrDefault(emptySet()) else emptySet()
        yuvR.setOnImageAvailableListener({ r -> drain(r, ::routeYuv) }, handler)
        yuvReader = yuvR
        return ConfiguredStreams(s.previewSize, yuvSize, null, emptyList(), extension = extension)
    }

    /** Copies only the keys the extension accepts from a fully planned request. */
    @Suppress("UNCHECKED_CAST")
    @android.annotation.TargetApi(31)
    private fun extensionRequest(dev: CameraDevice, template: Int, p: RequestPlan, target: Surface): CaptureRequest {
        val full = dev.createCaptureRequest(template).apply { addTarget(target); RequestApplier.apply(this, p) }.build()
        val b = dev.createCaptureRequest(template)
        b.addTarget(target)
        for (k in extKeys) full.get(k)?.let { b.set(k as CaptureRequest.Key<Any>, it) }
        return b.build()
    }

    /** Created on first use: the class does not exist before Android 12. */
    @get:android.annotation.TargetApi(31)
    private val extensionCallback by lazy { extensionCallback() }

    @android.annotation.TargetApi(31)
    private fun extensionCallback() = object : CameraExtensionSession.ExtensionCaptureCallback() {
        override fun onCaptureResultAvailable(session: CameraExtensionSession, request: CaptureRequest, result: TotalCaptureResult) {
            liveFrom(result)
        }
        override fun onCaptureStarted(session: CameraExtensionSession, request: CaptureRequest, timestamp: Long) { countFrame() }
    }

    private suspend fun createSession(dev: CameraDevice, outputs: List<OutputConfiguration>, displayP3: Boolean = false): CameraCaptureSession =
        suspendCancellableCoroutine { cont ->
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) { if (cont.isActive) cont.resume(session) }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("onConfigureFailed"))
                }
            })
            if (displayP3 && android.os.Build.VERSION.SDK_INT >= 34) {
                try { config.setColorSpace(android.graphics.ColorSpace.Named.DISPLAY_P3) } catch (t: Throwable) {
                    cont.resumeWithException(IllegalStateException("Display P3 not settable: ${t.message}")); return@suspendCancellableCoroutine
                }
            }
            try {
                val supported = runCatching { dev.isSessionConfigurationSupported(config) }.getOrDefault(true)
                if (!supported) {
                    cont.resumeWithException(IllegalStateException("isSessionConfigurationSupported=false"))
                    return@suspendCancellableCoroutine
                }
                dev.createCaptureSession(config)
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWithException(t)
            }
        }

    private fun startRepeating(p: RequestPlan) {
        if (android.os.Build.VERSION.SDK_INT >= 31) extSession?.let { es ->
            val dev = device ?: return
            val sp = spec ?: return
            runCatching { es.setRepeatingRequest(extensionRequest(dev, CameraDevice.TEMPLATE_PREVIEW, p, sp.previewSurface), executor, extensionCallback) }
                .onFailure { Log.w(TAG, "extension repeating failed: ${it.message}") }
            return
        }
        val dev = device ?: return
        val ses = session ?: return
        val s = spec ?: return
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(s.previewSurface)
            RequestApplier.apply(b, p)
            val ringTarget = when (zslMode) { ZslMode.YUV -> yuvReader?.surface; ZslMode.RAW -> rawReader?.surface; ZslMode.OFF -> null }
            if (ringTarget != null) {
                // Preview every frame, full-resolution frames into the ring every other frame.
                val z = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                z.addTarget(s.previewSurface)
                z.addTarget(ringTarget)
                RequestApplier.apply(z, p)
                if (zslMode == ZslMode.RAW) z.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                if ("ZERO_SHUTTER_LAG" in s.module.noiseReductionModes) z.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG)
                if ("ZERO_SHUTTER_LAG" in s.module.edgeModes) z.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_ZERO_SHUTTER_LAG)
                z.setTag(ZSL_TAG)
                if (p.afTriggerId != 0L && p.afTriggerId != lastTriggerId) {
                    lastTriggerId = p.afTriggerId
                    val t = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    t.addTarget(s.previewSurface)
                    RequestApplier.apply(t, p)
                    t.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                    ses.setRepeatingBurst(listOf(b.build(), z.build()), repeatingCallback, handler)
                    ses.capture(t.build(), repeatingCallback, handler)
                    return
                }
                ses.setRepeatingBurst(listOf(b.build(), z.build()), repeatingCallback, handler)
                return
            }
            if (p.afTriggerId != 0L && p.afTriggerId != lastTriggerId) {
                lastTriggerId = p.afTriggerId
                // Cancel any previous scan, then trigger once; the repeating request keeps AUTO mode.
                val t = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                t.addTarget(s.previewSurface)
                RequestApplier.apply(t, p)
                t.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                ses.setRepeatingRequest(b.build(), repeatingCallback, handler)
                ses.capture(t.build(), repeatingCallback, handler)
                return
            }
            ses.setRepeatingRequest(b.build(), repeatingCallback, handler)
        } catch (t: Throwable) {
            Log.w(TAG, "setRepeatingRequest failed: ${t.message}")
        }
    }

    private val repeatingCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (request.tag == ZSL_TAG) {
                val ts = result.get(CaptureResult.SENSOR_TIMESTAMP)
                val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                val t = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                if (ts != null && iso != null && t != null) {
                    ring.putMeta(
                        ts,
                        FrameMeta(
                            iso, t, result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION) ?: 0, result.get(CaptureResult.CONTROL_ZOOM_RATIO),
                            result.get(CaptureResult.LENS_FOCUS_DISTANCE), result.get(CaptureResult.LENS_APERTURE), result.get(CaptureResult.LENS_FOCAL_LENGTH),
                            runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull(),
                            result = if (zslMode == ZslMode.RAW) result else null,
                        ),
                    )
                }
            }
            countFrame()
            liveFrom(result)
        }
    }

    private fun countFrame() {
        val now = SystemClock.elapsedRealtime()
        if (fpsWindowStart == 0L) fpsWindowStart = now
        fpsFrames++
        if (now - fpsWindowStart >= 1000) {
            lastFps = fpsFrames * 1000f / (now - fpsWindowStart)
            fpsFrames = 0; fpsWindowStart = now
        }
    }

    private fun liveFrom(result: CaptureResult) {
            if (++frameCounter % LIVE_EVERY_N_FRAMES != 0) return
            _live.value = LiveMetadata(
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                frameDurationNs = result.get(CaptureResult.SENSOR_FRAME_DURATION),
                focusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH),
                aperture = result.get(CaptureResult.LENS_APERTURE),
                afState = RequestApplier.afStateName(result.get(CaptureResult.CONTROL_AF_STATE)),
                aeState = RequestApplier.aeStateName(result.get(CaptureResult.CONTROL_AE_STATE)),
                awbState = RequestApplier.awbStateName(result.get(CaptureResult.CONTROL_AWB_STATE)),
                lensMoving = result.get(CaptureResult.LENS_STATE) == CameraMetadata.LENS_STATE_MOVING,
                activePhysicalId = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull(),
                zoomRatio = result.get(CaptureResult.CONTROL_ZOOM_RATIO),
                flashRequired = result.get(CaptureResult.CONTROL_AE_STATE) == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED,
                cameraFps = lastFps,
                aeCompensationIndex = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION) ?: 0,
            )
    }

    /**
     * Captures a still with the same [stillPlan] the preview uses (so exposure and white balance
     * match what the user saw), copies the YUV planes out of the camera buffer immediately and,
     * when configured, writes the DNG. The camera is free again as soon as this returns.
     */
    suspend fun capture(
        stillPlan: RequestPlan, rotationDegrees: Int, lensLabel: String, equivalentFocal: Float?,
        saveDng: Boolean, rawData: Boolean = false,
    ): CapturedStill =
        mutex.withLock {
            if (android.os.Build.VERSION.SDK_INT >= 31) extSession?.let { es -> return@withLock captureExtension(es, stillPlan, rotationDegrees, lensLabel, equivalentFocal) }
            val t0 = SystemClock.elapsedRealtime()
            val dev = device ?: error("Camera not open")
            val ses = session ?: error("Session not configured")
            val yuvR = yuvReader ?: error("Still stream not available")
            val rawR = if (saveDng || rawData) rawReader else null
            val resumeZsl = zslMode
            if (resumeZsl != ZslMode.OFF) {
                // The still must not land in the ZSL ring.
                zslMode = ZslMode.OFF
                handler.post { ring.clear(); plan?.let { startRepeating(it) } }
            }
            try {
            val s = spec!!
            if (stillPlan.ae == AePlan.ON_AUTO_FLASH || stillPlan.ae == AePlan.ON_ALWAYS_FLASH) runPrecapture(dev, ses, s, stillPlan)

            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            b.addTarget(yuvR.surface)
            rawR?.let { b.addTarget(it.surface) }
            RequestApplier.apply(b, stillPlan.copy(afTriggerId = 0))
            b.set(
                CaptureRequest.NOISE_REDUCTION_MODE,
                when (stillPlan.stillNoiseReduction) {
                    StillNr.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
                    StillNr.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                    StillNr.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
                },
            )
            b.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            if (rawR != null) b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)

            val resultDeferred = CompletableDeferred<TotalCaptureResult>()
            ses.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                    resultDeferred.complete(result)
                }
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                    resultDeferred.completeExceptionally(IllegalStateException("Capture failed (reason ${failure.reason})"))
                }
            }, handler)

            val result = withTimeout(CAPTURE_TIMEOUT_MS) { resultDeferred.await() }
            val ts = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: error("No timestamp")
            val yuvImage = pendingImages.take(ts, CAPTURE_TIMEOUT_MS)
            val rawImage = if (rawR != null) {
                // A missing RAW frame must not lose the photo: save the JPEG and report no DNG.
                try { pendingRaw.take(ts, CAPTURE_TIMEOUT_MS) } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException && t !is kotlinx.coroutines.TimeoutCancellationException) { yuvImage.close(); throw t }
                    Log.e(TAG, "RAW frame for $ts not delivered", t); null
                }
            } else null

            val frame: YuvFrame
            var dng: ByteArray? = null
            try {
                frame = withContext(Dispatchers.Default) { copyYuv(yuvImage) }
            } finally {
                yuvImage.close()
                redrain()
            }
            var raw: RawFrame? = null
            var rawNote: String? = null
            if (rawImage != null) {
                try {
                    if (rawData) {
                        when (val r = withContext(Dispatchers.Default) { rawSource(result).let { (r, c) -> RawExtractor.extract(rawImage, r, c ?: characteristics!!) } }) {
                            is RawExtractor.Result.Ok -> raw = r.frame
                            is RawExtractor.Result.Unavailable -> rawNote = r.reason
                        }
                    }
                    if (saveDng) dng = withContext(Dispatchers.IO) { rawSource(result).let { (r, c) -> writeDng(rawImage, r, c, rotationDegrees) } }
                } catch (t: Throwable) {
                    Log.e(TAG, "RAW handling failed", t)
                    rawNote = t.message ?: t.javaClass.simpleName
                } finally {
                    rawImage.close()
                }
            } else if (rawData) rawNote = "no RAW frame delivered"
            plan?.let { handler.post { startRepeating(it) } }
            val meta = CaptureMetadata(
                timestampNs = ts,
                wallTimeMs = System.currentTimeMillis(),
                cameraId = s.lens.openCameraId,
                physicalId = runCatching { result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) }.getOrNull(),
                lensLabel = lensLabel,
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
                exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH),
                equivalentFocalMm = equivalentFocal,
                aperture = result.get(CaptureResult.LENS_APERTURE),
                focusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
                flashFired = result.get(CaptureResult.FLASH_STATE) == CameraMetadata.FLASH_STATE_FIRED,
                rotationDegrees = rotationDegrees,
                mirror = s.module.facing == com.filmcraft.camera.capabilities.Facing.FRONT,
                appliedDrStops = stillPlan.appliedDrStops,
            )
            CapturedStill(frame, dng, meta, SystemClock.elapsedRealtime() - t0, raw, rawNote)
            } finally {
                if (resumeZsl != ZslMode.OFF) { zslMode = resumeZsl; handler.post { plan?.let { startRepeating(it) } } }
            }
        }

    /** Still through the vendor extension (e.g. Night): the camera's own multi-frame processing. */
    @android.annotation.TargetApi(31)
    private suspend fun captureExtension(
        es: CameraExtensionSession, stillPlan: RequestPlan, rotationDegrees: Int, lensLabel: String, equivalentFocal: Float?,
    ): CapturedStill {
        val t0 = SystemClock.elapsedRealtime()
        val dev = device ?: error("Camera not open")
        val yuvR = yuvReader ?: error("Still stream not available")
        val s = spec!!
        val image = CompletableDeferred<Image>()
        val failed = CompletableDeferred<Unit>()
        var stillResult: TotalCaptureResult? = null
        extStill = image
        _extensionProgress.value = 0
        try {
            es.capture(extensionRequest(dev, CameraDevice.TEMPLATE_STILL_CAPTURE, stillPlan, yuvR.surface), executor, object : CameraExtensionSession.ExtensionCaptureCallback() {
                override fun onCaptureFailed(session: CameraExtensionSession, request: CaptureRequest) { failed.complete(Unit) }
                override fun onCaptureResultAvailable(session: CameraExtensionSession, request: CaptureRequest, result: TotalCaptureResult) { stillResult = result }
                override fun onCaptureProcessProgressed(session: CameraExtensionSession, request: CaptureRequest, progress: Int) { _extensionProgress.value = progress }
            })
            val img = withTimeout(EXTENSION_TIMEOUT_MS) {
                kotlinx.coroutines.selects.select<Image> {
                    image.onAwait { it }
                    failed.onAwait { throw IllegalStateException("Night capture failed") }
                }
            }
            val frame = try { withContext(Dispatchers.Default) { copyYuv(img) } } finally { img.close() }
            val r = stillResult
            val live = _live.value
            val meta = CaptureMetadata(
                timestampNs = 0, wallTimeMs = System.currentTimeMillis(), cameraId = s.lens.openCameraId, physicalId = live.activePhysicalId,
                lensLabel = lensLabel, iso = r?.get(CaptureResult.SENSOR_SENSITIVITY) ?: live.iso,
                exposureTimeNs = r?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: live.exposureTimeNs,
                focalLengthMm = live.focalLengthMm, equivalentFocalMm = equivalentFocal, aperture = live.aperture,
                focusDistance = live.focusDistance, flashFired = false, rotationDegrees = rotationDegrees,
                mirror = s.module.facing == com.filmcraft.camera.capabilities.Facing.FRONT, appliedDrStops = 0,
            )
            return CapturedStill(frame, null, meta, SystemClock.elapsedRealtime() - t0)
        } finally {
            extStill = null
            _extensionProgress.value = null
        }
    }

    private suspend fun runPrecapture(dev: CameraDevice, ses: CameraCaptureSession, s: SessionSpec, p: RequestPlan) {
        val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        b.addTarget(s.previewSurface)
        RequestApplier.apply(b, p.copy(afTriggerId = 0))
        b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
        ses.capture(b.build(), null, handler)
        // Wait (bounded) for AE to leave PRECAPTURE.
        val deadline = SystemClock.elapsedRealtime() + PRECAPTURE_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            kotlinx.coroutines.delay(33)
            val st = _live.value.aeState
            if (st == "CONVERGED" || st == "FLASH_REQUIRED" || st == "LOCKED") break
        }
    }

    /**
     * Acquires every image the reader holds. The listener fires once per new image; if an image
     * could not be acquired then (all buffers in use) it must be picked up later, so the reader
     * is drained on every call and again whenever the app releases images ([redrain]).
     */
    private fun drain(r: ImageReader, sink: (Image) -> Unit) {
        while (true) {
            val img = try { r.acquireNextImage() } catch (t: IllegalStateException) { return } ?: return
            sink(img)
        }
    }

    /** Re-checks the readers after images were released (runs on the camera thread). */
    private fun redrain() = handler.post {
        yuvReader?.let { r -> drain(r, ::routeYuv) }
        rawReader?.let { r -> drain(r, ::routeRaw) }
    }

    private fun routeYuv(img: Image) {
        if (extSession != null) {
            val d = extStill
            if (d == null || !d.complete(img)) img.close()
            return
        }
        if (zslMode == ZslMode.YUV) ring.putFrame(img.timestamp, img) else pendingImages.put(img.timestamp, img)
    }
    private fun routeRaw(img: Image) { if (zslMode == ZslMode.RAW) ring.putFrame(img.timestamp, img) else pendingRaw.put(img.timestamp, img) }

    private fun writeDng(image: Image, result: CaptureResult, sensor: CameraCharacteristics?, rotation: Int): ByteArray {
        // The RAW must be described by the characteristics of the sensor that produced it (colour
        // matrices, calibration, CFA), not necessarily the logical camera's.
        val ch = sensor ?: physicalCharacteristics ?: characteristics ?: error("No characteristics")
        val out = ByteArrayOutputStream(image.width * image.height * 2 + 65536)
        DngCreator(ch, result).use { dng ->
            dng.setOrientation(
                when (rotation) {
                    90 -> ExifInterface.ORIENTATION_ROTATE_90
                    180 -> ExifInterface.ORIENTATION_ROTATE_180
                    270 -> ExifInterface.ORIENTATION_ROTATE_270
                    else -> ExifInterface.ORIENTATION_NORMAL
                },
            )
            dng.writeImage(out, image)
        }
        return out.toByteArray()
    }

    private fun closeLocked() {
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { extSession?.close() }
        extSession = null; extKeys = emptySet()
        extStill?.cancel(); extStill = null
        runCatching { session?.close() }
        runCatching { device?.close() }
        session = null; device = null; spec = null
        physicalId = null; physicalCharacteristics = null
        yuvReader?.close(); rawReader?.close()
        yuvReader = null; rawReader = null
        pendingImages.clear()
        pendingRaw.clear()
        ring.clear()
        lastTriggerId = 0
        fpsWindowStart = 0; fpsFrames = 0
        if (_state.value !is SessionState.Error) _state.value = SessionState.Closed
    }

    private fun describe(t: Throwable): String = when (t) {
        is CameraAccessException -> when (t.reason) {
            CameraAccessException.CAMERA_IN_USE -> "Camera is in use by another app"
            CameraAccessException.MAX_CAMERAS_IN_USE -> "Too many cameras open"
            CameraAccessException.CAMERA_DISABLED -> "Camera disabled by policy"
            CameraAccessException.CAMERA_DISCONNECTED -> "Camera disconnected"
            else -> "Camera error (${t.reason})"
        }
        is SecurityException -> "Camera permission not granted"
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun deviceErrorName(e: Int) = when (e) {
        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "Camera is in use by another app"
        CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "Too many cameras open"
        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "Camera disabled by policy"
        CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "Camera device error"
        CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "Camera service error"
        else -> "Camera error $e"
    }

    companion object {
        private const val TAG = "Camera2Session"
        private const val ERROR_CAMERA_DISABLED = CameraDevice.StateCallback.ERROR_CAMERA_DISABLED
        /** Ring frames plus buffers the camera needs in flight. */
        private const val ZSL_CAPACITY = 6
        private const val YUV_MAX_IMAGES = ZSL_CAPACITY + 4
        private const val ZSL_TAG = "filmcraft.zsl"
        /** Vendor night processing can take several seconds. */
        private const val EXTENSION_TIMEOUT_MS = 20_000L
        /** RAW ring frames plus buffers in flight (RAW ZSL); 2 suffice otherwise but the stream is shared. */
        private const val RAW_MAX_IMAGES = ZSL_CAPACITY + 4
        private const val LIVE_EVERY_N_FRAMES = 2
        private const val CAPTURE_TIMEOUT_MS = 5_000L
        private const val PRECAPTURE_TIMEOUT_MS = 1_500L

        /**
         * Copies a YUV_420_888 [Image] into planar arrays, honouring row and pixel strides (Samsung
         * delivers semi-planar chroma with pixelStride 2). Rows are bulk-copied, then de-interleaved.
         */
        fun copyYuv(image: Image): YuvFrame {
            val w = image.width; val h = image.height
            val planes = image.planes
            val y = ByteArray(w * h)
            val yp = planes[0]; val yBuf = yp.buffer
            if (yp.pixelStride == 1) {
                for (row in 0 until h) {
                    yBuf.position(row * yp.rowStride)
                    yBuf.get(y, row * w, w)
                }
            } else {
                copyStrided(yBuf, yp.rowStride, yp.pixelStride, w, h, y)
            }
            val cw = (w + 1) / 2; val chh = (h + 1) / 2
            val u = ByteArray(cw * chh); val v = ByteArray(cw * chh)
            copyStrided(planes[1].buffer, planes[1].rowStride, planes[1].pixelStride, cw, chh, u)
            copyStrided(planes[2].buffer, planes[2].rowStride, planes[2].pixelStride, cw, chh, v)
            return YuvFrame(w, h, y, u, v)
        }

        private fun copyStrided(buf: java.nio.ByteBuffer, rowStride: Int, pixelStride: Int, w: Int, h: Int, out: ByteArray) {
            val rowBytes = (w - 1) * pixelStride + 1
            val row = ByteArray(rowBytes)
            for (r in 0 until h) {
                val start = r * rowStride
                val avail = minOf(rowBytes, buf.limit() - start)
                if (avail <= 0) break
                buf.position(start)
                buf.get(row, 0, avail)
                var o = r * w
                var i = 0
                while (i < avail) { out[o++] = row[i]; i += pixelStride }
            }
        }
    }
}
