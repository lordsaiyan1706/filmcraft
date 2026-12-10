package com.filmcraft.engine.tone

import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.math.clamp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * Parameters of the scene-to-display tone curve. All "tone" style values use the
 * -2..+4 scale familiar to Fujifilm shooters for highlights/shadows, but the curve
 * itself is an original construction.
 */
/** sRGB-encoded value of middle grey (0.18 linear). */
const val NEUTRAL_MID_OUT = 0.46135612950044164

data class ToneParams(
    /** Base slope multiplier around middle grey (1.0 = neutral). Film profiles set this. */
    val baseContrast: Double = 1.0,
    /** User contrast, -1..+1. */
    val contrast: Double = 0.0,
    /** Highlight tone, -2 (softer) .. +4 (harder/brighter). */
    val highlights: Double = 0.0,
    /** Shadow tone, -2 (lifted) .. +4 (deeper). */
    val shadows: Double = 0.0,
    /** Black point, -1 (faded/matte) .. +1 (crushed). */
    val blackPoint: Double = 0.0,
    /** Highlight roll-off softness, 0 (abrupt) .. 1 (very gradual). */
    val rolloff: Double = 0.5,
    /** Extra highlight headroom in stops provided by the dynamic-range mode (0, 1, 2). */
    val drStops: Double = 0.0,
    /** Base toe depth from the film profile, 0..1 (0.5 neutral). */
    val toe: Double = 0.5,
    /** Output level of middle grey (sRGB encoded). [NEUTRAL_MID_OUT] reproduces the input. */
    val midOut: Double = NEUTRAL_MID_OUT,
)

/**
 * Tone curve mapping scene-linear values (middle grey = 0.18) to display-linear output in [0,1].
 *
 * Construction: control points are placed in (stops relative to middle grey, sRGB-encoded output)
 * space. The *base* points reproduce the plain sRGB rendering for DR100, so a neutral curve on
 * ISP-rendered (already display-referred) input is close to identity and does not stack a second
 * S-curve on top of Samsung's tone mapping. Extra headroom from DR200/DR400 is folded into the
 * shoulder. Parameters then reshape deviations from middle grey, the points are made strictly
 * monotone, and a Steffen monotone spline interpolates them. Working in log-input /
 * perceptual-output space distributes precision evenly and keeps the controls predictable.
 */
class ToneCurve(val params: ToneParams) {
    private val spline: MonotoneSpline
    /** Scene stops (relative to grey) that map to output white. */
    val whiteStops: Double
    val blackStops: Double

    init {
        val p = params
        whiteStops = LOG2_DISPLAY_WHITE + clamp(p.drStops, 0.0, 3.0)
        val w = whiteStops
        val compress = LOG2_DISPLAY_WHITE / w
        val ev = doubleArrayOf(-12.0, -8.0, -6.0, -4.5, -3.0, -2.0, -1.0, 0.0, 0.6 / compress, 1.2 / compress, 1.8 / compress, w - 0.4, w)
        val out = DoubleArray(ev.size) { i ->
            val s = if (ev[i] > 0) ev[i] * compress else ev[i]
            TransferFunctions.linearToSrgb(MID_GREY * 2.0.pow(s))
        }
        out[0] = 0.0
        out[ev.size - 1] = 1.0
        val mid = out[7]
        val midTarget = clamp(p.midOut, 0.38, 0.54)
        val contrastK = clamp(p.baseContrast, 0.5, 1.8) * (1.0 + 0.30 * clamp(p.contrast, -1.0, 1.0))
        val h = clamp(p.highlights, -2.0, 4.0)
        val sh = clamp(p.shadows, -2.0, 4.0)
        val toe = clamp(p.toe, 0.0, 1.0)
        for (i in 1 until ev.size - 1) {
            val s = ev[i]
            var d = out[i] - mid
            // Contrast is strongest in the mid-tones and tapers toward the extremes so the
            // end points stay anchored.
            val taper = if (s < 0) 1.0 - smooth(-2.0, -10.0, s) * 0.7 else 1.0 - smooth(1.0, w, s) * 0.6
            d *= 1.0 + (contrastK - 1.0) * taper
            if (s > 0) d *= 1.0 + 0.075 * h * smooth(0.0, 1.5, s)
            if (s < 0) d *= 1.0 + 0.065 * sh * smooth(0.0, -2.0, s)
            // Film toe: deeper toe pulls the lowest stops down.
            if (s < -2.0) d *= 1.0 + 0.30 * (toe - 0.5) * smooth(-2.0, -6.0, s)
            out[i] = midTarget + d
        }
        out[7] = midTarget
        // Highlight roll-off: soft = lower penultimate point (gentler approach to white).
        val roll = clamp(p.rolloff, 0.0, 1.0)
        out[ev.size - 2] = out[ev.size - 2] - 0.05 * (roll - 0.5)
        // Black point: negative lifts (matte), positive crushes.
        val bp = clamp(p.blackPoint, -1.0, 1.0)
        for (i in 0 until 8) {
            val shadowWeight = clamp(1.0 - out[i] / midTarget, 0.0, 1.0)
            out[i] = if (bp < 0) out[i] + (-bp) * 0.08 * shadowWeight else out[i] - bp * 0.06 * shadowWeight
        }
        blackStops = ev[0]
        for (i in out.indices) out[i] = clamp(out[i], 0.0, 1.0)
        out[ev.size - 1] = 1.0
        for (i in 1 until out.size) if (out[i] <= out[i - 1]) out[i] = minOf(1.0, out[i - 1] + 1e-4)
        // If clamping produced a flat run at the top, nudge earlier points down to stay strict.
        for (i in out.size - 2 downTo 0) if (out[i] >= out[i + 1]) out[i] = out[i + 1] - 1e-4
        spline = MonotoneSpline(ev, out)
    }

    private fun smooth(e0: Double, e1: Double, x: Double): Double {
        val t = clamp((x - e0) / (e1 - e0), 0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** Maps a scene-linear value to display-linear output in [0, 1]. */
    fun apply(linear: Double): Double = TransferFunctions.srgbToLinear(applyEncoded(linear))

    /** Maps a scene-linear value to sRGB-encoded output in [0, 1]. */
    fun applyEncoded(linear: Double): Double {
        if (linear <= 0.0) return spline.eval(spline.minX)
        val stops = ln(max(linear, 1e-9) / MID_GREY) / LN2
        return clamp(spline.eval(stops), 0.0, 1.0)
    }

    companion object {
        const val MID_GREY = 0.18
        private val LN2 = ln(2.0)
        /** log2(1/0.18): stops between middle grey and display white. */
        val LOG2_DISPLAY_WHITE = ln(1.0 / MID_GREY) / LN2
    }
}
