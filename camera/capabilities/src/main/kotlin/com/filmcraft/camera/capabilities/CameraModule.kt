package com.filmcraft.camera.capabilities

import kotlinx.serialization.Serializable

@Serializable
enum class Facing { BACK, FRONT, EXTERNAL }

@Serializable
data class SizeI(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height
    val aspect: Double get() = width.toDouble() / height
    override fun toString() = "${width}x$height"
}

@Serializable
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

@Serializable
data class LongRangeS(val lower: Long, val upper: Long)

@Serializable
data class IntRangeS(val lower: Int, val upper: Int)

@Serializable
data class FloatRangeS(val lower: Float, val upper: Float)

/** Output sizes for one image format. */
@Serializable
data class StreamFormat(
    val format: String,
    val sizes: List<SizeI>,
    /** Minimum frame duration (ns) at the largest size; 1e9/x is the max frame rate. */
    val minFrameDurationAtMaxNs: Long? = null,
    /** Stall duration (ns) at the largest size (JPEG/RAW capture cost). */
    val stallAtMaxNs: Long? = null,
) {
    val max: SizeI? get() = sizes.maxByOrNull { it.pixels }
}

/**
 * Everything the app knows about one camera (logical or physical), read from
 * CameraCharacteristics. Nothing here is assumed: absent values are null/empty.
 */
@Serializable
data class CameraModule(
    val id: String,
    /** For physical sub-cameras: the logical camera that exposes them. */
    val logicalParentId: String? = null,
    /** True when [id] is in CameraManager.getCameraIdList() and can be opened directly. */
    val openable: Boolean,
    val physicalIds: List<String> = emptyList(),
    val facing: Facing,
    val hardwareLevel: String,
    val capabilities: List<String>,
    val focalLengthsMm: List<Float> = emptyList(),
    val apertures: List<Float> = emptyList(),
    val sensorPhysicalSizeMm: List<Float>? = null,
    val pixelArray: SizeI? = null,
    val activeArray: RectI? = null,
    val maxResolutionActiveArray: RectI? = null,
    val sensorOrientation: Int = 0,
    val isoRange: IntRangeS? = null,
    val exposureTimeRangeNs: LongRangeS? = null,
    val maxFrameDurationNs: Long? = null,
    val minFocusDistanceDiopters: Float? = null,
    val hyperfocalDistanceDiopters: Float? = null,
    val focusCalibration: String? = null,
    val afModes: List<String> = emptyList(),
    val aeModes: List<String> = emptyList(),
    val awbModes: List<String> = emptyList(),
    val sceneModes: List<String> = emptyList(),
    val evCompensationRange: IntRangeS? = null,
    val evCompensationStep: Float? = null,
    val maxRegionsAe: Int = 0,
    val maxRegionsAf: Int = 0,
    val maxRegionsAwb: Int = 0,
    val aeTargetFpsRanges: List<IntRangeS> = emptyList(),
    val flashAvailable: Boolean = false,
    val aeLockAvailable: Boolean = false,
    val awbLockAvailable: Boolean = false,
    val oisModes: List<String> = emptyList(),
    val videoStabilizationModes: List<String> = emptyList(),
    val noiseReductionModes: List<String> = emptyList(),
    val edgeModes: List<String> = emptyList(),
    val tonemapModes: List<String> = emptyList(),
    val zoomRatioRange: FloatRangeS? = null,
    val maxDigitalZoom: Float? = null,
    val colorFilterArrangement: String? = null,
    val whiteLevel: Int? = null,
    val colorCorrectionModes: List<String> = emptyList(),
    val colorTemperatureRange: IntRangeS? = null,
    val colorSpaceProfiles: List<String> = emptyList(),
    val dynamicRangeProfiles: List<String> = emptyList(),
    val streams: List<StreamFormat> = emptyList(),
    val maxResolutionStreams: List<StreamFormat> = emptyList(),
    val extensions: List<String> = emptyList(),
    val requestKeyCount: Int = 0,
    val vendorKeys: List<String> = emptyList(),
) {
    fun has(capability: String) = capability in capabilities
    val supportsRaw get() = has(Cap.RAW)
    val supportsManualSensor get() = has(Cap.MANUAL_SENSOR)
    val supportsManualPostProcessing get() = has(Cap.MANUAL_POST_PROCESSING)
    val isLogicalMultiCamera get() = has(Cap.LOGICAL_MULTI_CAMERA)
    val supportsUltraHighResolution get() = has(Cap.ULTRA_HIGH_RESOLUTION_SENSOR)
    val supportsManualFocus get() = (minFocusDistanceDiopters ?: 0f) > 0f && supportsManualSensor
    val supportsAfRegions get() = maxRegionsAf > 0
    val supportsAeRegions get() = maxRegionsAe > 0

    fun stream(format: String): StreamFormat? = streams.firstOrNull { it.format == format }

    /** 35mm-equivalent focal length using the *active* sensor area diagonal. */
    val equivalentFocalMm: Float?
        get() {
            val f = focalLengthsMm.minOrNull() ?: return null
            val phys = sensorPhysicalSizeMm ?: return null
            val pa = pixelArray; val aa = activeArray
            var w = phys[0].toDouble(); var h = phys[1].toDouble()
            if (pa != null && aa != null && pa.width > 0 && pa.height > 0) {
                w *= aa.width.toDouble() / pa.width; h *= aa.height.toDouble() / pa.height
            }
            val diag = kotlin.math.sqrt(w * w + h * h)
            if (diag <= 0.0) return null
            return (f * FULL_FRAME_DIAGONAL_MM / diag).toFloat()
        }

    companion object {
        const val FULL_FRAME_DIAGONAL_MM = 43.2666
    }
}

/** Camera2 capability names used by the app (stable strings for the audit report). */
object Cap {
    const val BACKWARD_COMPATIBLE = "BACKWARD_COMPATIBLE"
    const val MANUAL_SENSOR = "MANUAL_SENSOR"
    const val MANUAL_POST_PROCESSING = "MANUAL_POST_PROCESSING"
    const val RAW = "RAW"
    const val LOGICAL_MULTI_CAMERA = "LOGICAL_MULTI_CAMERA"
    const val ULTRA_HIGH_RESOLUTION_SENSOR = "ULTRA_HIGH_RESOLUTION_SENSOR"
    const val BURST_CAPTURE = "BURST_CAPTURE"
    const val READ_SENSOR_SETTINGS = "READ_SENSOR_SETTINGS"
    const val DYNAMIC_RANGE_TEN_BIT = "DYNAMIC_RANGE_TEN_BIT"
    const val COLOR_SPACE_PROFILES = "COLOR_SPACE_PROFILES"
}

/** Image format names used in [StreamFormat.format]. */
object Fmt {
    const val JPEG = "JPEG"
    const val YUV_420_888 = "YUV_420_888"
    const val RAW_SENSOR = "RAW_SENSOR"
    const val PRIVATE = "PRIVATE"
    const val HEIC = "HEIC"
    const val JPEG_R = "JPEG_R"
    const val RAW10 = "RAW10"
    const val RAW12 = "RAW12"
}
