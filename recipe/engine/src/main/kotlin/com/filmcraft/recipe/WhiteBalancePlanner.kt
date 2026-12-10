package com.filmcraft.recipe

import com.filmcraft.engine.pipeline.WhiteBalanceParams

/** Camera-side AWB setting, mapped to Camera2 constants by the camera module. */
enum class HalAwb { AUTO, DAYLIGHT, CLOUDY, SHADE, INCANDESCENT, FLUORESCENT, WARM_FLUORESCENT, CCT }

/** What the camera HAL can do for white balance on the active lens. */
data class WbHalSupport(
    val awbModes: Set<HalAwb>,
    /** Android 16 COLOR_CORRECTION_MODE_CCT support and its Kelvin range. */
    val cctRange: ClosedFloatingPointRange<Double>? = null,
)

/**
 * How a white-balance setting is executed.
 * @property halAwb AWB mode requested from the camera.
 * @property halKelvin / [halTint] used when [halAwb] is CCT.
 * @property engineCorrection temperature correction the engine applies because the HAL could not.
 * @property approximate true when the result relies on an assumed HAL preset temperature.
 */
data class WbPlan(
    val halAwb: HalAwb,
    val halKelvin: Double? = null,
    val halTint: Double? = null,
    val engineCorrection: WhiteBalanceParams.KelvinCorrection? = null,
    val approximate: Boolean = false,
)

object WhiteBalancePlanner {
    /**
     * Nominal temperature assumed for the HAL daylight preset when the engine has to synthesise a
     * Kelvin value relative to it. Camera2 does not report preset temperatures; this assumption is
     * flagged via [WbPlan.approximate] and listed in docs/KNOWN_LIMITATIONS.md.
     */
    const val HAL_DAYLIGHT_KELVIN = 5500.0

    fun plan(s: WhiteBalanceSettings, hal: WbHalSupport): WbPlan {
        val preset = when (s.mode) {
            WbMode.DAYLIGHT -> HalAwb.DAYLIGHT
            WbMode.CLOUDY -> HalAwb.CLOUDY
            WbMode.SHADE -> HalAwb.SHADE
            WbMode.TUNGSTEN -> HalAwb.INCANDESCENT
            WbMode.FLUORESCENT -> HalAwb.FLUORESCENT
            WbMode.WARM_FLUORESCENT -> HalAwb.WARM_FLUORESCENT
            else -> null
        }
        return when {
            s.mode == WbMode.AUTO -> WbPlan(HalAwb.AUTO)
            preset != null && preset in hal.awbModes -> WbPlan(preset)
            preset != null -> viaDaylight(s.mode.nominalKelvin!!, 0.0, hal)
            // KELVIN
            hal.cctRange != null && s.kelvin.toDouble() in hal.cctRange ->
                WbPlan(HalAwb.CCT, halKelvin = s.kelvin.toDouble(), halTint = s.tint.toDouble())
            else -> viaDaylight(s.kelvin.toDouble(), s.tint.toDouble(), hal)
        }
    }

    private fun viaDaylight(kelvin: Double, tint: Double, hal: WbHalSupport): WbPlan =
        if (HalAwb.DAYLIGHT in hal.awbModes) {
            WbPlan(
                HalAwb.DAYLIGHT,
                engineCorrection = WhiteBalanceParams.KelvinCorrection(HAL_DAYLIGHT_KELVIN, kelvin, tint),
                approximate = true,
            )
        } else {
            // Without a fixed HAL reference a Kelvin value cannot be honoured; stay on auto.
            WbPlan(HalAwb.AUTO, approximate = true)
        }
}
