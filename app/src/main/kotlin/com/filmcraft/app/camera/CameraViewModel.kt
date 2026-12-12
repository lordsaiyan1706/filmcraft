package com.filmcraft.app.camera

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.filmcraft.camera.capabilities.CameraCapabilityRepository
import com.filmcraft.camera.capabilities.CameraModule
import com.filmcraft.camera.capabilities.Facing
import com.filmcraft.camera.capabilities.Fmt
import com.filmcraft.camera.capabilities.LensOption
import com.filmcraft.camera.capabilities.LensStrategy
import com.filmcraft.camera.capabilities.SizeI
import com.filmcraft.camera.controls.CaptureControls
import com.filmcraft.camera.controls.ExposureMode
import com.filmcraft.camera.controls.ExposureScales
import com.filmcraft.camera.controls.FlashMode
import com.filmcraft.camera.controls.FocusMode
import com.filmcraft.camera.controls.Metering
import com.filmcraft.camera.controls.MeteringMapper
import com.filmcraft.camera.controls.NormPoint
import com.filmcraft.camera.controls.RecipeCaptureInputs
import com.filmcraft.camera.controls.RequestPlan
import com.filmcraft.camera.controls.RequestPlanner
import com.filmcraft.camera.perf.CaptureTiming
import com.filmcraft.camera.perf.PerformanceMonitor
import com.filmcraft.app.validation.CaptureLog
import com.filmcraft.app.validation.CaptureRecord
import com.filmcraft.camera.perf.BenchmarkResult
import com.filmcraft.camera.session.Camera2Session
import com.filmcraft.camera.session.CapturedStill
import com.filmcraft.camera.session.SessionSpec
import com.filmcraft.camera.session.PhysicalTarget
import com.filmcraft.camera.session.ExtensionSizes
import android.hardware.camera2.CameraExtensionCharacteristics
import com.filmcraft.recipe.DynamicRange
import com.filmcraft.camera.session.SessionState
import com.filmcraft.camera.session.LensCheck
import com.filmcraft.camera.session.LensVerifier
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.SpatialParams
import com.filmcraft.gpu.OverlayOptions
import com.filmcraft.gpu.PreviewRenderer
import com.filmcraft.gpu.StillInput
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.gpu.StillOutput
import com.filmcraft.gpu.RawInput
import com.filmcraft.engine.raw.DenoiseParams
import com.filmcraft.engine.raw.ExposureMatch
import com.filmcraft.engine.raw.RawDevelop
import com.filmcraft.engine.hdr.HdrMode
import com.filmcraft.engine.hdr.HdrPlanner
import com.filmcraft.engine.hdr.TileAligner
import com.filmcraft.engine.hdr.FrameSelector
import kotlinx.coroutines.async
import com.filmcraft.camera.session.BurstCapture
import com.filmcraft.camera.session.RawBurstCapture
import com.filmcraft.camera.session.ZslMode
import com.filmcraft.camera.session.YuvFrame
import com.filmcraft.engine.raw.RawQuad
import com.filmcraft.engine.raw.RawMetadata
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.hdr.BurstMerge
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.HalAwb
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.recipe.RenderContext
import com.filmcraft.recipe.WbHalSupport
import com.filmcraft.recipe.WbPlan
import com.filmcraft.recipe.WhiteBalancePlanner
import com.filmcraft.storage.AppSettings
import com.filmcraft.storage.ExportMetadata
import com.filmcraft.storage.PhotoExporter
import com.filmcraft.storage.SettingsRepository
import com.filmcraft.storage.StorageEstimator
import com.filmcraft.storage.recipes.ImportResult
import com.filmcraft.storage.recipes.LutCache
import com.filmcraft.storage.recipes.RecipeStore
import com.filmcraft.storage.sources.SourceInfo
import com.filmcraft.storage.sources.SourceStore
import com.filmcraft.recipe.RecipeOps
import com.filmcraft.recipe.RecipeValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/** Everything needed to render a frame: compiled recipe + baked LUT + the capture plan it matches. */
/** [full]: 65³ LUT used for photographs; otherwise a fast 33³ preview while a slider moves. */
private data class Look(val key: LookKey, val lut: Lut3D, val spatial: SpatialParams, val full: Boolean, val color: com.filmcraft.engine.pipeline.ColorParams)
/** A look depends only on the compiled parameters (not on a recipe's name or metadata). */
private data class LookKey(val color: com.filmcraft.engine.pipeline.ColorParams, val spatial: SpatialParams)
private data class Applied(val plan: RequestPlan, val look: Look, val recipe: Recipe)

@HiltViewModel
class CameraViewModel @Inject constructor(
    private val context: Context,
    private val capabilities: CameraCapabilityRepository,
    private val session: Camera2Session,
    private val preview: PreviewRenderer,
    private val still: StillRenderer,
    private val exporter: PhotoExporter,
    private val settingsRepo: SettingsRepository,
    private val storage: StorageEstimator,
    private val perf: PerformanceMonitor,
    private val captureLog: CaptureLog,
    private val recipes: RecipeStore,
    private val lutCache: LutCache,
    private val sources: SourceStore,
    private val shutterFeedback: ShutterFeedback,
    private val gallery: com.filmcraft.app.gallery.GalleryRepository,
) : ViewModel() {

    private val _shutterEvents = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    /** Emits once per accepted shutter press (drives the viewfinder blackout). */
    val shutterEvents: kotlinx.coroutines.flow.SharedFlow<Unit> = _shutterEvents

    private val _ui = MutableStateFlow(CameraUiState())
    val ui: StateFlow<CameraUiState> = _ui.asStateFlow()

    val benchmarkRemaining: StateFlow<Int> = perf.benchmarkRemaining
    val benchmarks: StateFlow<List<BenchmarkResult>> = perf.benchmarks

    val viewfinder: StateFlow<ViewfinderInfo> = combine(session.live, preview.histogram, perf.snapshot) { live, hist, p ->
        ViewfinderInfo(live, hist, p)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ViewfinderInfo())

    private var lensVerifier: LensVerifier? = null
    private var resumed = false
    private var settingsLoaded = false
    private var surfaceReady = false
    private var permissionGranted = false
    private var openedCameraId: String? = null
    private var openJob: Job? = null
    private var bakeJob: Job? = null
    private var cameraSurface: Surface? = null
    private var deviceOrientation = 0
    private var triggerCounter = 0L
    @Volatile private var applied: Applied? = null
    private var lookCache: Look? = null
    private val processing = Semaphore(1)
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    init {
        viewModelScope.launch { session.state.collect { st -> _ui.update { it.copy(session = st) } } }
        viewModelScope.launch {
            settingsRepo.settings.collect { s -> onSettings(s) }
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { recipes.ensureLoaded() }
            recipes.loadWarnings.firstOrNull()?.let { notify(it, 6000) }
            combine(recipes.user, recipes.favoriteBuiltIns) { _, _ -> recipes.all() }.collect { lib ->
                val id = _ui.value.settings.activeRecipeId
                val active = recipes.byId(id) ?: BuiltInRecipes.DEFAULT
                val changed = active != _ui.value.recipe
                _ui.update { it.copy(library = lib, recipe = active) }
                if (changed) refresh()
            }
        }
        viewModelScope.launch {
            rawGpu = runCatching { still.supportsRaw() }.getOrDefault(false)
            gpuMaxTexture = runCatching { still.maxTextureSize() }.getOrDefault(gpuMaxTexture)
            _ui.update { it.copy(rawDevelopmentAvailable = rawDevOk(it.module), hdrAvailable = hdrPossible()) }
        }
        viewModelScope.launch(Dispatchers.Default) { shutterFeedback.prepare() }
        // Last photo for the gallery button (from earlier sessions too).
        viewModelScope.launch {
            val newest = runCatching { gallery.items().firstOrNull() }.getOrNull() ?: return@launch
            val thumb = gallery.thumbnail(newest.key, THUMB_PX)
            if (_ui.value.lastPhotoUri == null) _ui.update { it.copy(lastPhotoUri = newest.key, lastThumb = thumb) }
        }
        viewModelScope.launch { session.extensionProgress.collect { p -> _ui.update { it.copy(nightProgress = p) } } }
        viewModelScope.launch { loadLenses() }
        viewModelScope.launch { samplePerformance() }
        viewModelScope.launch {
            session.live.collect { live ->
                val v = lensVerifier ?: return@collect
                if (_ui.value.session !is SessionState.Active) return@collect
                val d = v.onResult(live.activePhysicalId, SystemClock.elapsedRealtime())
                if (d.check != _ui.value.lensCheck) _ui.update { it.copy(lensCheck = d.check) }
                if (d.zoomChanged) refresh()
            }
        }
        registerThermal()
    }

    // ---------------------------------------------------------------- lifecycle / surfaces

    fun onPermission(granted: Boolean) {
        permissionGranted = granted
        ensureOpen()
    }

    fun onResume() {
        resumed = true
        ensureOpen()
    }

    fun onPause() {
        resumed = false
        openJob?.cancel()
        viewModelScope.launch { session.close(); openedCameraId = null }
    }

    fun onViewfinderSurface(surface: Surface?, width: Int, height: Int) {
        preview.setOutput(surface, width, height)
        surfaceReady = surface != null
        if (surfaceReady) ensureOpen()
    }

    fun onDeviceOrientation(degrees: Int) {
        deviceOrientation = degrees
    }

    // ---------------------------------------------------------------- lenses

    private suspend fun loadLenses() {
        try {
            val back = capabilities.lensOptions(Facing.BACK)
            val front = capabilities.lensOptions(Facing.FRONT)
            val s = settingsRepo.settings.first()
            val facing = if (back.isNotEmpty()) Facing.BACK else Facing.FRONT
            val list = if (facing == Facing.BACK) back else front
            val lens = list.firstOrNull { it.key == s.lastLensKey } ?: list.firstOrNull { it.label == "1" } ?: list.firstOrNull()
            _ui.update { it.copy(facing = facing, lenses = list, activeLens = lens, hasFront = front.isNotEmpty()) }
            if (lens == null) _ui.update { it.copy(message = "No usable camera found") }
            ensureOpen()
        } catch (t: Throwable) {
            Log.e(TAG, "capability discovery failed", t)
            _ui.update { it.copy(message = "Camera discovery failed: ${t.message}") }
        }
    }

    fun selectLens(index: Int) {
        val lens = _ui.value.lenses.getOrNull(index) ?: return
        if (lens.key == _ui.value.activeLens?.key) return
        // Zoom-only switch on the same logical camera; a forced lens needs its streams rebound.
        val sameDevice = lens.openCameraId == openedCameraId && lens.strategy == LensStrategy.LOGICAL_ZOOM &&
            _ui.value.activeLens?.strategy == LensStrategy.LOGICAL_ZOOM && _ui.value.session is SessionState.Active &&
            !lensForced && !wantsForcedLens(lens) && !_ui.value.night
        _ui.update { it.copy(activeLens = lens, controls = it.controls.copy(focus = FocusMode.Continuous)) }
        startLensCheck(lens)
        viewModelScope.launch { settingsRepo.update { it.copy(lastLensKey = lens.key) } }
        if (sameDevice) {
            // Logical camera: only the zoom ratio changes, the session stays up.
            refresh()
        } else {
            openedCameraId = null
            ensureOpen(force = true)
        }
    }

    fun switchFacing() {
        viewModelScope.launch {
            val newFacing = if (_ui.value.facing == Facing.BACK) Facing.FRONT else Facing.BACK
            val list = capabilities.lensOptions(newFacing)
            if (list.isEmpty()) return@launch
            val lens = list.firstOrNull { it.label == "1" } ?: list.first()
            _ui.update { it.copy(facing = newFacing, lenses = list, activeLens = lens, controls = it.controls.copy(focus = FocusMode.Continuous)) }
            openedCameraId = null
            ensureOpen(force = true)
        }
    }

    private fun ensureOpen(force: Boolean = false) {
        val lens = _ui.value.activeLens ?: return
        if (!resumed || !surfaceReady || !permissionGranted) return
        if (!force && openedCameraId == lens.openCameraId && _ui.value.session is SessionState.Active) return
        openJob?.cancel()
        openJob = viewModelScope.launch {
            try {
                openLens(lens)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                Log.e(TAG, "open failed", t)
                _ui.update { it.copy(message = (it.session as? SessionState.Error)?.message ?: "Could not open camera: ${t.message}") }
            }
        }
    }

    private suspend fun openLens(lens: LensOption) {
        val module = capabilities.module(lens.openCameraId) ?: error("Unknown camera ${lens.openCameraId}")
        val nightSizes = withContext(Dispatchers.IO) { session.extensionSizes(lens.openCameraId, CameraExtensionCharacteristics.EXTENSION_NIGHT) }
            ?.takeIf { it.yuv.isNotEmpty() && it.preview.isNotEmpty() }
        _ui.update { it.copy(nightAvailable = nightSizes != null) }
        if (_ui.value.night && nightSizes == null) {
            _ui.update { it.copy(night = false) }
            notify("Night is not available on this lens", 3000)
        }
        if (_ui.value.night && nightSizes != null) { openNight(lens, module, nightSizes); return }
        val st = preview.cameraTexture()
        val previewSize = choosePreviewSize(module)
        val rotated = module.sensorOrientation % 180 != 0
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        preview.setInput(previewSize.width, previewSize.height, rotated)
        val surface = cameraSurface ?: Surface(st).also { cameraSurface = it }
        val settings = _ui.value.settings
        val rawWanted = settings.rawEnabled || settings.rawProcessing
        val rawAvailable = module.supportsRaw && module.stream(Fmt.RAW_SENSOR) != null
        val yuv = chooseStillSize(module)
        val raw = if (rawWanted && rawAvailable) module.stream(Fmt.RAW_SENSOR)?.max else null
        // Tele / non-main sensors behind a logical camera: bind the streams to the sensor itself.
        val physicalModule = if (wantsForcedLens(lens)) capabilities.module(lens.sensorId) else null
        val physical = physicalModule?.takeIf { pm -> pm.stream(Fmt.PRIVATE)?.sizes?.contains(previewSize) == true }?.let { pm ->
            PhysicalTarget(
                pm.id, chooseStillSize(pm),
                if (rawWanted && pm.supportsRaw) pm.stream(Fmt.RAW_SENSOR)?.max else null,
            )
        }
        _ui.update {
            it.copy(module = module, rawAvailable = rawAvailable, previewAspect = previewAspect(previewSize, rotated),
                rawDevelopmentAvailable = rawDevOk(module), hdrAvailable = hdrPossible(), device = device)
        }
        lensForced = physical != null // assume success while opening; corrected below
        // Plan first so the session starts streaming with the right settings.
        refresh(applyNow = true)
        val wantP3 = settings.wideColor && "DISPLAY_P3" in module.colorSpaceProfiles
        val streams = session.open(SessionSpec(lens, module, surface, previewSize, yuv, raw, physical, displayP3 = wantP3))
        wideColorActive = streams.displayP3
        _ui.update { it.copy(wideColorActive = streams.displayP3) }
        openedCameraId = lens.openCameraId
        lensForced = streams.physicalId != null && streams.physicalId == lens.sensorId
        if (lensForced) {
            lensVerifier = null
            val rawOk = physicalModule?.supportsRaw == true && streams.raw != null
            _ui.update { it.copy(lensCheck = LensCheck.Direct, rawAvailable = if (rawWanted) rawOk else (physicalModule?.supportsRaw == true)) }
        } else if (lensVerifier?.lensKey != lens.key) startLensCheck(lens)
        if (streams.notes.isNotEmpty()) notify(streams.notes.joinToString(), 5000)
        refresh()
    }

    /** Opens [lens] in the vendor Night extension: Samsung's multi-frame result, our look on top. */
    private suspend fun openNight(lens: LensOption, module: CameraModule, sizes: ExtensionSizes) {
        val st = preview.cameraTexture()
        fun pick(list: List<SizeI>, maxW: Int) = list.filter { abs(it.aspect - 4.0 / 3.0) < 0.01 && it.width <= maxW }.maxByOrNull { it.pixels }
            ?: list.filter { it.width <= maxW }.maxByOrNull { it.pixels } ?: list.minBy { it.pixels }
        val previewSize = pick(sizes.preview, 1920)
        val yuv = pick(sizes.yuv, Int.MAX_VALUE)
        val rotated = module.sensorOrientation % 180 != 0
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        preview.setInput(previewSize.width, previewSize.height, rotated)
        val surface = cameraSurface ?: Surface(st).also { cameraSurface = it }
        lensForced = false; wideColorActive = false
        _ui.update { it.copy(module = module, rawAvailable = false, wideColorActive = false, previewAspect = previewAspect(previewSize, rotated)) }
        refresh(applyNow = true)
        session.open(SessionSpec(lens, module, surface, previewSize, yuv, null, extension = CameraExtensionCharacteristics.EXTENSION_NIGHT))
        openedCameraId = lens.openCameraId
        lensVerifier = null
        _ui.update { it.copy(lensCheck = LensCheck.Direct) }
        if (lens.strategy == LensStrategy.LOGICAL_ZOOM && kotlin.math.abs(lens.zoomRatio - 1f) > 0.05f && !session.extensionAcceptsZoom) {
            notify("Night on this camera does not accept zoom: it shoots at 1×", 4000)
        }
        refresh()
    }

    /** Switches Night mode (reopens the camera). */
    fun toggleNight() {
        if (!_ui.value.nightAvailable && !_ui.value.night) return
        _ui.update { it.copy(night = !it.night, controls = it.controls.copy(exposureMode = ExposureMode.AUTO, flash = FlashMode.OFF), manualParam = null) }
        openedCameraId = null
        ensureOpen(force = true)
    }

    private fun previewAspect(size: SizeI, rotated: Boolean): Float =
        if (rotated) size.height.toFloat() / size.width else size.width.toFloat() / size.height

    /**
     * 4:3 preview stream no larger than ~1920x1440, or 1440x1080 on light-tier phones (GPU cost
     * scales with this: look, peaking, zebra and histogram run on every preview frame).
     */
    private fun choosePreviewSize(m: CameraModule): SizeI {
        val sizes = (m.stream(Fmt.PRIVATE)?.sizes ?: m.stream(Fmt.YUV_420_888)?.sizes).orEmpty()
        val (maxW, maxH) = if (device.tier == com.filmcraft.app.device.DeviceProfile.Tier.LOW) 1440 to 1080 else 1920 to 1440
        val fourThree = sizes.filter { abs(it.aspect - 4.0 / 3.0) < 0.01 && it.width <= maxW && it.height <= maxH }
        return fourThree.maxByOrNull { it.pixels }
            ?: sizes.filter { it.width <= maxW }.minByOrNull { abs(it.aspect - 4.0 / 3.0) * 10 - it.pixels / 1e7 }
            ?: SizeI(1440, 1080)
    }

    /**
     * Largest 4:3 YUV size for processed stills (default sensor mode) that this phone can process:
     * within its memory tier and the GPU's texture limit. Phones that expose 48–200 MP outputs get
     * the largest size inside the budget instead of a frame that would not fit.
     */
    private fun chooseStillSize(m: CameraModule): SizeI? {
        val sizes = m.stream(Fmt.YUV_420_888)?.sizes.orEmpty()
        val fits = sizes.filter { it.pixels <= device.maxStillPixels && it.width <= gpuMaxTexture && it.height <= gpuMaxTexture }
        return fits.filter { abs(it.aspect - 4.0 / 3.0) < 0.01 }.maxByOrNull { it.pixels }
            ?: fits.maxByOrNull { it.pixels }
            ?: sizes.minByOrNull { it.pixels }
    }

    // ---------------------------------------------------------------- settings / recipe

    private fun onSettings(s: AppSettings) {
        val prev = _ui.value.settings
        sources.budgetBytes = s.sourceBudgetMb.toLong() * 1024 * 1024
        if (settingsLoaded && prev.sourceBudgetMb != s.sourceBudgetMb) viewModelScope.launch(Dispatchers.IO) { sources.evict() }
        val recipe = recipes.byId(s.activeRecipeId) ?: BuiltInRecipes.DEFAULT
        _ui.update {
            it.copy(
                settings = s, recipe = recipe,
                controls = it.controls.copy(targetFps = s.targetFps),
                remainingShots = storage.remainingShots(s.avgJpegBytes + if (s.rawEnabled) StorageEstimator.DEFAULT_DNG_BYTES else 0),
            )
        }
        preview.setOverlays(OverlayOptions(focusPeaking = s.focusPeaking, zebra = s.zebra))
        preview.setAnalysisEnabled(s.histogram || (s.rawProcessing && s.hdrMode != "OFF"))
        refresh()
        if (settingsLoaded && prev.rawEnabled != s.rawEnabled) {
            notify(if (s.rawEnabled) "RAW on: each photo also saves a .dng file (preview looks the same)" else "RAW off: JPEG only")
        }
        settingsLoaded = true
        if (settingsLoaded && prev.rawProcessing != s.rawProcessing) {
            notify(if (s.rawProcessing) "RAW development on (beta): photos are developed from sensor data" else "RAW development off")
        }
        if (settingsLoaded && prev.wideColor != s.wideColor && openedCameraId != null) {
            openedCameraId = null
            ensureOpen(force = true)
        }
        // Changing lens forcing only matters (and reopens) when the current lens is affected.
        if (settingsLoaded && prev.forceLenses != s.forceLenses && openedCameraId != null) {
            val lens = _ui.value.activeLens
            if (lens != null && lens.strategy == LensStrategy.LOGICAL_ZOOM && kotlin.math.abs(lens.relativeZoom - 1f) > 0.05f) {
                openedCameraId = null
                ensureOpen(force = true)
            }
        }
        val rawStreamWas = prev.rawEnabled || prev.rawProcessing
        val rawStreamNow = s.rawEnabled || s.rawProcessing
        if (rawStreamWas != rawStreamNow && openedCameraId != null) {
            openedCameraId = null
            ensureOpen(force = true)
        }
    }

    fun selectRecipe(id: String) {
        viewModelScope.launch { settingsRepo.update { it.copy(activeRecipeId = id) } }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepo.update(transform) }
    }

    private fun wbSupport(m: CameraModule): WbHalSupport {
        val modes = m.awbModes.mapNotNull {
            when (it) {
                "AUTO" -> HalAwb.AUTO; "DAYLIGHT" -> HalAwb.DAYLIGHT; "CLOUDY_DAYLIGHT" -> HalAwb.CLOUDY; "SHADE" -> HalAwb.SHADE
                "INCANDESCENT" -> HalAwb.INCANDESCENT; "FLUORESCENT" -> HalAwb.FLUORESCENT; "WARM_FLUORESCENT" -> HalAwb.WARM_FLUORESCENT
                else -> null
            }
        }.toSet()
        val cct = m.colorTemperatureRange?.takeIf { "CCT" in m.colorCorrectionModes }?.let { it.lower.toDouble()..it.upper.toDouble() }
        return WbHalSupport(modes, cct)
    }

    /**
     * Recomputes the capture plan from (module, controls, recipe) and, when the look changes
     * (recipe, applied DR or engine-side WB), re-bakes the LUT. Plan and LUT are applied together
     * so the preview never shows a DR exposure shift without its matching compensation.
     */
    /** True while the camera delivers Display P3 (wide colour) frames. */
    private var wideColorActive = false
    private val inputSpace get() = if (wideColorActive) RgbColorSpace.DISPLAY_P3 else RgbColorSpace.SRGB

    /** Still look for wide colour: P3 in and P3 out (the viewfinder look outputs sRGB for the display). */
    private suspend fun stillLut(pair: Applied): Lut3D {
        if (!wideColorActive) return pair.look.lut
        val compiled = RecipeCompiler.compile(
            pair.recipe,
            RenderContext(appliedDrStops = pair.plan.appliedDrStops, engineWb = _ui.value.wbPlan?.engineCorrection,
                inputSpace = RgbColorSpace.DISPLAY_P3, outputSpace = RgbColorSpace.DISPLAY_P3),
        )
        val key = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
        return withContext(Dispatchers.IO) { lutCache.get(key, Lut3D.DEFAULT_SIZE) }
            ?: withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = BAKE_THREADS) }.also { l ->
                withContext(Dispatchers.IO) { lutCache.put(key, l) }
            }
    }

    /** RAW development metadata for the active output: wide colour converts the matrix to P3. */
    private fun devMeta(m: RawMetadata): RawMetadata = if (!wideColorActive) m else RawMetadata(
        m.width, m.height, m.cfa, m.black, m.white, m.wbGains,
        RgbColorSpace.SRGB.conversionTo(RgbColorSpace.DISPLAY_P3) * m.ccm, m.noise, m.shading,
    )

    /** True while every stream is bound to the selected lens's physical sensor. */
    private var lensForced = false

    /** Lenses behind a logical camera other than its default (1x) sensor are forced physically. */
    private fun wantsForcedLens(lens: LensOption) =
        _ui.value.settings.forceLenses && lens.strategy == LensStrategy.LOGICAL_ZOOM && kotlin.math.abs(lens.relativeZoom - 1f) > 0.05f

    /** Zoom ratio for requests: 1.0 when the sensor is forced (it already gives the lens's view). */
    private fun currentZoom(lens: LensOption): Float =
        if (lensForced) 1f else lensVerifier?.takeIf { it.lensKey == lens.key }?.zoomRatio ?: lens.zoomRatio

    /** Zoom used to map taps into the logical camera's coordinates (the lens's view). */
    private fun meteringZoom(lens: LensOption): Float = if (lensForced) lens.relativeZoom else currentZoom(lens)

    private fun startLensCheck(lens: LensOption?) {
        lensVerifier = lens?.let { LensVerifier(it, SystemClock.elapsedRealtime()) }
        _ui.update { it.copy(lensCheck = if (lens?.strategy == LensStrategy.LOGICAL_ZOOM) LensCheck.Checking else LensCheck.Direct) }
    }

    private fun refresh(applyNow: Boolean = false) {
        val st = _ui.value
        val module = st.module ?: return
        val lens = st.activeLens ?: return
        val recipe = st.activeLook ?: return
        val interactive = st.editing != null
        val wb = WhiteBalancePlanner.plan(recipe.whiteBalance, wbSupport(module))
        val mapper = module.activeArray?.let {
            MeteringMapper(it, module.sensorOrientation, mirrored = module.facing == Facing.FRONT,
                zoomRatio = if (lens.strategy == LensStrategy.LOGICAL_ZOOM) meteringZoom(lens) else 1f)
        }
        val plan = RequestPlanner.plan(
            module, st.controls,
            if (st.night) RecipeCaptureInputs(DynamicRange.DR100, recipe.exposureBias, wb, recipe.texture.noiseReduction, 0)
            else RecipeCaptureInputs(recipe.dynamicRange, recipe.exposureBias, wb, recipe.texture.noiseReduction, HdrPlanner.extraStops(hdrMode(st))), mapper,
            zoomRatio = if (lens.strategy == LensStrategy.LOGICAL_ZOOM) currentZoom(lens) else null,
        )
        _ui.update { it.copy(plan = plan, wbPlan = wb) }
        session.setZsl(
            when {
                hdrMode(st) == HdrMode.OFF -> ZslMode.OFF
                st.settings.rawProcessing && st.rawAvailable && rawDevOk(st.module) -> ZslMode.RAW // RAW-domain merge
                else -> ZslMode.YUV
            },
        )
        // Compiling is cheap (validation + parameter mapping); baking is not.
        val compiled = RecipeCompiler.compile(recipe, RenderContext(appliedDrStops = plan.appliedDrStops, engineWb = wb.engineCorrection, inputSpace = inputSpace))
        val key = LookKey(compiled.color, compiled.spatial)
        val cached = lookCache
        if (cached != null && cached.key == key) {
            bakeJob?.cancel()
            show(cached, plan, recipe)
            return
        }
        // Spatial-only change (grain/sharpness): the colour LUT is unchanged, apply immediately.
        if (cached != null && cached.key.color == key.color) {
            bakeJob?.cancel()
            Look(key, cached.lut, compiled.spatial, cached.full, cached.color).also { lookCache = it; show(it, plan, recipe) }
            return
        }
        if (applyNow && cached != null) session.update(plan)
        bakeJob?.cancel()
        bakeJob = viewModelScope.launch {
            // Coalesce rapid slider events into one bake.
            if (interactive) delay(INTERACTIVE_DEBOUNCE_MS)
            val cacheKey = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
            withContext(Dispatchers.IO) { lutCache.get(cacheKey, Lut3D.DEFAULT_SIZE) }?.let { lut ->
                if (!isActive) return@launch
                Look(key, lut, compiled.spatial, full = true, color = compiled.color).also { lookCache = it; show(it, plan, recipe) }
                return@launch
            }
            if (interactive) {
                // While a slider moves: a 33³ LUT bakes ~8x faster; the full one follows when idle.
                val small = withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, PREVIEW_LUT_SIZE, threads = BAKE_THREADS) }
                if (!isActive) return@launch
                show(Look(key, small, compiled.spatial, full = false, color = compiled.color), plan, recipe)
                delay(FULL_BAKE_IDLE_MS)
            }
            val t0 = SystemClock.elapsedRealtime()
            val lut = withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = BAKE_THREADS) }
            perf.onLutBake(SystemClock.elapsedRealtime() - t0)
            // Cache even if this job was superseded: the result is still valid for its key.
            viewModelScope.launch(Dispatchers.IO) { lutCache.put(cacheKey, lut) }
            if (!isActive) return@launch
            Look(key, lut, compiled.spatial, full = true, color = compiled.color).also { lookCache = it; show(it, plan, recipe) }
        }
    }

    /** Makes [look] (with its matching [plan]) what the viewfinder shows and the shutter uses. */
    private fun show(look: Look, plan: RequestPlan, recipe: Recipe) {
        shownLook = look
        if (!_ui.value.compare) {
            preview.setLut(look.lut)
            preview.setSpatial(look.spatial)
        }
        applied = Applied(plan, look, recipe)
        session.update(plan)
        if (!_ui.value.lookReady) _ui.update { it.copy(lookReady = true) }
    }

    private var shownLook: Look? = null

    // ---------------------------------------------------------------- recipes & editor

    /** Before/after: shows the camera image without the recipe while [on]. Photos are unaffected. */
    fun setCompare(on: Boolean) {
        if (on == _ui.value.compare) return
        _ui.update { it.copy(compare = on) }
        if (on) {
            preview.setLut(Lut3D.identity(2)) // size 2 = LUT off in the shader
            preview.setSpatial(SpatialParams())
        } else shownLook?.let { preview.setLut(it.lut); preview.setSpatial(it.spatial) }
    }

    /** Starts editing [id] (default: the active recipe). Built-ins are edited as a new copy. */
    fun startEditing(id: String? = null) {
        val base = (id?.let { recipes.byId(it) } ?: _ui.value.recipe) ?: return
        val now = System.currentTimeMillis()
        val draft = if (RecipeOps.isEditable(base)) base else RecipeOps.duplicate(base, now, name = "My ${base.name}".take(RecipeValidator.MAX_NAME))
        _ui.update { it.copy(editing = draft, editingDirty = draft.id != base.id, manualParam = null) }
        refresh()
    }

    fun newRecipe() {
        val base = _ui.value.recipe ?: BuiltInRecipes.DEFAULT
        val draft = RecipeOps.create("New recipe", base, System.currentTimeMillis())
        _ui.update { it.copy(editing = draft, editingDirty = true, manualParam = null) }
        refresh()
    }

    fun updateDraft(transform: (Recipe) -> Recipe) {
        val d = _ui.value.editing ?: return
        val next = transform(d)
        if (next == d) return
        _ui.update { it.copy(editing = next, editingDirty = true) }
        refresh()
        renderTest()
    }

    // ---------------------------------------------------------------- editor test shot

    /** Unprocessed test photo (upright, cropped, ≤ TEST_PX) and the capture settings it was taken with. */
    private class TestSource(val bitmap: android.graphics.Bitmap, val drStops: Int, val capture: List<Pair<String, String>>)
    private var testSource: TestSource? = null
    private var testRenderJob: Job? = null

    /**
     * Settings a photo is taken with (exposure, dynamic range, white balance, noise reduction):
     * changing them needs a new test shot. Everything else is re-rendered on the shot.
     */
    private fun captureSettings(r: Recipe): List<Pair<String, String>> = listOf(
        "Dynamic range" to r.dynamicRange.label,
        "White balance" to "${r.whiteBalance.mode}/${r.whiteBalance.kelvin}/${r.whiteBalance.tint}",
        "Exposure" to "${r.exposureBias}",
        "Noise reduction" to "${r.texture.noiseReduction}",
    )

    /** Takes a photo with the draft and keeps it in the editor only (nothing is saved). */
    fun takeTestShot() {
        val st = _ui.value
        val draft = st.editing ?: return
        val pair = applied ?: return
        val lens = st.activeLens ?: return
        val module = st.module ?: return
        if (st.testShotBusy || st.capturing) return
        if (st.night) { notify("Test shots are not available in Night", 2500); return }
        _ui.update { it.copy(testShotBusy = true) }
        if (st.settings.shutterAnimation) _shutterEvents.tryEmit(Unit)
        val rotation = stillRotation(module.sensorOrientation, deviceOrientation, module.facing)
        viewModelScope.launch {
            try {
                val shot = session.capture(pair.plan, rotation, lens.label, lens.equivalentFocalMm, saveDng = false, rawData = false)
                val f = shot.yuv
                val out = still.render(
                    StillInput(f.width, f.height, f.y, f.u, f.v), stillLut(pair), pair.look.spatial,
                    shot.metadata.rotationDegrees, mirror = false, seed = 7, alsoOriginal = true,
                )
                out.processed.recycle()
                val full = AspectCrop.apply(out.original ?: error("no source"), _ui.value.settings.aspectRatio)
                val scale = TEST_PX.toFloat() / maxOf(full.width, full.height)
                val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(full, (full.width * scale).roundToInt(), (full.height * scale).roundToInt(), true).also { full.recycle() } else full
                testSource?.bitmap?.recycle()
                testSource = TestSource(small, pair.plan.appliedDrStops, captureSettings(draft))
                renderTest(immediate = true)
            } catch (t: Throwable) {
                Log.w(TAG, "test shot failed", t)
                notify("Test shot failed: ${t.message}", 3000)
                _ui.update { it.copy(testShotBusy = false) }
            }
        }
    }

    fun clearTestShot() {
        testRenderJob?.cancel()
        testSource?.bitmap?.recycle(); testSource = null
        _ui.update { it.copy(testShot = null, testShotBusy = false, testShotStale = emptyList()) }
    }

    /** Re-renders the test shot with the current draft (debounced while sliders move). */
    private fun renderTest(immediate: Boolean = false) {
        val src = testSource ?: return
        val draft = _ui.value.editing ?: return
        val wb = _ui.value.wbPlan
        val stale = captureSettings(draft).zip(src.capture).filter { (a, b) -> a.second != b.second }.map { it.first.first }
        testRenderJob?.cancel()
        testRenderJob = viewModelScope.launch {
            if (!immediate) delay(TEST_DEBOUNCE_MS)
            _ui.update { it.copy(testShotBusy = true, testShotStale = stale) }
            val compiled = RecipeCompiler.compile(draft, RenderContext(appliedDrStops = src.drStops, engineWb = wb?.engineCorrection, inputSpace = inputSpace))
            val key = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
            val lut = withContext(Dispatchers.IO) { lutCache.get(key, Lut3D.DEFAULT_SIZE) }
                ?: withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = BAKE_THREADS) }.also { l ->
                    withContext(Dispatchers.IO) { lutCache.put(key, l) }
                }
            val img = runCatching { still.renderBitmap(src.bitmap, lut, compiled.spatial, seed = 7).processed }
                .onFailure { Log.w(TAG, "test render failed: ${it.message}") }.getOrNull()
            val old = _ui.value.testShot
            _ui.update { it.copy(testShot = img ?: it.testShot, testShotBusy = false) }
            if (img != null && old != null && old !== img) old.recycle()
        }
    }

    fun saveDraft() {
        val d = _ui.value.editing ?: return
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { recipes.save(d) }
            settingsRepo.update { it.copy(activeRecipeId = saved.id) }
            _ui.update { it.copy(editing = null, editingDirty = false, recipe = saved) }
            clearTestShot()
            setCompare(false)
            refresh()
            notify("Saved “${saved.name}”")
        }
    }

    fun discardDraft() {
        _ui.update { it.copy(editing = null, editingDirty = false) }
        clearTestShot()
        setCompare(false)
        refresh()
    }

    fun toggleFavorite(id: String) = viewModelScope.launch(Dispatchers.IO) { recipes.toggleFavorite(id) }

    fun deleteRecipe(id: String) = viewModelScope.launch {
        withContext(Dispatchers.IO) { recipes.delete(id) }
        if (_ui.value.settings.activeRecipeId == id) settingsRepo.update { it.copy(activeRecipeId = BuiltInRecipes.DEFAULT.id) }
    }

    fun renameRecipe(id: String, name: String) = viewModelScope.launch(Dispatchers.IO) {
        recipes.byId(id)?.takeIf { RecipeOps.isEditable(it) }?.let { recipes.save(RecipeOps.rename(it, name, System.currentTimeMillis())) }
    }

    fun duplicateRecipe(id: String) = viewModelScope.launch(Dispatchers.IO) {
        recipes.byId(id)?.let { recipes.save(RecipeOps.duplicate(it, System.currentTimeMillis())) }
    }

    suspend fun importRecipes(text: String): ImportResult = withContext(Dispatchers.IO) { recipes.importText(text) }

    fun exportRecipes(ids: Collection<String>): String = recipes.exportText(ids)

    // ---------------------------------------------------------------- controls

    fun updateControls(transform: (CaptureControls) -> CaptureControls) {
        _ui.update { it.copy(controls = transform(it.controls)) }
        refresh()
    }

    fun setExposureMode(mode: ExposureMode) {
        val live = viewfinder.value.live
        val module = _ui.value.module
        updateControls { c ->
            if (mode == ExposureMode.MANUAL && c.exposureMode != ExposureMode.MANUAL && module != null) {
                // Manual starts from what auto exposure was doing, snapped to standard stops.
                val isos = ExposureScales.isoValues(module)
                val shutters = ExposureScales.shutterSpeeds(module)
                val iso = live.iso?.let { (it * (1 shl (_ui.value.plan?.appliedDrStops ?: 0))) } ?: c.iso
                c.copy(
                    exposureMode = mode,
                    iso = if (isos.isEmpty()) c.iso else ExposureScales.nearestIso(isos, iso),
                    exposureTimeNs = live.exposureTimeNs?.let { if (shutters.isEmpty()) it else ExposureScales.nearest(shutters, it) } ?: c.exposureTimeNs,
                )
            } else c.copy(exposureMode = mode)
        }
        _ui.update { it.copy(manualParam = if (mode == ExposureMode.MANUAL) ManualParam.SHUTTER else null) }
    }

    fun selectManualParam(p: ManualParam?) = _ui.update { it.copy(manualParam = if (it.manualParam == p) null else p) }

    fun onTapToFocus(x: Float, y: Float) {
        val point = NormPoint(x, y)
        updateControls { c ->
            c.copy(
                focus = if (c.focus is FocusMode.Manual) c.focus else FocusMode.Locked(point, ++triggerCounter),
                meteringPoint = if (c.metering != Metering.MULTI) point else c.meteringPoint,
            )
        }
    }

    fun resetFocus() = updateControls { it.copy(focus = FocusMode.Continuous, meteringPoint = null) }

    /** Tap-and-drag exposure: [deltaEv] is added to compensation in auto mode. */
    fun adjustExposure(deltaEv: Float) {
        val m = _ui.value.module ?: return
        val range = m.evCompensationRange ?: return
        val step = m.evCompensationStep ?: return
        if (range.lower == 0 && range.upper == 0) return
        updateControls { c ->
            val ev = (c.evCompensation + deltaEv).coerceIn(range.lower * step, range.upper * step)
            c.copy(evCompensation = ev)
        }
    }

    fun cycleFlash() = updateControls {
        it.copy(flash = FlashMode.entries[(it.flash.ordinal + 1) % FlashMode.entries.size])
    }

    fun cycleMetering() = updateControls {
        it.copy(metering = Metering.entries[(it.metering.ordinal + 1) % Metering.entries.size])
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    private var messageJob: Job? = null

    /** Short-lived confirmation in the viewfinder (errors use `message` directly and stay). */
    private fun notify(text: String, ms: Long = 3000) {
        _ui.update { it.copy(message = text) }
        messageJob?.cancel()
        messageJob = viewModelScope.launch {
            delay(ms)
            _ui.update { if (it.message == text) it.copy(message = null) else it }
        }
    }

    // ---------------------------------------------------------------- capture

    fun capture() {
        val st = _ui.value
        val pair = applied ?: return
        val lens = st.activeLens ?: return
        val module = st.module ?: return
        if (st.capturing || st.processing >= MAX_PENDING) return
        _ui.update { it.copy(capturing = true) }
        // Feedback at the moment of the press (with ZSL that is the moment of the photo).
        shutterFeedback.fired(runCatching { ShutterSound.valueOf(st.settings.shutterSound) }.getOrDefault(ShutterSound.CLASSIC), st.settings.shutterHaptics)
        if (st.settings.shutterAnimation) _shutterEvents.tryEmit(Unit)
        val t0 = SystemClock.elapsedRealtime()
        val orientation = deviceOrientation
        val rotation = stillRotation(module.sensorOrientation, orientation, module.facing)
        val saveDng = st.settings.rawEnabled && st.rawAvailable && !st.night
        val rawDev = st.settings.rawProcessing && st.rawAvailable && rawDevOk(st.module) && !st.night
        if (st.night) notify("Night: hold still", 2500)
        val hdr = hdrMode(st)
        viewModelScope.launch {
            var burst: BurstCapture? = null
            var rawBurst: RawBurstCapture? = null
            val shot = try {
                // Zero shutter lag: merge frames that were streamed before the press.
                val frames = HdrPlanner.frames(hdr, session.live.value.iso ?: 100, pair.plan.appliedDrStops)
                val rawZsl = if (hdr != HdrMode.OFF && session.currentZslMode == ZslMode.RAW) {
                    session.captureZslRaw(pair.plan, frames, rotation, lens.label, lens.equivalentFocalMm)
                } else null
                val zsl = if (hdr != HdrMode.OFF && rawZsl == null && session.currentZslMode == ZslMode.YUV) {
                    session.captureZsl(pair.plan, frames, rotation, lens.label, lens.equivalentFocalMm)
                } else null
                if (rawZsl != null) {
                    rawBurst = rawZsl
                    // No YUV frame in a RAW burst; a 2x2 placeholder carries the shot through.
                    CapturedStill(YuvFrame(2, 2, ByteArray(4), ByteArray(1), ByteArray(1)), null, rawZsl.metadata, rawZsl.acquisitionMs)
                } else if (zsl != null) {
                    burst = zsl
                    CapturedStill(zsl.frames.first(), null, zsl.metadata, zsl.acquisitionMs)
                } else {
                    session.capture(pair.plan, rotation, lens.label, lens.equivalentFocalMm, saveDng = saveDng, rawData = rawDev)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "capture failed", t)
                _ui.update { it.copy(capturing = false, message = "Capture failed: ${t.message}") }
                return@launch
            }
            _ui.update { it.copy(capturing = false, processing = it.processing + 1) }
            launch(Dispatchers.Default) {
                try {
                    processing.withPermit { process(shot, pair, st.settings, t0, orientation, burst?.let { it to hdr }, rawBurst?.let { it to hdr }) }
                } catch (t: Throwable) {
                    Log.e(TAG, "processing failed", t)
                    _ui.update { it.copy(message = "Saving failed: ${t.message}") }
                } finally {
                    _ui.update { it.copy(processing = it.processing - 1) }
                }
            }
        }
    }

    /** Multi-frame HDR in effect (setting, no flash, capable GPU, full-res stream available). */
    private fun hdrMode(st: CameraUiState): HdrMode {
        val mode = runCatching { HdrMode.valueOf(st.settings.hdrMode) }.getOrDefault(HdrMode.OFF)
        val m = st.module ?: return HdrMode.OFF
        if (mode == HdrMode.OFF || st.night || st.controls.flash != FlashMode.OFF || !hdrPossible() || m.stream(Fmt.YUV_420_888) == null) return HdrMode.OFF
        return mode
    }

    /** Result of [mergeBurst] plus which frames were used (diagnostics). */
    private class Merged(val out: StillOutput, val used: Int, val offered: Int, val referenceIndex: Int, val exposureEv: Double? = null)

    /**
     * RAW-domain merge (HDR+ order): rank RAW frames by sharpness, align on the 2x2-tile grey
     * image, merge the CFA planes on the GPU, then develop once (noise reduction set for the
     * merged noise level) with brightness matched to the viewfinder's camera image.
     */
    private suspend fun mergeRawBurst(
        burst: RawBurstCapture, tone: HdrPlanner.ToneStrengths, dn: DenoiseParams, rotation: Int, seed: Int, alsoOriginal: Boolean,
        lut: Lut3D, spatial: SpatialParams,
    ): Merged {
        val offered = burst.frames
        val grays = withContext(Dispatchers.Default) {
            kotlinx.coroutines.coroutineScope { offered.map { f -> async { RawQuad.grayFromMosaic(f.data, f.meta) } }.map { it.await() } }
        }
        val w0 = offered[0].meta.width / 2; val h0 = offered[0].meta.height / 2
        val order = FrameSelector.order(grays.map { FrameSelector.sharpness(it, w0, h0) })
        val ref = offered[order.first()]
        val aligner = TileAligner(BAKE_THREADS)
        val refPyr = withContext(Dispatchers.Default) { aligner.pyramidFromLevel0(grays[order.first()], w0, h0) }
        // Exposure: the developed median should match the camera image the viewfinder showed.
        val target = preview.cameraLumaMedian.value?.toDouble()
        val gain = withContext(Dispatchers.Default) {
            val lum = RawDevelop.luminanceSamples(ref.data, ref.meta, RAW_MATCH_STRIDE)
            if (target != null) ExposureMatch.gain(doubleArrayOf(target), lum) else ExposureMatch.gain(doubleArrayOf(0.45), lum)
        }
        try {
            still.rawMergeBegin(RawInput(ref.data, devMeta(ref.meta)))
            for (i in order.drop(1)) {
                val f = offered[i]
                val field = withContext(Dispatchers.Default) { BurstMerge.toQuadUnits(aligner.align(refPyr, aligner.pyramidFromLevel0(grays[i], w0, h0))) }
                still.rawMergeAdd(RawInput(f.data, f.meta), field)
            }
            // Motion areas merge fewer frames; assume ~75% of the ideal noise reduction.
            val effective = 1.0 + 0.75 * (order.size - 1)
            val out = still.rawMergeFinish(gain, dn, effective, tone.lift, tone.hold, lut, spatial, rotation, mirror = false, seed = seed, alsoOriginal = alsoOriginal)
            return Merged(out, order.size, offered.size, order.first(), kotlin.math.ln(gain) / kotlin.math.ln(2.0))
        } catch (t: Throwable) {
            runCatching { still.rawMergeCancel() }
            throw t
        }
    }

    /**
     * Aligns and merges a burst on the GPU. The sharpest of the newest frames becomes the
     * reference and frames much blurrier than it are left out (FrameSelector); local tone mapping
     * holds highlights and lifts shadows only as far as the recipe's shadow intent allows.
     */
    private suspend fun mergeBurst(
        burst: BurstCapture, tone: HdrPlanner.ToneStrengths, rotation: Int, seed: Int, alsoOriginal: Boolean, lut: Lut3D, spatial: SpatialParams,
    ): Merged {
        val offered = burst.frames
        val scores = withContext(Dispatchers.Default) {
            kotlinx.coroutines.coroutineScope { offered.map { f -> async { FrameSelector.sharpness(f.y, f.width, f.height) } }.map { it.await() } }
        }
        val order = FrameSelector.order(scores)
        val frames = ArrayList<com.filmcraft.camera.session.YuvFrame?>(order.map { offered[it] })
        val ref = frames[0]!!
        val aligner = TileAligner(BAKE_THREADS)
        val refPyr = withContext(Dispatchers.Default) { aligner.pyramid(ref.y, ref.width, ref.height) }
        try {
            still.mergeBegin(StillInput(ref.width, ref.height, ref.y, ref.u, ref.v))
            frames[0] = null
            for (i in 1 until frames.size) {
                val f = frames[i]!!
                val field = withContext(Dispatchers.Default) { aligner.align(refPyr, aligner.pyramid(f.y, f.width, f.height)) }
                still.mergeAdd(StillInput(f.width, f.height, f.y, f.u, f.v), field)
                frames[i] = null // let the frame go as soon as it is on the GPU
            }
            val out = still.mergeFinish(tone.lift, tone.hold, lut, spatial, rotation, mirror = false, seed = seed, alsoOriginal = alsoOriginal)
            return Merged(out, order.size, offered.size, order.first())
        } catch (t: Throwable) {
            runCatching { still.mergeCancel() }
            throw t
        }
    }

    private suspend fun process(
        shot: CapturedStill, applied0: Applied, settings: AppSettings, t0: Long, orientationAtCapture: Int,
        burst: Pair<BurstCapture, HdrMode>? = null,
        rawBurst: Pair<RawBurstCapture, HdrMode>? = null,
    ) {
        // A shot taken while a slider was moving used the fast preview LUT: photos always get 65³.
        val pair = if (applied0.look.full) applied0 else {
            val lut = lutCache.get(lutCache.key(applied0.look.color, Lut3D.DEFAULT_SIZE), Lut3D.DEFAULT_SIZE)
                ?: LutBaker.bake(applied0.look.color, Lut3D.DEFAULT_SIZE, threads = BAKE_THREADS)
            applied0.copy(look = applied0.look.copy(lut = lut, full = true))
        }
        val f = shot.yuv
        val seed = Random.nextInt()
        val lut = stillLut(pair)
        val raw = shot.raw
        var rawEv: Double? = null
        var ispOut: StillOutput? = null
        var mergeInfo: Merged? = null
        val out = if (rawBurst != null) {
            val (b, mode) = rawBurst
            val tone = HdrPlanner.toneStrengths(mode, pair.plan.appliedDrStops, pair.recipe.tone.shadows, pair.recipe.tone.blackPoint)
            mergeRawBurst(b, tone, rawDenoise(pair.recipe), shot.metadata.rotationDegrees, seed, sources.enabled, lut, pair.look.spatial)
                .also { mergeInfo = it }.out
        } else if (burst != null) {
            val (b, mode) = burst
            // The stream was darkened by the plan's DR + HDR stops and the look already lifts them,
            // so the merged image uses exactly the viewfinder's look.
            val tone = HdrPlanner.toneStrengths(mode, pair.plan.appliedDrStops, pair.recipe.tone.shadows, pair.recipe.tone.blackPoint)
            mergeBurst(
                b, tone, shot.metadata.rotationDegrees, seed, settings.keepOriginal || sources.enabled, lut, pair.look.spatial,
            ).also { mergeInfo = it }.out
        } else if (raw != null) {
            // FilmCraft development: brightness matched to the camera's own image of this frame.
            val gain = withContext(Dispatchers.Default) {
                ExposureMatch.gain(ispLumaSamples(f, RAW_MATCH_STRIDE), RawDevelop.luminanceSamples(raw.data, raw.meta, RAW_MATCH_STRIDE))
            }
            rawEv = kotlin.math.ln(gain) / kotlin.math.ln(2.0)
            if (settings.keepOriginal) {
                // Beta comparison: also keep the camera-processed version with the same recipe.
                ispOut = still.render(
                    StillInput(f.width, f.height, f.y, f.u, f.v), lut, pair.look.spatial,
                    shot.metadata.rotationDegrees, mirror = false, seed = seed, alsoOriginal = true,
                )
            }
            still.renderRaw(
                RawInput(raw.data, devMeta(raw.meta)), gain, rawDenoise(pair.recipe), lut, pair.look.spatial,
                shot.metadata.rotationDegrees, mirror = false, seed = seed, alsoOriginal = sources.enabled,
            )
        } else {
            still.render(
                StillInput(f.width, f.height, f.y, f.u, f.v), lut, pair.look.spatial,
                shot.metadata.rotationDegrees, mirror = false, seed = seed, alsoOriginal = settings.keepOriginal || sources.enabled,
            )
        }
        // Aspect ratio: a centred crop of every rendered version (the source too, so re-renders match).
        // Selfies are mirrored as the viewfinder shows them when asked (the DNG stays as the sensor saw it).
        val ratio = settings.aspectRatio
        val flip = shot.metadata.mirror && settings.mirrorSelfies
        fun finish(b: android.graphics.Bitmap) = AspectCrop.apply(b, ratio).let { if (flip) mirrorHorizontally(it) else it }
        val processed = finish(out.processed)
        val original = out.original?.let(::finish)
        val ispProcessed = ispOut?.processed?.let(::finish)
        val ispOriginal = ispOut?.original?.let(::finish)
        if (wideColorActive) {
            val p3 = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3)
            listOfNotNull(processed, original, ispProcessed, ispOriginal).forEach { it.setColorSpace(p3) }
        }
        val m = shot.metadata
        val recipe = pair.recipe
        val profile = FilmProfiles.byId(recipe.film.profileId)?.displayName ?: recipe.film.profileId
        val exportMeta = ExportMetadata(
            wallTimeMs = m.wallTimeMs, iso = m.iso, exposureTimeNs = m.exposureTimeNs, aperture = m.aperture,
            focalLengthMm = m.focalLengthMm, equivalentFocalMm = m.equivalentFocalMm,
            lensDescription = "${android.os.Build.MODEL} ${m.lensLabel}x (camera ${m.cameraId}${m.physicalId?.let { "/$it" } ?: ""})",
            flashFired = m.flashFired, recipeName = recipe.name, profileName = profile, recipeId = recipe.id,
            pipeline = when { rawBurst != null -> "HDR-RAW"; burst != null -> "HDR"; raw != null -> "RAW"; _ui.value.night -> "NIGHT"; else -> "ISP" },
            wideColor = wideColorActive,
        )
        val base = PhotoExporter.baseName(m.wallTimeMs)
        val saveStart = SystemClock.elapsedRealtime()
        val saved = exporter.saveJpeg(processed, settings.jpegQuality, exportMeta, base)
        // "_original" in the gallery is always the camera's image without a recipe (when asked for).
        val cameraOriginal = when { rawBurst != null -> null; raw != null -> ispOriginal; else -> original }
        val originalUri = if (settings.keepOriginal) cameraOriginal?.let { exporter.saveJpeg(it, settings.jpegQuality, exportMeta.copy(pipeline = "ISP"), base, "_original").uri } else null
        // App-private source for re-rendering: the same development as the photo, without the recipe.
        original?.let { src ->
            runCatching {
                withContext(Dispatchers.IO) {
                    sources.put(
                        SourceInfo(
                            base, m.wallTimeMs, src.width, src.height,
                            when { rawBurst != null -> "HDR-RAW"; burst != null -> "HDR"; raw != null -> "RAW"; else -> "ISP" },
                            pair.plan.appliedDrStops, recipe.id, recipe.name, wideColor = wideColorActive,
                        ),
                    ) { os -> src.compress(android.graphics.Bitmap.CompressFormat.JPEG, SOURCE_QUALITY, os) }
                }
            }.onFailure { Log.w(TAG, "source not kept: ${it.message}") }
        }
        val ispUri = ispProcessed?.let { exporter.saveJpeg(it, settings.jpegQuality, exportMeta.copy(pipeline = "ISP"), base, "_isp").uri }
        val dngUri = shot.dng?.let { exporter.saveDng(it, base, m.wallTimeMs) }
        val saveMs = SystemClock.elapsedRealtime() - saveStart
        val w = processed.width; val h = processed.height
        val thumbScale = THUMB_PX.toFloat() / maxOf(w, h)
        val thumb = runCatching { android.graphics.Bitmap.createScaledBitmap(processed, (w * thumbScale).toInt().coerceAtLeast(1), (h * thumbScale).toInt().coerceAtLeast(1), true) }.getOrNull()
        processed.recycle(); original?.recycle(); ispProcessed?.recycle(); ispOriginal?.recycle()
        perf.onCapture(
            CaptureTiming(
                acquisitionMs = shot.acquisitionMs, processingMs = out.gpuMs + out.readbackMs, encodeAndSaveMs = saveMs,
                totalMs = SystemClock.elapsedRealtime() - t0, width = w, height = h,
            ),
        )
        captureLog.add(
            CaptureRecord(
                wallTimeMs = m.wallTimeMs, lensLabel = m.lensLabel, cameraId = m.cameraId, physicalId = m.physicalId,
                rotationDegrees = m.rotationDegrees, deviceOrientation = orientationAtCapture, outputWidth = w, outputHeight = h,
                jpeg = saved.uri, original = originalUri, dng = dngUri, dngName = dngUri?.let { "$base.dng" },
                rawStreamSize = (_ui.value.session as? SessionState.Active)?.streams?.raw, recipeId = recipe.id,
                pipeline = when { rawBurst != null -> "HDR-RAW"; burst != null -> "HDR"; raw != null -> "RAW"; else -> "ISP" }, rawExposureEv = rawEv ?: mergeInfo?.exposureEv,
                hdr = rawBurst?.let { (b, mode) ->
                    "$mode (RAW): ${mergeInfo?.used ?: b.frames.size} of ${b.frames.size} RAW frames merged before development " +
                        "(reference: ${mergeInfo?.referenceIndex?.let { if (it == 0) "newest" else "$it older, sharper" } ?: "newest"}), " +
                        "${pair.plan.appliedDrStops} EV darker, ISO ${b.metadata.iso}, exposure match ${"%+.2f".format(mergeInfo?.exposureEv ?: 0.0)} EV, " +
                        "frames copied in ${b.acquisitionMs} ms"
                } ?: burst?.let { (b, mode) ->
                    "$mode: ${mergeInfo?.used ?: b.frames.size} of ${b.frames.size} frames merged (reference: ${mergeInfo?.referenceIndex?.let { if (it == 0) "newest" else "$it older, sharper" } ?: "newest"}), " +
                        "${pair.plan.appliedDrStops} EV darker, ISO ${b.metadata.iso}, " +
                        "1/${b.metadata.exposureTimeNs?.let { (1e9 / it).roundToInt() } ?: 0} s, frames copied in ${b.acquisitionMs} ms"
                },
                rawFallbackReason = shot.rawUnavailableReason, ispVersion = ispUri,
            ),
        )
        val avg = (settings.avgJpegBytes * 0.8 + saved.bytes * 0.2).toLong()
        settingsRepo.update { it.copy(avgJpegBytes = avg) }
        _ui.update { it.copy(lastPhotoUri = saved.uri, lastThumb = thumb ?: it.lastThumb) }
        notify(
            when {
                burst != null -> "Saved"
                shot.rawUnavailableReason != null -> "Saved (camera-processed): RAW development unavailable — ${shot.rawUnavailableReason}"
                raw != null && dngUri != null -> "Saved RAW-developed JPEG + DNG"
                raw != null -> "Saved RAW-developed JPEG"
                dngUri != null -> "Saved JPEG + DNG"
                settings.rawEnabled && _ui.value.rawAvailable -> "Saved JPEG — RAW was requested but no RAW frame arrived"
                else -> "Saved JPEG"
            },
        )
    }

    /** Left-right mirror of an upright photo (recycles [b]). */
    private fun mirrorHorizontally(b: android.graphics.Bitmap): android.graphics.Bitmap {
        val m = android.graphics.Matrix().apply { preScale(-1f, 1f) }
        val out = android.graphics.Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (out !== b) b.recycle()
        return out
    }

    fun lastPhoto(): Uri? = _ui.value.lastPhotoUri

    /** Finger down on the shutter. */
    fun shutterPressed() = shutterFeedback.pressed(_ui.value.settings.shutterHaptics)

    /** The camera screen is showing (hardware keys act as the shutter only then). */
    @Volatile var cameraOnScreen = false

    /** Whether a volume key press should be taken as the shutter right now. */
    fun volumeKeysAreShutter(): Boolean = cameraOnScreen && _ui.value.settings.volumeKeys == "SHUTTER"

    /**
     * Hardware shutter (volume or camera key): takes a photo, or a test shot while a recipe is
     * being edited. Ignored while the camera is not ready, like the on-screen shutter.
     */
    fun hardwareShutter() {
        val st = _ui.value
        if (st.editing != null) { takeTestShot(); return }
        if (st.session !is SessionState.Active || !st.lookReady || st.capturing) return
        shutterPressed()
        capture()
    }

    suspend fun sourceUsageBytes(): Long = withContext(Dispatchers.IO) { sources.usedBytes() }
    fun clearSources() = viewModelScope.launch(Dispatchers.IO) { sources.clear() }

    /** True when this GPU can develop RAW frames (checked once). */
    private var rawGpu = false

    /** This phone's tier (memory, performance class): sizes stills and gates HDR. */
    private val device = com.filmcraft.app.device.DeviceProfile.detect(context)
    /** GL_MAX_TEXTURE_SIZE, read once the GPU is up; 4096 is safe on any GLES 3 device. */
    private var gpuMaxTexture = 4096

    /** Multi-frame HDR needs half-float GPU targets and enough memory for the frame ring. */
    private fun hdrPossible() = rawGpu && device.hdrAllowed

    /** RAW is developed by Noira only when the GPU supports it and the frame fits this phone's budget. */
    private fun rawDevOk(m: CameraModule?): Boolean {
        if (!rawGpu) return false
        val raw = m?.stream(Fmt.RAW_SENSOR)?.max ?: return true
        return raw.pixels <= device.maxRawDevelopPixels && raw.width <= gpuMaxTexture && raw.height <= gpuMaxTexture
    }

    /** Recipe noise reduction -> RAW denoise strengths (standard / low / off). */
    private fun rawDenoise(r: Recipe): DenoiseParams = when {
        r.texture.noiseReduction <= -3.0 -> DenoiseParams(luma = 0.0, chroma = 0.5)
        r.texture.noiseReduction <= -1.0 -> DenoiseParams(luma = 0.5, chroma = 0.8)
        else -> DenoiseParams()
    }

    /** Luma of the camera-processed frame, every [stride] pixels (for RAW exposure matching). */
    private fun ispLumaSamples(f: com.filmcraft.camera.session.YuvFrame, stride: Int): DoubleArray {
        val out = ArrayList<Double>()
        var y = 0
        while (y < f.height) { var x = 0; while (x < f.width) { out += (f.y[y * f.width + x].toInt() and 0xFF) / 255.0; x += stride }; y += stride }
        return out.toDoubleArray()
    }

    /** Measures the live preview for [seconds] at the current settings (see BenchmarkResult). */
    fun startBenchmark(seconds: Int = 10) {
        val st = _ui.value
        val requested = st.plan?.fpsRange?.upper ?: st.controls.targetFps
        val label = "${st.activeLens?.label ?: "?"}x ${requested}fps ${st.recipe?.name ?: ""}" +
            (if (st.settings.focusPeaking || st.settings.zebra) " +overlays" else "")
        perf.startBenchmark(label, requested, seconds)
    }

    // ---------------------------------------------------------------- performance / thermal

    private suspend fun samplePerformance() {
        while (true) {
            delay(1000)
            val s = preview.stats.value
            perf.onRender(s.fps, s.cpuMs, s.gpuMs)
            perf.onCameraFps(session.live.value.cameraFps)
            perf.sampleMemory()
            perf.tick()
        }
    }

    private fun registerThermal() {
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        val l = PowerManager.OnThermalStatusChangedListener { status ->
            perf.onThermal(status)
            val severe = status >= PowerManager.THERMAL_STATUS_SEVERE
            // Graceful degradation: drop to 30 fps and stop histogram analysis under thermal pressure.
            preview.setAnalysisEnabled(!severe && _ui.value.settings.histogram)
            perf.onQualityLevel(if (severe) "reduced (thermal)" else "full")
            if (severe && _ui.value.controls.targetFps > 30) updateControls { it.copy(targetFps = 30) }
            else if (!severe && _ui.value.controls.targetFps != _ui.value.settings.targetFps) updateControls { it.copy(targetFps = _ui.value.settings.targetFps) }
        }
        pm.addThermalStatusListener(context.mainExecutor, l)
        thermalListener = l
    }

    override fun onCleared() {
        thermalListener?.let { context.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(it) }
        viewModelScope.launch { session.close() }
        super.onCleared()
    }

    companion object {
        private const val TAG = "CameraViewModel"
        private const val MAX_PENDING = 3
        /** Test shots are rendered at this long side: sharp on screen, quick to re-render. */
        private const val TEST_PX = 1600
        private const val TEST_DEBOUNCE_MS = 180L
        private val BAKE_THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        private const val PREVIEW_LUT_SIZE = 33
        private const val RAW_MATCH_STRIDE = 16
        private const val SOURCE_QUALITY = 95
        private const val THUMB_PX = 192
        private const val FULL_BAKE_IDLE_MS = 300L
        private const val INTERACTIVE_DEBOUNCE_MS = 24L

        /** Clockwise rotation that makes the sensor image upright for the current device orientation. */
        fun stillRotation(sensorOrientation: Int, deviceOrientation: Int, facing: Facing): Int {
            val dev = ((deviceOrientation + 45) / 90 * 90) % 360
            val signed = if (facing == Facing.FRONT) -dev else dev
            return ((sensorOrientation + signed) % 360 + 360) % 360
        }
    }
}
