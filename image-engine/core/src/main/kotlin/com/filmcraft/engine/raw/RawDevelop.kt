package com.filmcraft.engine.raw

import com.filmcraft.engine.color.TransferFunctions
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Noise-reduction strengths (0 = off, 1 = default). */
data class DenoiseParams(val luma: Double = 1.0, val chroma: Double = 1.0)

/**
 * Reference RAW development in double precision. The GPU path (StillRenderer.renderRaw) mirrors
 * every step and is checked against this on the device; tests here check each step against
 * known inputs. Intended for small images (tests, validation charts), not full frames.
 *
 * Steps, all in linear light:
 *  1. normalise: (raw - black) / (white - black), x lens shading gain x white-balance gain
 *  2. demosaic: Malvar-He-Cutler gradient-corrected bilinear interpolation (5x5)
 *  3. highlights: clamp channels to the level where the weakest-gain channel clips, so clipped
 *     areas go neutral instead of magenta
 *  4. colour: camera RGB -> linear sRGB with the frame's colour-correction matrix
 *  5. noise: joint-bilateral luminance (5x5) and wide chroma (7x7 taps, stride 2) filtering,
 *     with range limits from the sensor's noise model
 *  6. tone: exposure gain, [BaseCurve] (filmic), sRGB encoding -> display-referred image that
 *     enters the colour engine exactly like the camera's processed YUV would
 */
object RawDevelop {

    fun normalize(mosaic: ShortArray, m: RawMetadata): DoubleArray {
        val w = m.width; val h = m.height
        val out = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val idx = (y and 1) * 2 + (x and 1)
            val gi = m.cfa.gainIndex(x, y)
            val raw = (mosaic[y * w + x].toInt() and 0xFFFF).toDouble()
            val b = m.black[idx].toDouble()
            val lsc = m.shading?.gain(gi, x.toDouble(), y.toDouble(), w, h) ?: 1.0
            out[y * w + x] = (raw - b) / (m.white - b) * lsc * m.wbGains[gi]
        }
        return out
    }

    /** Lens shading and white balance on an already level-normalised mosaic (merged RAW), in place. */
    fun applyGains(levels: DoubleArray, m: RawMetadata) {
        val w = m.width; val h = m.height
        for (y in 0 until h) for (x in 0 until w) {
            val gi = m.cfa.gainIndex(x, y)
            val lsc = m.shading?.gain(gi, x.toDouble(), y.toDouble(), w, h) ?: 1.0
            levels[y * w + x] *= lsc * m.wbGains[gi]
        }
    }

    /**
     * Develops a merged burst ([levels]: normalised mosaic, no gains). Noise reduction uses the
     * sensor noise model divided by [effectiveFrames] (averaging N frames divides variance by N).
     */
    fun developMerged(levels: DoubleArray, m: RawMetadata, gain: Double, effectiveFrames: Double, dn: DenoiseParams = DenoiseParams()): DoubleArray {
        val n = levels.copyOf().also { applyGains(it, m) }
        val rgb = demosaic(n, m.width, m.height, m.cfa)
        toLinearSrgb(rgb, m)
        val f = effectiveFrames.coerceAtLeast(1.0)
        val den = denoise(rgb, m.width, m.height, (m.noise?.meanS ?: DEFAULT_S) / f, (m.noise?.meanO ?: DEFAULT_O) / f, dn)
        render(den, gain)
        return den
    }

    /** Malvar-He-Cutler demosaic. Returns interleaved RGB (3 * w * h). */
    fun demosaic(n: DoubleArray, w: Int, h: Int, cfa: CfaPattern): DoubleArray {
        val out = DoubleArray(w * h * 3)
        fun p(x: Int, y: Int) = n[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        for (y in 0 until h) for (x in 0 until w) {
            val c = cfa.channel(x, y)
            val center = p(x, y)
            // Neighbour sums used by the MHC kernels.
            val cross1 = p(x - 1, y) + p(x + 1, y) + p(x, y - 1) + p(x, y + 1)
            val cross2 = p(x - 2, y) + p(x + 2, y) + p(x, y - 2) + p(x, y + 2)
            val diag1 = p(x - 1, y - 1) + p(x + 1, y - 1) + p(x - 1, y + 1) + p(x + 1, y + 1)
            val h1 = p(x - 1, y) + p(x + 1, y)
            val v1 = p(x, y - 1) + p(x, y + 1)
            val h2 = p(x - 2, y) + p(x + 2, y)
            val v2 = p(x, y - 2) + p(x, y + 2)
            var r: Double; var g: Double; var b: Double
            if (c == 1) {
                g = center
                // Colour of horizontal neighbours.
                val hc = cfa.channel(x + 1, y)
                val alongRow = (5 * center - diag1 - h2 + 0.5 * v2 + 4 * h1) / 8.0 // neighbours in the row
                val alongCol = (5 * center - diag1 - v2 + 0.5 * h2 + 4 * v1) / 8.0 // neighbours in the column
                if (hc == 0) { r = alongRow; b = alongCol } else { b = alongRow; r = alongCol }
            } else {
                val gAt = (4 * center + 2 * cross1 - cross2) / 8.0
                val other = (6 * center + 2 * diag1 - 1.5 * cross2) / 8.0
                g = gAt
                if (c == 0) { r = center; b = other } else { b = center; r = other }
            }
            val o = (y * w + x) * 3
            out[o] = r; out[o + 1] = g; out[o + 2] = b
        }
        return out
    }

    /** Highlight clamp + colour matrix, in place. */
    fun toLinearSrgb(rgb: DoubleArray, m: RawMetadata) {
        val w = m.width; val h = m.height
        val minWb = m.minWbGain.toDouble()
        for (y in 0 until h) for (x in 0 until w) {
            val lscMin = m.shading?.let { s -> (0..3).minOf { s.gain(it, x.toDouble(), y.toDouble(), w, h) } } ?: 1.0
            val clip = minWb * lscMin
            val o = (y * w + x) * 3
            val r = min(rgb[o], clip); val g = min(rgb[o + 1], clip); val b = min(rgb[o + 2], clip)
            val c = m.ccm
            rgb[o] = c[0, 0] * r + c[0, 1] * g + c[0, 2] * b
            rgb[o + 1] = c[1, 0] * r + c[1, 1] * g + c[1, 2] * b
            rgb[o + 2] = c[2, 0] * r + c[2, 1] * g + c[2, 2] * b
        }
    }

    const val LUMA_SPATIAL_SIGMA = 1.5
    const val LUMA_RANGE_K = 1.5
    const val CHROMA_SPATIAL_SIGMA = 4.0
    const val CHROMA_RANGE_K = 3.0
    /** Used when the camera reports no noise model. */
    const val DEFAULT_S = 1e-4
    const val DEFAULT_O = 1e-6

    /** Joint-bilateral noise reduction in a luma/chroma split of linear RGB. Returns a new array. */
    fun denoise(rgb: DoubleArray, w: Int, h: Int, noiseS: Double, noiseO: Double, p: DenoiseParams): DoubleArray {
        val n = w * h
        val yy = DoubleArray(n); val cr = DoubleArray(n); val cb = DoubleArray(n)
        for (i in 0 until n) {
            val r = rgb[i * 3]; val g = rgb[i * 3 + 1]; val b = rgb[i * 3 + 2]
            yy[i] = (r + 2 * g + b) / 4; cr[i] = r - g; cb[i] = b - g
        }
        fun at(a: DoubleArray, x: Int, y: Int) = a[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        val out = DoubleArray(n * 3)
        for (y in 0 until h) for (x in 0 until w) {
            val yp = yy[y * w + x]
            val sigma = sqrt(max(noiseS * max(yp, 0.0) + noiseO, 1e-12))
            var yOut = yp
            if (p.luma > 0) {
                val rs = LUMA_RANGE_K * p.luma * sigma
                var sw = 0.0; var sy = 0.0
                for (dy in -2..2) for (dx in -2..2) {
                    val q = at(yy, x + dx, y + dy)
                    val wgt = exp(-(dx * dx + dy * dy) / (2 * LUMA_SPATIAL_SIGMA * LUMA_SPATIAL_SIGMA)) * exp(-(q - yp) * (q - yp) / (2 * rs * rs))
                    sw += wgt; sy += wgt * q
                }
                yOut = sy / sw
            }
            var crOut = cr[y * w + x]; var cbOut = cb[y * w + x]
            if (p.chroma > 0) {
                val rs = CHROMA_RANGE_K * p.chroma * sigma
                var sw = 0.0; var sr = 0.0; var sb = 0.0
                for (j in -3..3) for (i in -3..3) {
                    val dx = 2 * i; val dy = 2 * j
                    val q = at(yy, x + dx, y + dy)
                    val wgt = exp(-(dx * dx + dy * dy) / (2 * CHROMA_SPATIAL_SIGMA * CHROMA_SPATIAL_SIGMA)) * exp(-(q - yp) * (q - yp) / (2 * rs * rs))
                    sw += wgt; sr += wgt * at(cr, x + dx, y + dy); sb += wgt * at(cb, x + dx, y + dy)
                }
                crOut = sr / sw; cbOut = sb / sw
            }
            val g = yOut - (crOut + cbOut) / 4
            val o = (y * w + x) * 3
            out[o] = crOut + g; out[o + 1] = g; out[o + 2] = cbOut + g
        }
        return out
    }

    /** Exposure gain, base curve and sRGB encoding, in place. Output is display-referred [0,1]. */
    fun render(rgb: DoubleArray, gain: Double) {
        val px = DoubleArray(3)
        for (i in 0 until rgb.size / 3) {
            px[0] = rgb[i * 3] * gain; px[1] = rgb[i * 3 + 1] * gain; px[2] = rgb[i * 3 + 2] * gain
            BaseCurve.apply(px)
            for (c in 0..2) rgb[i * 3 + c] = TransferFunctions.linearToSrgb(px[c].coerceIn(0.0, 1.0))
        }
    }

    /** Full reference development. Returns display-referred interleaved RGB in [0,1]. */
    fun develop(mosaic: ShortArray, m: RawMetadata, gain: Double, dn: DenoiseParams = DenoiseParams()): DoubleArray {
        val rgb = demosaic(normalize(mosaic, m), m.width, m.height, m.cfa)
        toLinearSrgb(rgb, m)
        val den = denoise(rgb, m.width, m.height, m.noise?.meanS ?: DEFAULT_S, m.noise?.meanO ?: DEFAULT_O, dn)
        render(den, gain)
        return den
    }

    /**
     * Linear luminance samples of the developed image without demosaicing: one per 2x2 CFA tile,
     * every [stride] pixels. Used for exposure matching on full frames (cheap).
     */
    fun luminanceSamples(mosaic: ShortArray, m: RawMetadata, stride: Int): DoubleArray {
        val w = m.width; val h = m.height
        val s = (stride / 2 * 2).coerceAtLeast(2)
        val out = ArrayList<Double>()
        val minWb = m.minWbGain.toDouble()
        var y = 0
        while (y + 1 < h) {
            var x = 0
            while (x + 1 < w) {
                var r = 0.0; var g = 0.0; var b = 0.0
                for (dy in 0..1) for (dx in 0..1) {
                    val px = x + dx; val py = y + dy
                    val idx = (py and 1) * 2 + (px and 1)
                    val gi = m.cfa.gainIndex(px, py)
                    val raw = (mosaic[py * w + px].toInt() and 0xFFFF).toDouble()
                    val lsc = m.shading?.gain(gi, px.toDouble(), py.toDouble(), w, h) ?: 1.0
                    val v = min((raw - m.black[idx]) / (m.white - m.black[idx]) * lsc * m.wbGains[gi], minWb * lsc)
                    when (m.cfa.channel(px, py)) { 0 -> r = v; 2 -> b = v; else -> g += v / 2 }
                }
                val c = m.ccm
                val lr = c[0, 0] * r + c[0, 1] * g + c[0, 2] * b
                val lg = c[1, 0] * r + c[1, 1] * g + c[1, 2] * b
                val lb = c[2, 0] * r + c[2, 1] * g + c[2, 2] * b
                out += 0.2126 * lr + 0.7152 * lg + 0.0722 * lb
                x += s
            }
            y += s
        }
        return out.toDoubleArray()
    }
}

/**
 * Filmic base curve that turns scene-linear light into a display-referred image, playing the
 * role the camera ISP's tone mapping plays for YUV. Rational approximation published by
 * K. Narkowicz (2015) for ACES-like filmic rendering; applied mostly hue-preserving (on the max
 * channel) with a 35% per-channel component so very bright colours desaturate naturally.
 */
object BaseCurve {
    const val PER_CHANNEL = 0.35

    fun f(x: Double): Double {
        if (x <= 0) return 0.0
        return (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)
    }

    /** Inverse of [f] on [0, f(inf)) by bisection. */
    fun inverse(y: Double): Double {
        if (y <= 0) return 0.0
        var lo = 0.0; var hi = 64.0
        if (f(hi) <= y) return hi
        repeat(60) { val mid = (lo + hi) / 2; if (f(mid) < y) lo = mid else hi = mid }
        return (lo + hi) / 2
    }

    fun apply(px: DoubleArray) {
        val m = max(px[0], max(px[1], px[2]))
        if (m <= 1e-9) { px[0] = 0.0; px[1] = 0.0; px[2] = 0.0; return }
        val ratio = f(m) / m
        for (c in 0..2) px[c] = (1 - PER_CHANNEL) * px[c] * ratio + PER_CHANNEL * f(px[c])
    }
}

/**
 * Chooses the exposure gain for RAW development so the photo's median brightness matches the
 * camera's own processed image of the same frame (what the viewfinder showed), using the base
 * curve's luminance response. Bounded to +-3 EV; returns 1 for degenerate frames.
 */
object ExposureMatch {
    const val MAX_EV = 3.0

    fun gain(ispLuma: DoubleArray, rawLuminance: DoubleArray): Double {
        if (ispLuma.isEmpty() || rawLuminance.isEmpty()) return 1.0
        val targetDisplay = median(ispLuma).coerceIn(0.02, 0.98)
        val medianLinear = median(rawLuminance)
        if (medianLinear <= 1e-5) return 1.0
        val neededLinear = BaseCurve.inverse(TransferFunctions.srgbToLinear(targetDisplay))
        val g = neededLinear / medianLinear
        val lo = Math.pow(2.0, -MAX_EV); val hi = Math.pow(2.0, MAX_EV)
        return g.coerceIn(lo, hi)
    }

    fun median(a: DoubleArray): Double {
        val s = a.sortedArray()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
