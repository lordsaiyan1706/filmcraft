package com.filmcraft.camera.controls

import com.filmcraft.camera.capabilities.CameraModule
import com.filmcraft.camera.capabilities.IntRangeS
import com.filmcraft.recipe.DynamicRange
import com.filmcraft.recipe.HalAwb
import com.filmcraft.recipe.WbPlan
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class AePlan { OFF, ON, ON_AUTO_FLASH, ON_ALWAYS_FLASH }
enum class AfPlan { OFF, AUTO, CONTINUOUS_PICTURE }
enum class FlashPlan { OFF, TORCH }

/**
 * Hardware-level request settings derived from user controls and capabilities. Null means
 * "leave the template default". Everything is validated against the [CameraModule], and any
 * request that cannot be honoured is listed in [warnings] instead of being silently faked.
 */
data class RequestPlan(
    val ae: AePlan,
    val sensitivity: Int? = null,
    val exposureTimeNs: Long? = null,
    val frameDurationNs: Long? = null,
    val aeCompensationIndex: Int = 0,
    val aeLock: Boolean = false,
    val aeRegions: List<MeteringRect> = emptyList(),
    val af: AfPlan,
    val focusDistance: Float? = null,
    val afRegions: List<MeteringRect> = emptyList(),
    /** Monotonic id; when it changes the session sends a one-shot AF trigger. */
    val afTriggerId: Long = 0,
    val awb: HalAwb = HalAwb.AUTO,
    val cctKelvin: Int? = null,
    val cctTint: Int? = null,
    val awbLock: Boolean = false,
    val flash: FlashPlan = FlashPlan.OFF,
    val zoomRatio: Float? = null,
    val fpsRange: IntRangeS? = null,
    val ois: Boolean? = null,
    /** ISP noise reduction for the still (preview keeps the HAL default). */
    val stillNoiseReduction: StillNr = StillNr.HIGH_QUALITY,
    /** DR stops actually applied by this plan (exposure lowered by this much). */
    val appliedDrStops: Int = 0,
    /** ISO shown to the user (sensor ISO x 2^DR in manual mode). */
    val effectiveIso: Int? = null,
    val warnings: List<String> = emptyList(),
)

/** Camera NOISE_REDUCTION_MODE used for stills. */
enum class StillNr(val halName: String) { HIGH_QUALITY("HIGH_QUALITY"), MINIMAL("MINIMAL"), OFF("OFF") }

/** Inputs that come from the active recipe. */
data class RecipeCaptureInputs(
    val dynamicRange: DynamicRange = DynamicRange.DR100,
    val exposureBiasEv: Double = 0.0,
    val wb: WbPlan = WbPlan(HalAwb.AUTO),
    /** Recipe texture.noiseReduction: 0 = standard, <= -1 = low, <= -3 = off. */
    val noiseReduction: Double = 0.0,
    /**
     * Additional underexposure for multi-frame HDR (zero-shutter-lag stream), applied and lifted
     * exactly like DR stops. Total DR + HDR is limited to [MAX_TOTAL_UNDEREXPOSURE].
     */
    val hdrExtraStops: Int = 0,
)

const val MAX_TOTAL_UNDEREXPOSURE = 2

object RequestPlanner {
    private const val SPOT_SIZE = 0.06f
    private const val CENTER_SIZE = 0.45f
    private const val AF_SIZE = 0.12f

    fun plan(
        module: CameraModule,
        controls: CaptureControls,
        recipe: RecipeCaptureInputs,
        mapper: MeteringMapper?,
        zoomRatio: Float? = null,
    ): RequestPlan {
        val warnings = mutableListOf<String>()

        // ---- Exposure (+ dynamic range) ----
        var exposureMode = controls.exposureMode
        if (exposureMode == ExposureMode.MANUAL && !(module.supportsManualSensor && "OFF" in module.aeModes)) {
            warnings += "Manual exposure is not supported by this camera; using auto exposure"
            exposureMode = ExposureMode.AUTO
        }
        val requestedDr = min(recipe.dynamicRange.stops + recipe.hdrExtraStops, max(recipe.dynamicRange.stops, MAX_TOTAL_UNDEREXPOSURE))
        var appliedDr = 0
        var aeIndex = 0
        var sensitivity: Int? = null
        var exposureTime: Long? = null
        var frameDuration: Long? = null
        var effectiveIso: Int? = null
        if (exposureMode == ExposureMode.AUTO) {
            val step = module.evCompensationStep?.takeIf { it > 0f }
            val range = module.evCompensationRange
            if (step == null || range == null || (range.lower == 0 && range.upper == 0)) {
                if (controls.evCompensation != 0f || recipe.exposureBiasEv != 0.0) warnings += "Exposure compensation is not supported"
                if (requestedDr > 0) warnings += "${recipe.dynamicRange.label} needs exposure compensation; rendered as DR100"
            } else {
                val userIdx = ((controls.evCompensation + recipe.exposureBiasEv) / step).roundToInt().coerceIn(range.lower, range.upper)
                // Lower exposure by the DR stops, as far as the compensation range allows.
                val stopsAvailable = floor((userIdx - range.lower) * step + 1e-4).toInt()
                appliedDr = min(requestedDr, max(stopsAvailable, 0))
                if (appliedDr < requestedDr) warnings += "${recipe.dynamicRange.label} limited to DR${100 shl appliedDr} by the exposure compensation range"
                aeIndex = (userIdx - (appliedDr / step).roundToInt()).coerceIn(range.lower, range.upper)
            }
        } else {
            val isoRange = module.isoRange!!
            val expRange = module.exposureTimeRangeNs!!
            val wanted = controls.iso
            // DR in manual: the sensor runs at ISO / 2^DR and the engine restores mid-tones.
            appliedDr = requestedDr
            while (appliedDr > 0 && wanted / 2.0.pow(appliedDr) < isoRange.lower) appliedDr--
            if (appliedDr < requestedDr) warnings += "${recipe.dynamicRange.label} needs ISO ≥ ${isoRange.lower shl requestedDr}; using DR${100 shl appliedDr}"
            sensitivity = (wanted / 2.0.pow(appliedDr)).roundToInt().coerceIn(isoRange.lower, isoRange.upper)
            effectiveIso = (sensitivity * 2.0.pow(appliedDr)).roundToInt()
            exposureTime = controls.exposureTimeNs.coerceIn(expRange.lower, expRange.upper)
            if (exposureTime != controls.exposureTimeNs) warnings += "Shutter speed limited by the sensor"
            frameDuration = max(exposureTime, (1e9 / max(controls.targetFps, 1)).roundToLong())
            module.maxFrameDurationNs?.let { frameDuration = min(frameDuration!!, it) }
        }

        val ae = when {
            exposureMode == ExposureMode.MANUAL -> AePlan.OFF
            !module.flashAvailable || controls.flash == FlashMode.OFF || controls.flash == FlashMode.TORCH -> AePlan.ON
            controls.flash == FlashMode.AUTO && "ON_AUTO_FLASH" in module.aeModes -> AePlan.ON_AUTO_FLASH
            controls.flash == FlashMode.ON && "ON_ALWAYS_FLASH" in module.aeModes -> AePlan.ON_ALWAYS_FLASH
            else -> { warnings += "Flash mode not supported"; AePlan.ON }
        }
        val flash = if (controls.flash == FlashMode.TORCH && module.flashAvailable) FlashPlan.TORCH else FlashPlan.OFF
        if (controls.flash != FlashMode.OFF && !module.flashAvailable) warnings += "This camera has no flash"

        // ---- Metering regions ----
        val aeRegions = if (mapper != null && module.supportsAeRegions && exposureMode == ExposureMode.AUTO) {
            when (controls.metering) {
                Metering.MULTI -> emptyList()
                Metering.CENTER -> listOf(mapper.region(controls.meteringPoint ?: NormPoint(0.5f, 0.5f), CENTER_SIZE))
                Metering.SPOT -> listOf(mapper.region(controls.meteringPoint ?: NormPoint(0.5f, 0.5f), SPOT_SIZE))
            }
        } else {
            if (controls.metering != Metering.MULTI) warnings += "Metering regions are not supported"
            emptyList()
        }

        // ---- Focus ----
        var af: AfPlan
        var focusDistance: Float? = null
        var afRegions = emptyList<MeteringRect>()
        var triggerId = 0L
        when (val f = controls.focus) {
            FocusMode.Continuous -> af = if ("CONTINUOUS_PICTURE" in module.afModes) AfPlan.CONTINUOUS_PICTURE
            else if ("AUTO" in module.afModes) AfPlan.AUTO else AfPlan.OFF
            is FocusMode.Locked -> {
                af = if ("AUTO" in module.afModes) AfPlan.AUTO else AfPlan.OFF
                if (af == AfPlan.AUTO) {
                    triggerId = f.triggerId
                    if (f.point != null && mapper != null && module.supportsAfRegions) afRegions = listOf(mapper.region(f.point, AF_SIZE))
                } else warnings += "Autofocus is not available on this camera (fixed focus)"
            }
            is FocusMode.Manual -> {
                if (module.supportsManualFocus && "OFF" in module.afModes) {
                    af = AfPlan.OFF
                    focusDistance = f.diopters.coerceIn(0f, module.minFocusDistanceDiopters!!)
                } else {
                    warnings += "Manual focus is not supported by this camera"
                    af = if ("CONTINUOUS_PICTURE" in module.afModes) AfPlan.CONTINUOUS_PICTURE else AfPlan.OFF
                }
            }
        }

        // ---- White balance ----
        var awb = recipe.wb.halAwb
        val awbName = when (awb) {
            HalAwb.AUTO -> "AUTO"; HalAwb.DAYLIGHT -> "DAYLIGHT"; HalAwb.CLOUDY -> "CLOUDY_DAYLIGHT"; HalAwb.SHADE -> "SHADE"
            HalAwb.INCANDESCENT -> "INCANDESCENT"; HalAwb.FLUORESCENT -> "FLUORESCENT"; HalAwb.WARM_FLUORESCENT -> "WARM_FLUORESCENT"
            HalAwb.CCT -> null
        }
        if (awb == HalAwb.CCT && module.colorTemperatureRange == null) {
            warnings += "Colour temperature control not supported; using auto white balance"
            awb = HalAwb.AUTO
        } else if (awbName != null && awbName !in module.awbModes && module.awbModes.isNotEmpty()) {
            warnings += "White balance preset not supported; using auto"
            awb = HalAwb.AUTO
        }

        // ---- Frame rate ----
        val fps = chooseFpsRange(module.aeTargetFpsRanges, controls.targetFps)

        val ois = when {
            module.oisModes.contains("ON") -> controls.opticalStabilization
            else -> null
        }

        val wantedNr = when {
            recipe.noiseReduction <= -3.0 -> StillNr.OFF
            recipe.noiseReduction <= -1.0 -> StillNr.MINIMAL
            else -> StillNr.HIGH_QUALITY
        }
        // Fall back towards HIGH_QUALITY when the HAL lacks the requested mode.
        val stillNr = listOf(wantedNr, StillNr.MINIMAL, StillNr.HIGH_QUALITY)
            .firstOrNull { it.halName in module.noiseReductionModes } ?: StillNr.HIGH_QUALITY
        if (stillNr != wantedNr) warnings += "Noise reduction ${wantedNr.name.lowercase()} not supported; using ${stillNr.name.lowercase()}"

        return RequestPlan(
            ae = ae, sensitivity = sensitivity, exposureTimeNs = exposureTime, frameDurationNs = frameDuration,
            aeCompensationIndex = aeIndex, aeLock = controls.aeLock && exposureMode == ExposureMode.AUTO && module.aeLockAvailable, aeRegions = aeRegions,
            af = af, focusDistance = focusDistance, afRegions = afRegions, afTriggerId = triggerId,
            awb = awb, cctKelvin = recipe.wb.halKelvin?.roundToInt()?.takeIf { awb == HalAwb.CCT },
            cctTint = recipe.wb.halTint?.roundToInt()?.takeIf { awb == HalAwb.CCT },
            awbLock = controls.awbLock && module.awbLockAvailable, flash = flash, zoomRatio = zoomRatio, fpsRange = fps, ois = ois, stillNoiseReduction = stillNr,
            appliedDrStops = appliedDr, effectiveIso = effectiveIso, warnings = warnings,
        )
    }

    /**
     * Picks an AE target range for preview. Prefers a fixed [target, target] range (steady frame
     * pacing for the GPU pipeline), then a range whose upper bound is the target, else the
     * highest range at or below it. Returns null when the HAL lists nothing (template default).
     */
    fun chooseFpsRange(ranges: List<IntRangeS>, target: Int): IntRangeS? {
        if (ranges.isEmpty()) return null
        ranges.firstOrNull { it.lower == target && it.upper == target }?.let { return it }
        ranges.filter { it.upper == target }.minByOrNull { it.lower }?.let { return it }
        return ranges.filter { it.upper <= target }.maxWithOrNull(compareBy({ it.upper }, { it.lower }))
            ?: ranges.minBy { it.upper }
    }

    fun supports60Fps(module: CameraModule): Boolean = module.aeTargetFpsRanges.any { it.upper >= 60 }
}
