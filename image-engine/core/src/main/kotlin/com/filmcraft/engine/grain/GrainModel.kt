package com.filmcraft.engine.grain

import com.filmcraft.engine.pipeline.GrainParams
import com.filmcraft.engine.math.clamp
import com.filmcraft.engine.math.smoothstep
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * CPU reference of the procedural grain used by the GLSL shaders (`grain()` in `ShaderLibrary`).
 * Keeping a bit-compatible reference lets us unit-test statistical properties (zero mean, no
 * periodicity, luminance response) on the host. The GPU and CPU versions share constants.
 *
 * Model: a per-capture seed feeds an integer hash (PCG-style) evaluated on a lattice whose spacing
 * is the grain size; values are smoothly interpolated (value noise) and two octaves are mixed by
 * [GrainParams.roughness]. The hash has no spatial period at image scales, so there is no tiling.
 */
object GrainModel {
    /** PCG hash (Jarzynski & Olano 2020), 32-bit, matches the GLSL `pcg()` function. */
    fun pcg(v: Int): Int {
        val state = v * 747796405 + -1403630843 // 2891336453u as signed int
        val word = ((state ushr ((state ushr 28) + 4)) xor state) * 277803737
        return (word ushr 22) xor word
    }

    /** Hash of a lattice point to a uniform value in [-1, 1]. */
    fun lattice(x: Int, y: Int, seed: Int, channel: Int): Double {
        val h = pcg(x + pcg(y + pcg(seed + channel * 0x9E3779B9.toInt())))
        return ((h ushr 8) and 0xFFFFFF) / 16777215.0 * 2.0 - 1.0
    }

    /** Smooth value noise at continuous lattice coordinates. */
    fun valueNoise(x: Double, y: Double, seed: Int, channel: Int): Double {
        val ix = floor(x).toInt(); val iy = floor(y).toInt()
        val fx = x - ix; val fy = y - iy
        val ux = fx * fx * (3 - 2 * fx); val uy = fy * fy * (3 - 2 * fy)
        val a = lattice(ix, iy, seed, channel); val b = lattice(ix + 1, iy, seed, channel)
        val c = lattice(ix, iy + 1, seed, channel); val d = lattice(ix + 1, iy + 1, seed, channel)
        return (a + (b - a) * ux) * (1 - uy) + (c + (d - c) * ux) * uy
    }

    /**
     * Grain value (zero-mean, ~unit variance before amplitude) at pixel ([px],[py]) of an image whose
     * grain cell is [cellPx] pixels.
     */
    fun noise(px: Double, py: Double, cellPx: Double, roughness: Double, seed: Int, channel: Int): Double {
        val cell = max(cellPx, 1.0)
        val n1 = valueNoise(px / cell, py / cell, seed, channel)
        val n2 = valueNoise(px / (cell * 0.5) + 17.3, py / (cell * 0.5) + 41.7, seed, channel + 7)
        val r = clamp(roughness, 0.0, 1.0)
        // Value noise has std ~0.38 for one octave; normalise the mix to ~1.
        val mixed = n1 * (1 - 0.5 * r) + n2 * (0.5 * r)
        val norm = sqrt((1 - 0.5 * r) * (1 - 0.5 * r) + (0.5 * r) * (0.5 * r))
        return mixed / (norm * 0.38)
    }

    /** Amplitude of grain as a function of encoded lightness [y] for the given character. */
    fun luminanceResponse(y: Double, p: GrainParams): Double {
        val c = p.character
        val shadow = 1.0 - smoothstep(0.05, 0.4, y)
        val high = smoothstep(0.6, 0.98, y)
        val mid = 1.0 - shadow - high
        val base = c.shadowWeight * shadow + c.midWeight * max(mid, 0.0) + c.highlightWeight * high
        // Always fade to zero at pure black and pure white, as real grain cannot exceed the range.
        return base * smoothstep(0.0, 0.04, y) * (1.0 - smoothstep(0.985, 1.0, y))
    }

    /** Standard deviation of grain in encoded units at full strength. */
    const val MAX_SIGMA = 0.045

    /**
     * Amplitude reduction when the display pixel is larger than a grain cell. Averaging N^2 cells
     * per pixel reduces the standard deviation by N, so the preview shows the texture the final
     * photograph will have at the same viewing scale.
     */
    fun downsampleAttenuation(cellPx: Double): Double = clamp(cellPx, 0.0, 1.0)

    /** Grain cell size in pixels for an image of height [imageHeight]. */
    fun cellPixels(p: GrainParams, imageHeight: Int): Double = p.size * imageHeight / 1000.0
}
