package com.filmcraft.camera.capabilities

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCharacteristics.Key
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceProfiles
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Log
import android.util.Range

/**
 * Reads [CameraCharacteristics] into [CameraModule]s. Every key is read defensively: OEM HALs
 * (Samsung included) omit keys or throw for some of them, and a single bad key must never hide a
 * camera.
 */
class CapabilityExtractor(private val manager: CameraManager) {

    fun extractAll(): List<CameraModule> {
        val ids = runCatching { manager.cameraIdList.toList() }.getOrElse {
            Log.e(TAG, "cameraIdList failed", it); emptyList()
        }
        val out = LinkedHashMap<String, CameraModule>()
        for (id in ids) {
            val ch = characteristics(id) ?: continue
            val module = extract(id, ch, openable = true, parent = null)
            out[id] = module
            for (pid in module.physicalIds) {
                if (pid in out || pid in ids) continue
                val pch = characteristics(pid) ?: continue
                out[pid] = extract(pid, pch, openable = false, parent = id)
            }
        }
        // Physical ids that are also openable: record their logical parent.
        for (m in out.values.toList()) for (pid in m.physicalIds) {
            out[pid]?.let { if (it.logicalParentId == null && it.id != m.id) out[pid] = it.copy(logicalParentId = m.id) }
        }
        return out.values.toList()
    }

    fun characteristics(id: String): CameraCharacteristics? =
        runCatching { manager.getCameraCharacteristics(id) }.onFailure { Log.w(TAG, "characteristics($id) failed", it) }.getOrNull()

    private fun <T> CameraCharacteristics.safe(key: Key<T>): T? =
        try { get(key) } catch (t: Throwable) { Log.w(TAG, "key ${key.name} failed: ${t.message}"); null }

    fun extract(id: String, c: CameraCharacteristics, openable: Boolean, parent: String?): CameraModule {
        val caps = c.safe(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.map { capabilityName(it) } ?: emptyList()
        val physical = if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in
            (c.safe(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0))
        ) runCatching { c.physicalCameraIds.toList() }.getOrDefault(emptyList()) else emptyList()
        val map = c.safe(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val maxResMap = if (Build.VERSION.SDK_INT >= 31) c.safe(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION) else null
        val physSize = c.safe(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixelArray = c.safe(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val active = c.safe(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val activeMax = if (Build.VERSION.SDK_INT >= 31) c.safe(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION) else null
        val extensions = if (Build.VERSION.SDK_INT >= 31) runCatching {
            manager.getCameraExtensionCharacteristics(id).supportedExtensions.map { extensionName(it) }
        }.getOrDefault(emptyList()) else emptyList()
        val colorSpaces = if (Build.VERSION.SDK_INT >= 34) runCatching {
            val profiles: ColorSpaceProfiles? = c.safe(CameraCharacteristics.REQUEST_AVAILABLE_COLOR_SPACE_PROFILES)
            profiles?.getSupportedColorSpaces(ImageFormat.UNKNOWN)?.map { it.name } ?: emptyList<String>()
        }.getOrDefault(emptyList()) else emptyList()
        val dynamicRange = if (Build.VERSION.SDK_INT >= 33) runCatching {
            c.safe(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles?.map { dynamicRangeName(it) } ?: emptyList()
        }.getOrDefault(emptyList()) else emptyList()
        val (ccModes, cctRange) = if (Build.VERSION.SDK_INT >= 36) {
            val modes = c.safe(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES)?.map { colorCorrectionModeName(it) } ?: emptyList()
            val r: Range<Int>? = c.safe(CameraCharacteristics.COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE)
            modes to r?.let { IntRangeS(it.lower, it.upper) }
        } else emptyList<String>() to null

        return CameraModule(
            id = id,
            logicalParentId = parent,
            openable = openable,
            physicalIds = physical,
            facing = when (c.safe(CameraCharacteristics.LENS_FACING)) {
                CameraMetadata.LENS_FACING_FRONT -> Facing.FRONT
                CameraMetadata.LENS_FACING_BACK -> Facing.BACK
                else -> Facing.EXTERNAL
            },
            hardwareLevel = hardwareLevelName(c.safe(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)),
            capabilities = caps,
            focalLengthsMm = c.safe(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList(),
            apertures = c.safe(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList(),
            sensorPhysicalSizeMm = physSize?.let { listOf(it.width, it.height) },
            pixelArray = pixelArray?.let { SizeI(it.width, it.height) },
            activeArray = active?.let { RectI(it.left, it.top, it.right, it.bottom) },
            maxResolutionActiveArray = activeMax?.let { RectI(it.left, it.top, it.right, it.bottom) },
            sensorOrientation = c.safe(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
            isoRange = c.safe(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { IntRangeS(it.lower, it.upper) },
            exposureTimeRangeNs = c.safe(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { LongRangeS(it.lower, it.upper) },
            maxFrameDurationNs = c.safe(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION),
            minFocusDistanceDiopters = c.safe(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            hyperfocalDistanceDiopters = c.safe(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE),
            focusCalibration = when (c.safe(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)) {
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED -> "UNCALIBRATED"
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> "APPROXIMATE"
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> "CALIBRATED"
                else -> null
            },
            afModes = c.safe(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.map { afModeName(it) } ?: emptyList(),
            aeModes = c.safe(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.map { aeModeName(it) } ?: emptyList(),
            awbModes = c.safe(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.map { awbModeName(it) } ?: emptyList(),
            sceneModes = c.safe(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES)?.map { it.toString() } ?: emptyList(),
            evCompensationRange = c.safe(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { IntRangeS(it.lower, it.upper) },
            evCompensationStep = c.safe(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat(),
            maxRegionsAe = c.safe(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
            maxRegionsAf = c.safe(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
            maxRegionsAwb = c.safe(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB) ?: 0,
            aeTargetFpsRanges = c.safe(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.map { IntRangeS(it.lower, it.upper) } ?: emptyList(),
            flashAvailable = c.safe(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false,
            aeLockAvailable = c.safe(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) ?: false,
            awbLockAvailable = c.safe(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) ?: false,
            oisModes = c.safe(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.map { if (it == 1) "ON" else "OFF" } ?: emptyList(),
            videoStabilizationModes = c.safe(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.map { it.toString() } ?: emptyList(),
            noiseReductionModes = c.safe(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.map { nrModeName(it) } ?: emptyList(),
            edgeModes = c.safe(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.map { edgeModeName(it) } ?: emptyList(),
            tonemapModes = c.safe(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.map { it.toString() } ?: emptyList(),
            zoomRatioRange = c.safe(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { FloatRangeS(it.lower, it.upper) },
            maxDigitalZoom = c.safe(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM),
            colorFilterArrangement = c.safe(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)?.let { cfaName(it) },
            whiteLevel = c.safe(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL),
            colorCorrectionModes = ccModes,
            colorTemperatureRange = cctRange,
            colorSpaceProfiles = colorSpaces,
            dynamicRangeProfiles = dynamicRange,
            streams = map?.let { streams(it) } ?: emptyList(),
            maxResolutionStreams = maxResMap?.let { streams(it) } ?: emptyList(),
            extensions = extensions,
            requestKeyCount = runCatching { c.availableCaptureRequestKeys.size }.getOrDefault(0),
            vendorKeys = runCatching {
                c.keys.map { it.name }.filter { !it.startsWith("android.") }.sorted()
            }.getOrDefault(emptyList()),
        )
    }

    private fun streams(map: StreamConfigurationMap): List<StreamFormat> {
        val formats = listOf(
            ImageFormat.JPEG to Fmt.JPEG, ImageFormat.YUV_420_888 to Fmt.YUV_420_888,
            ImageFormat.RAW_SENSOR to Fmt.RAW_SENSOR, ImageFormat.PRIVATE to Fmt.PRIVATE,
            ImageFormat.HEIC to Fmt.HEIC, ImageFormat.RAW10 to Fmt.RAW10, ImageFormat.RAW12 to Fmt.RAW12,
        ) + (if (Build.VERSION.SDK_INT >= 34) listOf(ImageFormat.JPEG_R to Fmt.JPEG_R) else emptyList())
        val supported = runCatching { map.outputFormats.toSet() }.getOrDefault(emptySet())
        return formats.filter { it.first in supported }.mapNotNull { (f, name) ->
            val sizes = runCatching { map.getOutputSizes(f)?.toList() ?: emptyList() }.getOrDefault(emptyList())
            val high = runCatching { map.getHighResolutionOutputSizes(f)?.toList() ?: emptyList() }.getOrDefault(emptyList())
            val all = (sizes + high).distinct().sortedByDescending { it.width.toLong() * it.height }
            if (all.isEmpty()) return@mapNotNull null
            val max = all.first()
            StreamFormat(
                format = name,
                sizes = all.map { SizeI(it.width, it.height) },
                minFrameDurationAtMaxNs = runCatching { map.getOutputMinFrameDuration(f, max) }.getOrNull(),
                stallAtMaxNs = runCatching { map.getOutputStallDuration(f, max) }.getOrNull(),
            )
        }
    }

    companion object {
        private const val TAG = "CapabilityExtractor"

        fun capabilityName(v: Int) = when (v) {
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> Cap.BACKWARD_COMPATIBLE
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> Cap.MANUAL_SENSOR
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> Cap.MANUAL_POST_PROCESSING
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW -> Cap.RAW
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "PRIVATE_REPROCESSING"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> Cap.READ_SENSOR_SETTINGS
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> Cap.BURST_CAPTURE
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV_REPROCESSING"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "DEPTH_OUTPUT"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "CONSTRAINED_HIGH_SPEED_VIDEO"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MOTION_TRACKING -> "MOTION_TRACKING"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> Cap.LOGICAL_MULTI_CAMERA
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME -> "MONOCHROME"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SECURE_IMAGE_DATA -> "SECURE_IMAGE_DATA"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA -> "SYSTEM_CAMERA"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_OFFLINE_PROCESSING -> "OFFLINE_PROCESSING"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR -> Cap.ULTRA_HIGH_RESOLUTION_SENSOR
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING -> "REMOSAIC_REPROCESSING"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT -> Cap.DYNAMIC_RANGE_TEN_BIT
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE -> "STREAM_USE_CASE"
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_COLOR_SPACE_PROFILES -> Cap.COLOR_SPACE_PROFILES
            else -> "UNKNOWN_$v"
        }

        fun hardwareLevelName(v: Int?) = when (v) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            null -> "UNKNOWN"
            else -> "UNKNOWN_$v"
        }

        fun afModeName(v: Int) = when (v) {
            CameraMetadata.CONTROL_AF_MODE_OFF -> "OFF"
            CameraMetadata.CONTROL_AF_MODE_AUTO -> "AUTO"
            CameraMetadata.CONTROL_AF_MODE_MACRO -> "MACRO"
            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO -> "CONTINUOUS_VIDEO"
            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE -> "CONTINUOUS_PICTURE"
            CameraMetadata.CONTROL_AF_MODE_EDOF -> "EDOF"
            else -> "UNKNOWN_$v"
        }

        fun aeModeName(v: Int) = when (v) {
            CameraMetadata.CONTROL_AE_MODE_OFF -> "OFF"
            CameraMetadata.CONTROL_AE_MODE_ON -> "ON"
            CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH -> "ON_AUTO_FLASH"
            CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH -> "ON_ALWAYS_FLASH"
            CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE -> "ON_AUTO_FLASH_REDEYE"
            CameraMetadata.CONTROL_AE_MODE_ON_EXTERNAL_FLASH -> "ON_EXTERNAL_FLASH"
            else -> "UNKNOWN_$v"
        }

        fun awbModeName(v: Int) = when (v) {
            CameraMetadata.CONTROL_AWB_MODE_OFF -> "OFF"
            CameraMetadata.CONTROL_AWB_MODE_AUTO -> "AUTO"
            CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT -> "INCANDESCENT"
            CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT -> "FLUORESCENT"
            CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT -> "WARM_FLUORESCENT"
            CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT -> "DAYLIGHT"
            CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> "CLOUDY_DAYLIGHT"
            CameraMetadata.CONTROL_AWB_MODE_TWILIGHT -> "TWILIGHT"
            CameraMetadata.CONTROL_AWB_MODE_SHADE -> "SHADE"
            else -> "UNKNOWN_$v"
        }

        fun nrModeName(v: Int) = when (v) {
            CameraMetadata.NOISE_REDUCTION_MODE_OFF -> "OFF"
            CameraMetadata.NOISE_REDUCTION_MODE_FAST -> "FAST"
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY -> "HIGH_QUALITY"
            CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL -> "MINIMAL"
            CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG -> "ZERO_SHUTTER_LAG"
            else -> "UNKNOWN_$v"
        }

        fun edgeModeName(v: Int) = when (v) {
            CameraMetadata.EDGE_MODE_OFF -> "OFF"
            CameraMetadata.EDGE_MODE_FAST -> "FAST"
            CameraMetadata.EDGE_MODE_HIGH_QUALITY -> "HIGH_QUALITY"
            CameraMetadata.EDGE_MODE_ZERO_SHUTTER_LAG -> "ZERO_SHUTTER_LAG"
            else -> "UNKNOWN_$v"
        }

        fun cfaName(v: Int) = when (v) {
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> "RGGB"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> "GRBG"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> "GBRG"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> "BGGR"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGB -> "RGB"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_MONO -> "MONO"
            CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_NIR -> "NIR"
            else -> "UNKNOWN_$v"
        }

        fun colorCorrectionModeName(v: Int) = when (v) {
            CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX -> "TRANSFORM_MATRIX"
            CameraMetadata.COLOR_CORRECTION_MODE_FAST -> "FAST"
            CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY -> "HIGH_QUALITY"
            3 -> "CCT"
            else -> "UNKNOWN_$v"
        }

        fun extensionName(v: Int) = when (v) {
            0 -> "AUTOMATIC"
            1 -> "FACE_RETOUCH"
            2 -> "BOKEH"
            3 -> "HDR"
            4 -> "NIGHT"
            else -> "EXTENSION_$v"
        }

        fun dynamicRangeName(v: Long) = when (v) {
            1L -> "STANDARD"
            2L -> "HLG10"
            4L -> "HDR10"
            8L -> "HDR10_PLUS"
            else -> "PROFILE_$v"
        }
    }
}
