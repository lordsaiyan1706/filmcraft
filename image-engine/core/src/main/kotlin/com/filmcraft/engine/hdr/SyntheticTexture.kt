package com.filmcraft.engine.hdr

import kotlin.math.floor

/** Non-repeating multi-scale value noise for alignment tests (like real scene texture). */
object SyntheticTexture {
    private fun hash(i: Int, j: Int, k: Int): Double {
        var h = i * 374761393 + j * 668265263 + k * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535.0
    }

    private fun vnoise(x: Double, y: Double, k: Int): Double {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, k) * (1 - sx) + hash(xi + 1, yi, k) * sx
        val b = hash(xi, yi + 1, k) * (1 - sx) + hash(xi + 1, yi + 1, k) * sx
        return a * (1 - sy) + b * sy
    }

    /** Scene brightness (about 0.2..0.95) at continuous position (x, y). */
    fun at(x: Double, y: Double): Double =
        0.2 + 0.35 * vnoise(x / 96, y / 96, 1) + 0.25 * vnoise(x / 24, y / 24, 2) + 0.15 * vnoise(x / 6, y / 6, 3)
}
