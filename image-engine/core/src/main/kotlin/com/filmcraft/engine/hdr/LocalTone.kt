package com.filmcraft.engine.hdr

import com.filmcraft.engine.color.TransferFunctions
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * Local tone mapping that compresses large-scale brightness differences (dark interiors vs bright
 * windows/sky) while keeping local contrast:
 *
 *  1. a low-resolution grid of log2 luminance (one cell per [CELL] pixels),
 *  2. edge-preserving smoothing of that grid (bilateral in log2 units),
 *  3. per cell gain log2 g = strength * (key - base), clamped to [MIN_GAIN_EV, MAX_GAIN_EV],
 *     where key is the median base level (the scene stays as bright overall),
 *  4. joint-bilateral upsampling to full resolution: each pixel blends the 3x3 nearest cells
 *     weighted by distance and by how close the pixel's own log luminance is to each cell's base,
 *     so gains do not bleed across strong edges (no halos).
 *
 * Works on display-referred input (linearised with the sRGB curve) and returns display-referred.
 */
object LocalTone {
    const val CELL = 16
    const val MIN_GAIN_EV = -1.0
    const val MAX_GAIN_EV = 1.5
    const val GRID_SPATIAL_SIGMA = 2.0
    const val GRID_RANGE_SIGMA = 0.6
    const val UPSAMPLE_RANGE_SIGMA = 0.5
    private const val EPS = 1.0 / 4096

    /** Grid of base log2 luminance and gains, [w] x [h] cells. */
    class GainGrid(val w: Int, val h: Int, val base: FloatArray, val gainEv: FloatArray)

    fun lumaLinear(r: Double, g: Double, b: Double): Double =
        0.2126 * TransferFunctions.srgbToLinear(r) + 0.7152 * TransferFunctions.srgbToLinear(g) + 0.0722 * TransferFunctions.srgbToLinear(b)

    fun log2(x: Double) = ln(max(x, EPS)) / ln(2.0)

    /** Builds the grid with the same strength for lifting shadows and holding highlights. */
    fun grid(cellLog: FloatArray, cw: Int, ch: Int, strength: Double): GainGrid = grid(cellLog, cw, ch, strength, strength)

    /**
     * Builds the grid from cell means of log2 luminance ([cellLog], cw x ch). [lift] scales the
     * brightening of regions darker than the scene key, [hold] the darkening of brighter ones, so
     * highlight recovery and shadow lifting can be controlled separately (the recipe decides how
     * dark shadows should stay).
     */
    fun grid(cellLog: FloatArray, cw: Int, ch: Int, lift: Double, hold: Double): GainGrid {
        val r = 2 * GRID_SPATIAL_SIGMA.toInt()
        val base = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            val c = cellLog[y * cw + x].toDouble()
            var sw = 0.0; var s = 0.0
            for (j in -r..r) for (i in -r..r) {
                val xx = (x + i).coerceIn(0, cw - 1); val yy = (y + j).coerceIn(0, ch - 1)
                val q = cellLog[yy * cw + xx].toDouble()
                val wgt = exp(-(i * i + j * j) / (2 * GRID_SPATIAL_SIGMA * GRID_SPATIAL_SIGMA)) * exp(-(q - c) * (q - c) / (2 * GRID_RANGE_SIGMA * GRID_RANGE_SIGMA))
                sw += wgt; s += wgt * q
            }
            base[y * cw + x] = (s / sw).toFloat()
        }
        val key = base.sortedArray()[base.size / 2].toDouble()
        val gain = FloatArray(cw * ch) { i ->
            val d = key - base[i]
            ((if (d > 0) lift else hold) * d).coerceIn(MIN_GAIN_EV, MAX_GAIN_EV).toFloat()
        }
        return GainGrid(cw, ch, base, gain)
    }

    /** Joint-bilateral gain (EV) at full-res pixel (x, y) with own log luminance [l]. */
    fun gainAt(g: GainGrid, x: Double, y: Double, l: Double): Double {
        val u = (x + 0.5) / CELL - 0.5; val v = (y + 0.5) / CELL - 0.5
        val cx = floor(u + 0.5).toInt(); val cy = floor(v + 0.5).toInt()
        var sw = 0.0; var s = 0.0
        for (j in -1..1) for (i in -1..1) {
            val xx = (cx + i).coerceIn(0, g.w - 1); val yy = (cy + j).coerceIn(0, g.h - 1)
            val du = u - xx; val dv = v - yy
            val spatial = max(0.0, 1.5 - kotlin.math.abs(du)) * max(0.0, 1.5 - kotlin.math.abs(dv))
            val b = g.base[yy * g.w + xx].toDouble()
            val wgt = spatial * exp(-(l - b) * (l - b) / (2 * UPSAMPLE_RANGE_SIGMA * UPSAMPLE_RANGE_SIGMA)) + 1e-6 * spatial
            sw += wgt; s += wgt * g.gainEv[yy * g.w + xx]
        }
        return if (sw > 0) s / sw else 0.0
    }

    /** Cell means of log2 luminance for an interleaved display-referred image. */
    fun cells(img: DoubleArray, w: Int, h: Int): Triple<FloatArray, Int, Int> {
        val cw = (w + CELL - 1) / CELL; val ch = (h + CELL - 1) / CELL
        val sum = DoubleArray(cw * ch); val n = IntArray(cw * ch)
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 3
            val c = (y / CELL) * cw + x / CELL
            sum[c] += log2(lumaLinear(img[o], img[o + 1], img[o + 2])); n[c]++
        }
        return Triple(FloatArray(cw * ch) { (sum[it] / n[it]).toFloat() }, cw, ch)
    }

    /** Applies the gains in linear light, in place. */
    fun apply(img: DoubleArray, w: Int, h: Int, g: GainGrid) {
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 3
            val l = log2(lumaLinear(img[o], img[o + 1], img[o + 2]))
            val gain = 2.0.pow(gainAt(g, x.toDouble(), y.toDouble(), l))
            for (c in 0..2) img[o + c] = TransferFunctions.linearToSrgb((TransferFunctions.srgbToLinear(img[o + c]) * gain).coerceIn(0.0, 1.0))
        }
    }
}
