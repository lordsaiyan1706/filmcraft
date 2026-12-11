package com.filmcraft.engine.hdr

/**
 * Picks the merge reference the way HDR+ does: the sharpest of the most recent frames (hand shake
 * blurs some frames more than others), and drops frames much blurrier than it, since averaging a
 * blurred frame in softens the result.
 */
object FrameSelector {
    /** Only frames this close to the shutter press can be the reference (newest-first indices). */
    const val REFERENCE_WINDOW = 3
    /** Frames below this fraction of the reference's sharpness are not merged. */
    const val MIN_RELATIVE_SHARPNESS = 0.5

    /**
     * Mean squared Laplacian of luma on a sparse grid ([step] px) over the central 80% of the
     * frame — fast (a few ms at 12 MP) and dominated by fine detail, which motion blur removes.
     */
    fun sharpness(luma: ByteArray, w: Int, h: Int, step: Int = 4): Double {
        val x0 = maxOf(1, w / 10); val x1 = minOf(w - 2, w - w / 10)
        val y0 = maxOf(1, h / 10); val y1 = minOf(h - 2, h - h / 10)
        fun p(x: Int, y: Int) = (luma[y * w + x].toInt() and 0xFF).toDouble()
        var s = 0.0; var n = 0
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                val lap = 4 * p(x, y) - p(x - 1, y) - p(x + 1, y) - p(x, y - 1) - p(x, y + 1)
                s += lap * lap; n++
                x += step
            }
            y += step
        }
        return if (n == 0) 0.0 else s / n
    }

    /** As [sharpness] for a float grey image (e.g. RAW 2x2 tiles); values in 0..1 units. */
    fun sharpness(gray: FloatArray, w: Int, h: Int, step: Int = 2): Double {
        val x0 = maxOf(1, w / 10); val x1 = minOf(w - 2, w - w / 10)
        val y0 = maxOf(1, h / 10); val y1 = minOf(h - 2, h - h / 10)
        fun p(x: Int, y: Int) = gray[y * w + x].toDouble()
        var s = 0.0; var n = 0
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                val lap = 4 * p(x, y) - p(x - 1, y) - p(x + 1, y) - p(x, y - 1) - p(x, y + 1)
                s += lap * lap; n++
                x += step
            }
            y += step
        }
        return if (n == 0) 0.0 else s / n
    }

    /**
     * Given sharpness per frame (newest first), returns the indices to merge with the reference
     * first, in newest-first order otherwise. At least two frames are kept when available.
     */
    fun order(sharpness: List<Double>): List<Int> {
        if (sharpness.isEmpty()) return emptyList()
        val window = sharpness.indices.take(REFERENCE_WINDOW)
        val ref = window.maxBy { sharpness[it] }
        val refS = sharpness[ref]
        val others = sharpness.indices.filter { it != ref }
        val kept = others.filter { refS <= 0 || sharpness[it] >= MIN_RELATIVE_SHARPNESS * refS }
        val chosen = if (kept.isEmpty() && others.isNotEmpty()) listOf(others.maxBy { sharpness[it] }) else kept
        return listOf(ref) + chosen
    }
}
