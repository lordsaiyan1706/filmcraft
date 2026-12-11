package com.filmcraft.engine.validation

import com.filmcraft.engine.color.OkLab
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.pipeline.ColorPipeline
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.reference.ReferencePatches
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Synthetic YUV 4:2:0 test chart for checking the GPU still path against the double-precision
 * engine on the device itself.
 *
 * The chart is a grid of flat 16x16 patches (colour checker, an RGB lattice covering the LUT cube,
 * a fine grey ramp and a saturated hue sweep). Patches are aligned to the 2x2 chroma blocks, and
 * only each patch's interior is compared, so the GPU's bilinear chroma sampling never mixes two
 * patches and the CPU reference does not need to model it.
 */
class ParityChart private constructor(
    val width: Int,
    val height: Int,
    val y: ByteArray,
    val u: ByteArray,
    val v: ByteArray,
    val patches: List<Patch>,
) {
    /** [x0],[y0]: top-left pixel. [decoded]: the RGB the YUV decodes to (what the GPU sees). */
    class Patch(val name: String, val x0: Int, val y0: Int, val decoded: DoubleArray)

    /** Double-precision engine output for every patch: the reference the GPU must match. */
    fun reference(params: ColorParams): List<DoubleArray> {
        val pipe = ColorPipeline(params)
        return patches.map { pipe.run(it.decoded) }
    }

    companion object {
        const val PATCH = 16
        /** Pixels skipped at each patch edge when comparing (chroma filter footprint + margin). */
        const val INSET = 4
        const val COLUMNS = 16

        fun build(): ParityChart {
            val colours = colours()
            val rows = (colours.size + COLUMNS - 1) / COLUMNS
            val w = COLUMNS * PATCH
            val h = rows * PATCH
            val yP = ByteArray(w * h)
            val cw = w / 2; val ch = h / 2
            val uP = ByteArray(cw * ch) { 128.toByte() }
            val vP = ByteArray(cw * ch) { 128.toByte() }
            val patches = ArrayList<Patch>(colours.size)
            colours.forEachIndexed { i, (name, rgb) ->
                val px = (i % COLUMNS) * PATCH
                val py = (i / COLUMNS) * PATCH
                val (yy, uu, vv) = rgbToYuv8(rgb[0], rgb[1], rgb[2])
                for (yy0 in py until py + PATCH) for (xx in px until px + PATCH) yP[yy0 * w + xx] = yy.toByte()
                for (cy in py / 2 until (py + PATCH) / 2) for (cx in px / 2 until (px + PATCH) / 2) {
                    uP[cy * cw + cx] = uu.toByte(); vP[cy * cw + cx] = vv.toByte()
                }
                patches += Patch(name, px, py, yuv8ToRgb(yy, uu, vv))
            }
            // Unused grid cells stay mid-grey (Y=0 would be fine too; they are not compared).
            return ParityChart(w, h, yP, uP, vP, patches)
        }

        /** Full-range BT.601 (JFIF), exactly as the still shader decodes, clamped to [0,1]. */
        fun yuv8ToRgb(y: Int, u: Int, v: Int): DoubleArray {
            val yf = y / 255.0
            val uf = u / 255.0 - 0.5
            val vf = v / 255.0 - 0.5
            return doubleArrayOf(
                (yf + 1.402 * vf).coerceIn(0.0, 1.0),
                (yf - 0.344136 * uf - 0.714136 * vf).coerceIn(0.0, 1.0),
                (yf + 1.772 * uf).coerceIn(0.0, 1.0),
            )
        }

        fun rgbToYuv8(r: Double, g: Double, b: Double): Triple<Int, Int, Int> {
            val y = 0.299 * r + 0.587 * g + 0.114 * b
            val u = -0.168736 * r - 0.331264 * g + 0.5 * b + 0.5
            val v = 0.5 * r - 0.418688 * g - 0.081312 * b + 0.5
            fun q(x: Double) = (x * 255.0).roundToInt().coerceIn(0, 255)
            return Triple(q(y), q(u), q(v))
        }

        private fun colours(): List<Pair<String, DoubleArray>> {
            val out = ArrayList<Pair<String, DoubleArray>>()
            ReferencePatches.CHECKER.forEach { out += it.name to it.encoded() }
            val steps = doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)
            for (b in steps) for (g in steps) for (r in steps) out += "rgb_${r}_${g}_$b" to doubleArrayOf(r, g, b)
            for (i in 0..31) { val x = i / 31.0; out += "grey_$i" to doubleArrayOf(x, x, x) }
            // Saturated hue sweep at two lightness levels (sRGB-gamut clipped OkLCh).
            for (l in doubleArrayOf(0.55, 0.8)) for (hDeg in 0 until 360 step 15) {
                val h = Math.toRadians(hDeg.toDouble())
                val lab = doubleArrayOf(l, 0.16 * cos(h), 0.16 * sin(h))
                OkLab.toXyz(lab)
                RgbColorSpace.SRGB.fromXyz.applyInPlace(lab)
                val enc = DoubleArray(3) { TransferFunctions.linearToSrgb(lab[it].coerceIn(0.0, 1.0)) }
                out += "hue_${l}_$hDeg" to enc
            }
            return out
        }

        /**
         * Source pixel that the upright output pixel ([ox],[oy]) must show, for a clockwise
         * [rotation] of a [w]x[h] sensor image, optionally mirrored horizontally afterwards.
         * Written independently of the shader's uv matrix so that the device check catches
         * convention errors (GL row order, readback flips) rather than repeating them.
         */
        fun expectedSourcePixel(ox: Int, oy: Int, w: Int, h: Int, rotation: Int, mirror: Boolean): Pair<Int, Int> {
            val rotated = rotation == 90 || rotation == 270
            val outW = if (rotated) h else w
            val x = if (mirror) outW - 1 - ox else ox
            return when (rotation) {
                90 -> oy to (h - 1 - x)
                180 -> (w - 1 - x) to (h - 1 - oy)
                270 -> (w - 1 - oy) to x
                else -> x to oy
            }
        }
    }
}

/** Pass/fail limits for GPU-vs-engine parity, in 8-bit code values (max over R,G,B per pixel). */
object ParityLimits {
    const val MEAN = 1.0
    const val P99 = 3.0
    const val MAX = 6.0
}

data class ParityStats(val mean: Double, val p99: Double, val max: Double, val samples: Int, val worst: String) {
    val passed get() = mean <= ParityLimits.MEAN && p99 <= ParityLimits.P99 && max <= ParityLimits.MAX

    companion object {
        /**
         * [expected]: per patch, engine output in [0,1]. [measured]: reads an output pixel as
         * 0..255 ints into the given array. Only patch interiors are compared.
         */
        fun compare(chart: ParityChart, expected: List<DoubleArray>, measured: (x: Int, y: Int, out: IntArray) -> Unit): ParityStats {
            val errors = ArrayList<Double>()
            var worst = ""; var worstErr = -1.0
            val px = IntArray(3)
            chart.patches.forEachIndexed { i, p ->
                val e = expected[i]
                for (yy in p.y0 + ParityChart.INSET until p.y0 + ParityChart.PATCH - ParityChart.INSET)
                    for (xx in p.x0 + ParityChart.INSET until p.x0 + ParityChart.PATCH - ParityChart.INSET) {
                        measured(xx, yy, px)
                        var err = 0.0
                        for (c in 0..2) err = max(err, abs(px[c] - e[c] * 255.0))
                        errors += err
                        if (err > worstErr) { worstErr = err; worst = p.name }
                    }
            }
            errors.sort()
            val p99 = errors[floor((errors.size - 1) * 0.99).toInt()]
            return ParityStats(errors.average(), p99, errors.last(), errors.size, worst)
        }
    }
}
