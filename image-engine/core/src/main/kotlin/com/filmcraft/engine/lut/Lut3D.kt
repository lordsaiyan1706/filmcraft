package com.filmcraft.engine.lut

import com.filmcraft.engine.pipeline.ColorPipeline
import com.filmcraft.engine.pipeline.ColorParams
import kotlin.math.floor
import kotlin.math.min

/**
 * A 3D lookup table: an *evaluation cache* of the parametric [ColorPipeline], regenerated whenever
 * the recipe changes. It is not an authored "look" LUT: every value comes from the engine, and the
 * same table drives both the live preview and the final photograph so the two cannot diverge.
 *
 * Layout: RGB float triplets, red varying fastest (matches GL_TEXTURE_3D with x=r, y=g, z=b).
 */
class Lut3D(val size: Int, val data: FloatArray) {
    init {
        require(size >= 2)
        require(data.size == size * size * size * 3)
    }

    private fun idx(r: Int, g: Int, b: Int) = ((b * size + g) * size + r) * 3

    fun lookupNearest(r: Int, g: Int, b: Int, out: FloatArray) {
        val i = idx(r, g, b)
        out[0] = data[i]; out[1] = data[i + 1]; out[2] = data[i + 2]
    }

    /** Trilinear interpolation (what GPU texture filtering does). */
    fun sampleTrilinear(r: Double, g: Double, b: Double, out: DoubleArray) {
        val n = size - 1
        val fr = (r.coerceIn(0.0, 1.0) * n); val fg = (g.coerceIn(0.0, 1.0) * n); val fb = (b.coerceIn(0.0, 1.0) * n)
        val r0 = min(floor(fr).toInt(), n - 1); val g0 = min(floor(fg).toInt(), n - 1); val b0 = min(floor(fb).toInt(), n - 1)
        val dr = fr - r0; val dg = fg - g0; val db = fb - b0
        for (c in 0..2) {
            val c000 = data[idx(r0, g0, b0) + c]; val c100 = data[idx(r0 + 1, g0, b0) + c]
            val c010 = data[idx(r0, g0 + 1, b0) + c]; val c110 = data[idx(r0 + 1, g0 + 1, b0) + c]
            val c001 = data[idx(r0, g0, b0 + 1) + c]; val c101 = data[idx(r0 + 1, g0, b0 + 1) + c]
            val c011 = data[idx(r0, g0 + 1, b0 + 1) + c]; val c111 = data[idx(r0 + 1, g0 + 1, b0 + 1) + c]
            val c00 = c000 + (c100 - c000) * dr; val c10 = c010 + (c110 - c010) * dr
            val c01 = c001 + (c101 - c001) * dr; val c11 = c011 + (c111 - c011) * dr
            val c0 = c00 + (c10 - c00) * dg; val c1 = c01 + (c11 - c01) * dg
            out[c] = c0 + (c1 - c0) * db
        }
    }

    /**
     * Tetrahedral interpolation: more accurate along the neutral axis than trilinear and used by the
     * final-photo shader. Mirrors `lutTetrahedral()` in the GLSL source exactly.
     */
    fun sampleTetrahedral(r: Double, g: Double, b: Double, out: DoubleArray) {
        val n = size - 1
        val fr = r.coerceIn(0.0, 1.0) * n; val fg = g.coerceIn(0.0, 1.0) * n; val fb = b.coerceIn(0.0, 1.0) * n
        val r0 = min(floor(fr).toInt(), n - 1); val g0 = min(floor(fg).toInt(), n - 1); val b0 = min(floor(fb).toInt(), n - 1)
        val x = fr - r0; val y = fg - g0; val z = fb - b0
        val i000 = idx(r0, g0, b0); val i111 = idx(r0 + 1, g0 + 1, b0 + 1)
        for (c in 0..2) {
            val c000 = data[i000 + c]; val c111 = data[i111 + c]
            out[c] = when {
                x >= y && y >= z -> {
                    val c100 = data[idx(r0 + 1, g0, b0) + c]; val c110 = data[idx(r0 + 1, g0 + 1, b0) + c]
                    c000 + (c100 - c000) * x + (c110 - c100) * y + (c111 - c110) * z
                }
                x >= z && z >= y -> {
                    val c100 = data[idx(r0 + 1, g0, b0) + c]; val c101 = data[idx(r0 + 1, g0, b0 + 1) + c]
                    c000 + (c100 - c000) * x + (c101 - c100) * z + (c111 - c101) * y
                }
                z >= x && x >= y -> {
                    val c001 = data[idx(r0, g0, b0 + 1) + c]; val c101 = data[idx(r0 + 1, g0, b0 + 1) + c]
                    c000 + (c001 - c000) * z + (c101 - c001) * x + (c111 - c101) * y
                }
                y >= x && x >= z -> {
                    val c010 = data[idx(r0, g0 + 1, b0) + c]; val c110 = data[idx(r0 + 1, g0 + 1, b0) + c]
                    c000 + (c010 - c000) * y + (c110 - c010) * x + (c111 - c110) * z
                }
                y >= z && z >= x -> {
                    val c010 = data[idx(r0, g0 + 1, b0) + c]; val c011 = data[idx(r0, g0 + 1, b0 + 1) + c]
                    c000 + (c010 - c000) * y + (c011 - c010) * z + (c111 - c011) * x
                }
                else -> { // z >= y && y >= x
                    val c001 = data[idx(r0, g0, b0 + 1) + c]; val c011 = data[idx(r0, g0 + 1, b0 + 1) + c]
                    c000 + (c001 - c000) * z + (c011 - c001) * y + (c111 - c011) * x
                }
            }
        }
    }

    /** Packs to RGBA half-float (IEEE 754 binary16) for upload as GL_RGBA16F. */
    fun toHalfFloatRgba(): ShortArray {
        val n = size * size * size
        val out = ShortArray(n * 4)
        for (i in 0 until n) {
            out[i * 4] = HalfFloat.fromFloat(data[i * 3])
            out[i * 4 + 1] = HalfFloat.fromFloat(data[i * 3 + 1])
            out[i * 4 + 2] = HalfFloat.fromFloat(data[i * 3 + 2])
            out[i * 4 + 3] = HalfFloat.ONE
        }
        return out
    }

    companion object {
        /** Grid size used for both preview and final rendering. */
        const val DEFAULT_SIZE = 65

        fun identity(size: Int): Lut3D {
            val d = FloatArray(size * size * size * 3)
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                d[i++] = r / (size - 1f); d[i++] = g / (size - 1f); d[i++] = b / (size - 1f)
            }
            return Lut3D(size, d)
        }
    }
}

object LutBaker {
    /**
     * Evaluates [params] on a [size]^3 grid of encoded input values. [threads] > 1 splits the work
     * by blue slices; each worker owns its own [ColorPipeline] instance (stages are not thread-safe).
     */
    fun bake(params: ColorParams, size: Int = Lut3D.DEFAULT_SIZE, threads: Int = 1): Lut3D {
        val data = FloatArray(size * size * size * 3)
        val inv = 1.0 / (size - 1)
        fun slice(bFrom: Int, bTo: Int) {
            val pipe = ColorPipeline(params)
            val px = DoubleArray(3)
            for (b in bFrom until bTo) for (g in 0 until size) for (r in 0 until size) {
                px[0] = r * inv; px[1] = g * inv; px[2] = b * inv
                pipe.process(px)
                val i = ((b * size + g) * size + r) * 3
                data[i] = px[0].toFloat(); data[i + 1] = px[1].toFloat(); data[i + 2] = px[2].toFloat()
            }
        }
        if (threads <= 1) {
            slice(0, size)
        } else {
            val per = (size + threads - 1) / threads
            val workers = (0 until threads).map { t ->
                Thread { slice(t * per, min(size, (t + 1) * per)) }.also { it.start() }
            }
            workers.forEach { it.join() }
        }
        return Lut3D(size, data)
    }
}
