package com.filmcraft.engine.pipeline

import com.filmcraft.engine.color.OkLab
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.color.InputEncoding
import com.filmcraft.engine.color.WhiteBalance
import com.filmcraft.engine.film.HueAdjust
import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.engine.math.Mat3
import com.filmcraft.engine.math.angleDiffDeg
import com.filmcraft.engine.math.clamp
import com.filmcraft.engine.math.mix
import com.filmcraft.engine.math.smoothstep
import com.filmcraft.engine.math.wrapDeg
import com.filmcraft.engine.tone.ToneCurve
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tanh

/**
 * A point-wise processing stage. Stages are independent, individually testable and operate in
 * place on a 3-element pixel. Unless documented otherwise, pixels are linear RGB in the working
 * space ([WORKING]).
 */
interface PixelStage {
    val name: String
    fun apply(px: DoubleArray)
}

/** Linear Rec.2020 working space: wide enough that saturation/hue work does not clip. */
val WORKING = RgbColorSpace.REC2020

/** Shared Oklab hue-space helpers bound to the working space. */
internal object WorkingLab {
    private val toXyz = WORKING.toXyz
    private val fromXyz = WORKING.fromXyz

    fun rgbToLch(px: DoubleArray) {
        toXyz.applyInPlace(px); OkLab.fromXyz(px); OkLab.toLch(px)
    }

    fun lchToRgb(px: DoubleArray) {
        OkLab.fromLch(px); OkLab.toXyz(px); fromXyz.applyInPlace(px)
    }

    fun rgbToLab(px: DoubleArray) {
        toXyz.applyInPlace(px); OkLab.fromXyz(px)
    }

    fun labToRgb(px: DoubleArray) {
        OkLab.toXyz(px); fromXyz.applyInPlace(px)
    }
}

/** 1-2. Decode the input transfer function and convert input primaries to the working space. */
class InputStage(private val encoding: InputEncoding, inputSpace: RgbColorSpace) : PixelStage {
    override val name = "input"
    private val toWorking = inputSpace.conversionTo(WORKING)
    override fun apply(px: DoubleArray) {
        if (encoding == InputEncoding.SRGB_DISPLAY) {
            for (i in 0..2) px[i] = TransferFunctions.srgbToLinear(clamp(px[i], 0.0, 1.0))
        }
        toWorking.applyInPlace(px)
    }
}

/** 3. White balance: Bradford temperature/tint correction plus R/B fine shift (luminance-neutral). */
class WhiteBalanceStage(params: WhiteBalanceParams) : PixelStage {
    override val name = "white_balance"
    private val matrix: Mat3

    init {
        var m = Mat3.IDENTITY
        params.kelvinCorrection?.let { k ->
            val cat = WhiteBalance.relativeCorrection(k.referenceKelvin, k.targetKelvin, k.tint)
            m = WORKING.fromXyz * cat * WORKING.toXyz
        }
        if (params.redShift != 0.0 || params.blueShift != 0.0) {
            val r = 2.0.pow(clamp(params.redShift, -9.0, 9.0) * 0.04)
            val b = 2.0.pow(clamp(params.blueShift, -9.0, 9.0) * 0.04)
            val w = WORKING.luminanceWeights
            // Renormalise so that luminance of a neutral is unchanged.
            val norm = 1.0 / (w[0] * r + w[1] + w[2] * b)
            m = Mat3.diagonal(r * norm, norm, b * norm) * m
        }
        matrix = m
    }

    val isIdentity get() = matrix === Mat3.IDENTITY
    override fun apply(px: DoubleArray) = matrix.applyInPlace(px)
}

/** 4. Exposure / dynamic-range gain. */
class ExposureStage(ev: Double) : PixelStage {
    override val name = "exposure"
    private val gain = 2.0.pow(ev)
    override fun apply(px: DoubleArray) {
        px[0] *= gain; px[1] *= gain; px[2] *= gain
    }
}

/** 5. Film channel crosstalk matrix (white preserving). */
class CrosstalkStage(private val matrix: Mat3) : PixelStage {
    override val name = "crosstalk"
    override fun apply(px: DoubleArray) = matrix.applyInPlace(px)
}

/** 6. Monochrome conversion with spectral channel weights. */
class MonochromeStage(weights: DoubleArray) : PixelStage {
    override val name = "monochrome"
    private val w = weights.copyOf()
    override fun apply(px: DoubleArray) {
        val y = max(0.0, w[0] * px[0] + w[1] * px[1] + w[2] * px[2])
        px[0] = y; px[1] = y; px[2] = y
    }
}

/** Smooth periodic interpolation of per-anchor hue adjustments (normalised Gaussian kernel). */
class HueField(private val adjust: (HueAnchor) -> HueAdjust, private val sigmaDeg: Double = 24.0) {
    private val anchors = HueAnchor.entries
    private val values = anchors.map(adjust)

    /** Returns [hueShift, saturation, lightness] at [hueDeg]. */
    fun sample(hueDeg: Double, out: DoubleArray) {
        var ws = 0.0; var hs = 0.0; var ss = 0.0; var ls = 0.0
        for (i in anchors.indices) {
            val d = angleDiffDeg(hueDeg, anchors[i].degrees) / sigmaDeg
            val w = exp(-d * d)
            ws += w
            hs += w * values[i].hueShift
            ss += w * values[i].saturation
            ls += w * values[i].lightness
        }
        out[0] = hs / ws; out[1] = ss / ws; out[2] = ls / ws
    }
}

/** Skin-tone mask in Oklab LCh: moderate-chroma oranges. Returns 0..1. */
internal fun skinMask(l: Double, c: Double, h: Double): Double {
    val dh = angleDiffDeg(h, SKIN_HUE) / 16.0
    val hueW = exp(-dh * dh)
    val chromaW = smoothstep(0.015, 0.04, c) * (1.0 - smoothstep(0.13, 0.19, c))
    val lightW = smoothstep(0.25, 0.45, l) * (1.0 - smoothstep(0.92, 0.98, l))
    return hueW * chromaW * lightW
}

internal const val SKIN_HUE = 55.0

/**
 * 7. Hue-specific rendering in Oklab LCh: per-hue rotation, chroma scale and lightness offset.
 * Neutrals are untouched (weight ramps in with chroma). Skin tones are protected by attenuating
 * every adjustment inside the skin mask by [skinProtection].
 */
class HueStage(private val field: HueField, private val skinProtection: Double) : PixelStage {
    override val name = "hue"
    private val s = DoubleArray(3)
    override fun apply(px: DoubleArray) {
        WorkingLab.rgbToLch(px)
        val l = px[0]; val c = px[1]; val h = px[2]
        val cw = smoothstep(0.0, 0.05, c)
        if (cw > 0.0) {
            field.sample(h, s)
            val protect = 1.0 - clamp(skinProtection, 0.0, 1.0) * skinMask(l, c, h)
            val k = cw * protect
            px[2] = wrapDeg(h + s[0] * k)
            px[1] = c * mix(1.0, s[1], k)
            px[0] = l + s[2] * k * smoothstep(0.0, 0.1, c)
        }
        WorkingLab.lchToRgb(px)
    }
}

/**
 * 8. Tone curve. Blends a per-channel application (film-like: highlights desaturate, hues drift
 * slightly) with a max-RGB ratio application (hue- and saturation-preserving) by [hueFidelity].
 * Output is display-linear in [0, 1].
 */
class ToneStage(private val curve: ToneCurve, private val hueFidelity: Double) : PixelStage {
    override val name = "tone"

    /**
     * Channels can go slightly negative after crosstalk/hue work on extreme colours. Instead of a
     * hard max(0, x) (a kink that shows up as banding and LUT error) values below [TOE_K] roll off
     * exponentially toward zero with C1 continuity.
     */
    private fun softFloor(x: Double): Double = if (x >= TOE_K) x else TOE_K * exp((x - TOE_K) / TOE_K)

    override fun apply(px: DoubleArray) {
        val r = softFloor(px[0]); val g = softFloor(px[1]); val b = softFloor(px[2])
        val pr = curve.apply(r); val pg = curve.apply(g); val pb = curve.apply(b)
        val n = max(r, max(g, b))
        val f = clamp(hueFidelity, 0.0, 1.0)
        if (n <= 1e-9) {
            px[0] = pr; px[1] = pg; px[2] = pb
            return
        }
        val ratio = curve.apply(n) / n
        px[0] = mix(pr, r * ratio, f)
        px[1] = mix(pg, g * ratio, f)
        px[2] = mix(pb, b * ratio, f)
    }

    private companion object {
        const val TOE_K = 0.004
    }
}

/**
 * 9-11. Display-referred colour finishing in Oklab: split toning, colour chrome, blue colour chrome
 * and global saturation with a soft chroma limit. Grouped to avoid repeated conversions, but each
 * effect is independently parameterised and can be disabled.
 */
class FinishingStage(
    private val highlightA: Double,
    private val highlightB: Double,
    private val shadowA: Double,
    private val shadowB: Double,
    private val colorChrome: Double,
    private val blueChrome: Double,
    private val saturation: Double,
    private val skinProtection: Double,
    private val monochrome: Boolean,
) : PixelStage {
    override val name = "finishing"

    override fun apply(px: DoubleArray) {
        WorkingLab.rgbToLab(px)
        val l = px[0]
        // Split toning weighted by lightness.
        val hw = smoothstep(0.55, 0.95, l)
        val sw = 1.0 - smoothstep(0.1, 0.5, l)
        px[1] += highlightA * hw + shadowA * sw
        px[2] += highlightB * hw + shadowB * sw
        OkLab.toLch(px)
        var c = px[1]; val h = px[2]; var lo = px[0]
        if (!monochrome && c > 1e-6) {
            val skin = skinMask(lo, c, h) * clamp(skinProtection, 0.0, 1.0)
            // Colour chrome: deepen (darken) highly saturated colours to restore gradation;
            // fades out in highlights to preserve detail.
            if (colorChrome > 0) {
                val sat = smoothstep(0.08, 0.22, c)
                val hi = 1.0 - smoothstep(0.75, 0.95, lo)
                lo -= colorChrome * 0.07 * sat * hi * (1.0 - 0.6 * skin)
                c *= 1.0 + colorChrome * 0.05 * sat
            }
            // Blue colour chrome: dedicated treatment of blues/cyans (sky).
            if (blueChrome > 0) {
                val d = angleDiffDeg(h, 250.0) / 35.0
                val bw = exp(-d * d) * smoothstep(0.03, 0.12, c)
                val hi = 1.0 - smoothstep(0.8, 0.97, lo)
                lo -= blueChrome * 0.08 * bw * hi
                c *= 1.0 + blueChrome * 0.10 * bw
            }
            // Global saturation, attenuated on skin and soft-limited to avoid garish colour.
            val satK = mix(saturation, 1.0 + (saturation - 1.0) * 0.35, skin)
            c *= satK
            c = CHROMA_LIMIT * tanh(c / CHROMA_LIMIT)
        }
        px[0] = clamp(lo, 0.0, 1.0); px[1] = c; px[2] = h
        OkLab.fromLch(px)
        WorkingLab.labToRgb(px)
    }

    companion object {
        private const val CHROMA_LIMIT = 0.34
    }
}

/**
 * Maximum in-gamut Oklab chroma of an RGB space as a function of (L, h), tabulated once per space.
 *
 * Near the primaries the true boundary has sharp ridges (along the black->primary edges the
 * maximum chroma changes extremely fast with hue). Mapping colours against that exact boundary
 * produces near-discontinuities. The table therefore stores the minimum over a +/-[HUE_SMOOTH_DEG]
 * neighbourhood, a conservative, smooth boundary; bilinear lookup keeps it continuous.
 */
class GamutBoundary private constructor(private val space: RgbColorSpace) {
    private val table = FloatArray((L_STEPS + 1) * H_STEPS)

    init {
        val raw = FloatArray((L_STEPS + 1) * H_STEPS)
        val tmp = DoubleArray(3)
        for (li in 0..L_STEPS) for (hi in 0 until H_STEPS) {
            raw[li * H_STEPS + hi] = exactMax(li.toDouble() / L_STEPS, hi * 360.0 / H_STEPS, tmp).toFloat()
        }
        val w = (HUE_SMOOTH_DEG * H_STEPS / 360.0).toInt()
        for (li in 0..L_STEPS) for (hi in 0 until H_STEPS) {
            var m = Float.MAX_VALUE
            for (d in -w..w) m = minOf(m, raw[li * H_STEPS + Math.floorMod(hi + d, H_STEPS)])
            table[li * H_STEPS + hi] = m
        }
    }

    private fun exactMax(l: Double, h: Double, tmp: DoubleArray): Double {
        if (l <= 0.0 || l >= 1.0) return 0.0
        var lo = 0.0; var hi = 0.5
        repeat(20) {
            val mid = (lo + hi) / 2
            tmp[0] = l; tmp[1] = mid; tmp[2] = h
            OkLab.fromLch(tmp); OkLab.toXyz(tmp); space.fromXyz.applyInPlace(tmp)
            val e = 1e-7
            val inside = tmp[0] >= -e && tmp[1] >= -e && tmp[2] >= -e && tmp[0] <= 1 + e && tmp[1] <= 1 + e && tmp[2] <= 1 + e
            if (inside) lo = mid else hi = mid
        }
        return lo
    }

    fun maxChroma(l: Double, h: Double): Double {
        val fl = clamp(l, 0.0, 1.0) * L_STEPS
        val fh = wrapDeg(h) * H_STEPS / 360.0
        val l0 = minOf(fl.toInt(), L_STEPS - 1); val h0 = fh.toInt() % H_STEPS
        val h1 = (h0 + 1) % H_STEPS
        val tl = fl - l0; val th = fh - fh.toInt()
        val a = table[l0 * H_STEPS + h0] + (table[l0 * H_STEPS + h1] - table[l0 * H_STEPS + h0]) * th
        val b = table[(l0 + 1) * H_STEPS + h0] + (table[(l0 + 1) * H_STEPS + h1] - table[(l0 + 1) * H_STEPS + h0]) * th
        return a + (b - a) * tl
    }

    companion object {
        private const val L_STEPS = 200
        private const val H_STEPS = 720
        const val HUE_SMOOTH_DEG = 3.0
        private val cache = java.util.concurrent.ConcurrentHashMap<RgbColorSpace, GamutBoundary>()
        fun of(space: RgbColorSpace): GamutBoundary = cache.getOrPut(space) { GamutBoundary(space) }
    }
}

/**
 * 12-13. Soft gamut mapping into the output space followed by the output transfer function.
 *
 * Chroma above [KNEE] of the (smoothed) gamut boundary at the pixel's Oklab lightness and hue is
 * compressed smoothly (tanh) toward the boundary. Compared with hard clipping this keeps
 * gradation in saturated skies and flowers instead of flattening them, and the resulting function
 * is smooth, which keeps 3D-LUT interpolation error low. A final clamp removes the residual
 * overshoot (< 1e-3) from boundary interpolation.
 */
class OutputStage(private val outputSpace: RgbColorSpace) : PixelStage {
    override val name = "output"
    private val tmp = DoubleArray(3)
    private val boundary = GamutBoundary.of(outputSpace)

    override fun apply(px: DoubleArray) {
        WorkingLab.rgbToLch(px)
        val l = clamp(px[0], 0.0, 1.0); val c = px[1]; val h = px[2]
        var outC = c
        if (l <= 0.0 || l >= 1.0) {
            outC = 0.0
        } else if (c > 1e-7) {
            val cMax = boundary.maxChroma(l, h)
            val knee = KNEE * cMax
            if (c > knee) {
                val range = cMax - knee
                outC = if (range <= 1e-9) knee else knee + range * tanh((c - knee) / range)
            }
        }
        tmp[0] = l; tmp[1] = outC; tmp[2] = h
        OkLab.fromLch(tmp); OkLab.toXyz(tmp); outputSpace.fromXyz.applyInPlace(tmp)
        for (i in 0..2) px[i] = TransferFunctions.linearToSrgb(clamp(tmp[i], 0.0, 1.0))
    }

    fun maxChroma(l: Double, h: Double): Double = boundary.maxChroma(l, h)

    companion object {
        /** Fraction of the gamut boundary below which chroma is untouched. */
        const val KNEE = 0.82
    }
}
