package com.filmcraft.engine.raw

import com.filmcraft.engine.math.Mat3

/**
 * Colour filter layout. [channels] gives the colour (0 = R, 1 = G, 2 = B) at each position of the
 * 2x2 tile, indexed `(y and 1) * 2 + (x and 1)`.
 */
enum class CfaPattern(val channels: IntArray) {
    RGGB(intArrayOf(0, 1, 1, 2)),
    GRBG(intArrayOf(1, 0, 2, 1)),
    GBRG(intArrayOf(1, 2, 0, 1)),
    BGGR(intArrayOf(2, 1, 1, 0));

    fun channel(x: Int, y: Int) = channels[(y and 1) * 2 + (x and 1)]

    /**
     * Index into Camera2's 4-channel vectors (white-balance gains, lens shading):
     * [R, G_even, G_odd, B], where G_even is the green on even rows.
     */
    fun gainIndex(x: Int, y: Int): Int = when (channel(x, y)) {
        0 -> 0
        2 -> 3
        else -> if ((y and 1) == 0) 1 else 2
    }
}

/**
 * Camera2 lens-shading gain map ([R, G_even, G_odd, B] per sample), sampled uniformly over the
 * image: sample (col, row) sits at pixel (col / (cols-1) * (W-1), row / (rows-1) * (H-1)).
 */
class LensShadingMap(val cols: Int, val rows: Int, val gains: FloatArray) {
    init { require(cols >= 2 && rows >= 2 && gains.size == cols * rows * 4) }

    /** Bilinear gain for [channel] (0..3) at pixel ([x], [y]) of a [w] x [h] image. */
    fun gain(channel: Int, x: Double, y: Double, w: Int, h: Int): Double {
        val u = (x / (w - 1).coerceAtLeast(1)) * (cols - 1)
        val v = (y / (h - 1).coerceAtLeast(1)) * (rows - 1)
        val c0 = u.toInt().coerceIn(0, cols - 2); val r0 = v.toInt().coerceIn(0, rows - 2)
        val fu = (u - c0).coerceIn(0.0, 1.0); val fv = (v - r0).coerceIn(0.0, 1.0)
        fun g(c: Int, r: Int) = gains[(r * cols + c) * 4 + channel].toDouble()
        return (g(c0, r0) * (1 - fu) + g(c0 + 1, r0) * fu) * (1 - fv) + (g(c0, r0 + 1) * (1 - fu) + g(c0 + 1, r0 + 1) * fu) * fv
    }

    companion object {
        fun flat() = LensShadingMap(2, 2, FloatArray(16) { 1f })
    }
}

/**
 * Sensor noise model from Camera2 SENSOR_NOISE_PROFILE: variance = s * x + o for a normalised
 * (black-subtracted, 0..1) value x, per CFA position index.
 */
class NoiseModel(val s: DoubleArray, val o: DoubleArray) {
    init { require(s.size == 4 && o.size == 4) }
    /** Green noise standard deviation at linear level [x]. */
    /** Average noise standard deviation at linear level [x] (used for luminance). */
    fun sigma(x: Double): Double {
        val sv = s.average(); val ov = o.average()
        return kotlin.math.sqrt((sv * x.coerceAtLeast(0.0) + ov).coerceAtLeast(1e-12))
    }
    val meanS: Double get() = s.average()
    val meanO: Double get() = o.average()
}

/**
 * Everything needed to develop one RAW_SENSOR frame, taken from that frame's capture result
 * (so it reflects what the camera measured for this shot).
 *
 * @param black per CFA position (index as in [CfaPattern.channels]).
 * @param wbGains [R, G_even, G_odd, B] (COLOR_CORRECTION_GAINS).
 * @param ccm camera RGB (after [wbGains]) -> linear sRGB (COLOR_CORRECTION_TRANSFORM).
 */
class RawMetadata(
    val width: Int,
    val height: Int,
    val cfa: CfaPattern,
    val black: FloatArray,
    val white: Float,
    val wbGains: FloatArray,
    val ccm: Mat3,
    val noise: NoiseModel? = null,
    val shading: LensShadingMap? = null,
) {
    init {
        require(black.size == 4 && wbGains.size == 4)
        require(white > black.max()) { "white level $white not above black ${black.max()}" }
    }
    val minWbGain: Float get() = wbGains.min()
}
