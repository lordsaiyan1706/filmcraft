package com.filmcraft.engine.raw

import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Builds RAW mosaics from known scene-linear images by running the development model backwards
 * (inverse colour matrix, inverse white balance and lens shading, black/white levels, CFA
 * sampling, 10/16-bit quantisation). Used by tests and the on-device GPU validation.
 */
object SyntheticRaw {
    /**
     * Smooth, colourful scene-linear sRGB test image (interleaved RGB). Like real scenes, detail
     * is shared by the channels (a luminance pattern) while colour changes slowly.
     */
    fun smoothScene(w: Int, h: Int, detail: Double = 0.3): DoubleArray = DoubleArray(w * h * 3) { i ->
        val p = i / 3; val c = i % 3; val x = p % w; val y = p / w
        val d = 0.5 + 0.5 * sin(x * detail) * sin(y * detail * 0.77)
        val colour = 0.5 + 0.5 * sin(x * 0.05 + y * 0.03 + c * 2.1)
        (0.04 + 0.5 * d * (0.3 + 0.7 * colour)).coerceIn(0.0, 0.9)
    }

    fun mosaic(sceneLinearSrgb: DoubleArray, m: RawMetadata): ShortArray {
        val w = m.width; val h = m.height
        val inv = m.ccm.inverse()
        val out = ShortArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val o = (y * w + x) * 3
            val cam = inv.apply(sceneLinearSrgb[o], sceneLinearSrgb[o + 1], sceneLinearSrgb[o + 2])
            val c = m.cfa.channel(x, y)
            val gi = m.cfa.gainIndex(x, y)
            val idx = (y and 1) * 2 + (x and 1)
            val lsc = m.shading?.gain(gi, x.toDouble(), y.toDouble(), w, h) ?: 1.0
            val norm = cam[c] / (m.wbGains[gi] * lsc)
            val raw = m.black[idx] + norm * (m.white - m.black[idx])
            out[y * w + x] = raw.roundToInt().coerceIn(0, 65535).toShort()
        }
        return out
    }
}
