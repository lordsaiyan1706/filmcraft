package com.filmcraft.camera.session

import android.view.Surface
import com.filmcraft.camera.capabilities.CameraModule
import com.filmcraft.camera.capabilities.LensOption
import com.filmcraft.camera.capabilities.SizeI

/** What to configure when opening a camera. */
data class SessionSpec(
    val lens: LensOption,
    val module: CameraModule,
    val previewSurface: Surface,
    val previewSize: SizeI,
    /** Processed-still source (YUV_420_888). */
    val yuvSize: SizeI?,
    /** DNG source (RAW_SENSOR), when RAW capture is enabled and supported. */
    val rawSize: SizeI?,
    /**
     * Force a physical sensor of a logical camera: every stream is bound to it with
     * OutputConfiguration.setPhysicalCameraId, so the HAL cannot substitute another sensor (as it
     * does with zoom-ratio switching, notably when a RAW stream is configured).
     */
    val physical: PhysicalTarget? = null,
    /** Ask the camera for Display P3 output (wide colour); falls back to sRGB if refused. */
    val displayP3: Boolean = false,
    /**
     * Camera2 vendor extension to run (e.g. CameraExtensionCharacteristics.EXTENSION_NIGHT).
     * The session is then an extension session: the manufacturer's processing produces the still
     * (YUV), only the extension's allowed request keys apply, no RAW / manual exposure / ZSL.
     */
    val extension: Int? = null,
)

/** Sizes an extension supports on a camera (preview via SurfaceTexture, stills as YUV). */
data class ExtensionSizes(val preview: List<SizeI>, val yuv: List<SizeI>)

/** Stream sizes for a forced physical sensor (from that sensor's own stream configurations). */
data class PhysicalTarget(val id: String, val yuvSize: SizeI?, val rawSize: SizeI?)

/** Streams actually configured (may be reduced from the spec by fallbacks). */
data class ConfiguredStreams(
    val preview: SizeI,
    val yuv: SizeI?,
    val raw: SizeI?,
    val notes: List<String>,
    /** Physical sensor all streams are bound to, or null when the HAL chooses (zoom ratio). */
    val physicalId: String? = null,
    /** True when the camera produces Display P3 (wide colour) output. */
    val displayP3: Boolean = false,
    /** Extension running in this session, if any. */
    val extension: Int? = null,
)

sealed interface SessionState {
    data object Closed : SessionState
    data class Opening(val lensKey: String) : SessionState
    data class Active(val lensKey: String, val cameraId: String, val streams: ConfiguredStreams) : SessionState
    data class Error(val message: String, val recoverable: Boolean) : SessionState
}

/** Per-frame metadata from the repeating request, published at ~15 Hz. */
data class LiveMetadata(
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val frameDurationNs: Long? = null,
    val focusDistance: Float? = null,
    val focalLengthMm: Float? = null,
    val aperture: Float? = null,
    val afState: String = "INACTIVE",
    val aeState: String = "INACTIVE",
    val awbState: String = "INACTIVE",
    val lensMoving: Boolean = false,
    /** Sensor actually streaming on a logical camera (CaptureResult LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID). */
    val activePhysicalId: String? = null,
    val zoomRatio: Float? = null,
    val flashRequired: Boolean = false,
    val cameraFps: Float = 0f,
    val aeCompensationIndex: Int = 0,
)

/** Planar 8-bit YUV 4:2:0 copy of a still frame (full-range BT.601 / JFIF, as Camera2 delivers). */
class YuvFrame(val width: Int, val height: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray) {
    val chromaWidth get() = (width + 1) / 2
    val chromaHeight get() = (height + 1) / 2
}

/** Capture-time metadata needed for EXIF and the gallery. */
data class CaptureMetadata(
    val timestampNs: Long,
    val wallTimeMs: Long,
    val cameraId: String,
    val physicalId: String?,
    val lensLabel: String,
    val iso: Int?,
    val exposureTimeNs: Long?,
    val focalLengthMm: Float?,
    val equivalentFocalMm: Float?,
    val aperture: Float?,
    val focusDistance: Float?,
    val flashFired: Boolean,
    /** Clockwise rotation to apply to the sensor image to make it upright. */
    val rotationDegrees: Int,
    val mirror: Boolean,
    val appliedDrStops: Int,
)

class CapturedStill(
    val yuv: YuvFrame,
    /** DNG bytes, already written from RAW_SENSOR + capture result. */
    val dng: ByteArray?,
    val metadata: CaptureMetadata,
    /** ms from shutter press to frame data copied out of the camera buffers. */
    val acquisitionMs: Long,
    /** RAW frame for FilmCraft's own development, when requested and available. */
    val raw: RawFrame? = null,
    /** Why [raw] is missing although it was requested. */
    val rawUnavailableReason: String? = null,
)

/** Frames of a merge burst (first = reference) and the reference frame's metadata. */
class BurstCapture(val frames: List<YuvFrame>, val metadata: CaptureMetadata, val acquisitionMs: Long)

/** Zero-shutter-lag stream content: none, camera-processed YUV, or RAW (for RAW-domain merging). */
enum class ZslMode { OFF, YUV, RAW }

/** RAW frames of a merge burst (first = newest), each with its own development metadata. */
class RawBurstCapture(val frames: List<RawFrame>, val metadata: CaptureMetadata, val acquisitionMs: Long)
