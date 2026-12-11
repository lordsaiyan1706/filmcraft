package com.filmcraft.app.camera

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Photo aspect ratios. The sensor delivers 4:3; other ratios are a centred crop of the finished
 * photo (the DNG stays full-frame, as camera DNGs usually do). Ratios are long side : short side, so
 * the crop follows the photo's orientation (3:2 landscape, 2:3 portrait).
 */
object AspectCrop {
    val RATIOS = listOf("4:3", "3:2", "16:9", "1:1")

    /** (long, short) of [ratio]; 4:3 for anything unknown. */
    fun parse(ratio: String): Pair<Int, Int> =
        ratio.split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it.all { v -> v > 0 } }
            ?.let { (a, b) -> maxOf(a, b) to minOf(a, b) } ?: (4 to 3)

    fun next(ratio: String): String = RATIOS[(RATIOS.indexOf(ratio).coerceAtLeast(0) + 1) % RATIOS.size]

    /** Centred crop of a [w] x [h] image to [ratio]: x, y, width, height (even sizes). */
    fun rect(w: Int, h: Int, ratio: String): IntArray {
        val (l, s) = parse(ratio)
        val landscape = w >= h
        val long = if (landscape) w else h; val short = if (landscape) h else w
        var nl = long; var ns = short
        if (long.toLong() * s > short.toLong() * l) nl = (short.toDouble() * l / s).roundToInt() else ns = (long.toDouble() * s / l).roundToInt()
        nl -= nl % 2; ns -= ns % 2
        val cw = if (landscape) nl else ns; val ch = if (landscape) ns else nl
        return intArrayOf((w - cw) / 2, (h - ch) / 2, cw, ch)
    }

    /** Fraction of the viewfinder's height and width that stays visible (viewfinder is portrait 3:4). */
    fun viewfinderFraction(ratio: String, previewAspect: Float): Pair<Float, Float> {
        val r = rect(1000, (1000 / previewAspect).roundToInt(), ratio)
        return r[3] / (1000 / previewAspect) to r[2] / 1000f
    }

    /** Crops [b] (recycling it) unless it already has the ratio. */
    fun apply(b: Bitmap, ratio: String): Bitmap {
        val r = rect(b.width, b.height, ratio)
        if (r[2] >= b.width - 1 && r[3] >= b.height - 1) return b
        val out = Bitmap.createBitmap(b, r[0], r[1], r[2], r[3])
        if (out !== b) b.recycle()
        return out
    }
}
