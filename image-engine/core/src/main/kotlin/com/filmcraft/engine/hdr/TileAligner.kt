package com.filmcraft.engine.hdr

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Per-tile displacement of an alternate frame relative to the reference, in full-resolution
 * pixels, on a grid of [tile]-pixel tiles (value at tile centres; interpolate between them).
 * [noiseSigma] is the estimated per-pixel noise of the luma (0..1 units).
 */
class AlignmentField(
    val tilesX: Int,
    val tilesY: Int,
    val tile: Int,
    val dx: FloatArray,
    val dy: FloatArray,
    val noiseSigma: Double,
)

/**
 * Coarse-to-fine tile alignment on luma (HDR+-style, simplified): a 3-level pyramid
 * (1/2, 1/8, 1/32 of full resolution), L1 tile matching with a +-4 search at the coarsest level and
 * +-2 refinements, then a parabolic sub-pixel fit. Robust to translations up to ~150 px and small
 * rotations (handled tile by tile). Pure Kotlin; multithreaded over tile rows.
 */
class TileAligner(private val threads: Int = 4) {
    class Pyramid internal constructor(val levels: List<Level>, val fullW: Int, val fullH: Int)
    class Level internal constructor(val w: Int, val h: Int, val px: FloatArray, val scale: Int)

    fun pyramid(luma: ByteArray, w: Int, h: Int): Pyramid {
        // Level 0: 2x2 box of full res (also halves noise).
        val w0 = w / 2; val h0 = h / 2
        val l0 = FloatArray(w0 * h0)
        for (y in 0 until h0) for (x in 0 until w0) {
            val i = 2 * y * w + 2 * x
            l0[y * w0 + x] = ((luma[i].toInt() and 0xFF) + (luma[i + 1].toInt() and 0xFF) + (luma[i + w].toInt() and 0xFF) + (luma[i + w + 1].toInt() and 0xFF)) / (4f * 255f)
        }
        val levels = arrayListOf(Level(w0, h0, l0, 2))
        repeat(2) {
            val p = levels.last()
            val nw = p.w / 4; val nh = p.h / 4
            val a = FloatArray(nw * nh)
            for (y in 0 until nh) for (x in 0 until nw) {
                var s = 0f
                for (j in 0 until 4) for (i in 0 until 4) s += p.px[(4 * y + j) * p.w + 4 * x + i]
                a[y * nw + x] = s / 16f
            }
            levels += Level(nw, nh, a, p.scale * 4)
        }
        return Pyramid(levels, w, h)
    }

    /**
     * Pyramid from an already half-resolution grey image (e.g. RAW 2x2 tiles, see RawQuad.gray).
     * Fields from it are in full-resolution pixels of the mosaic, like [pyramid].
     */
    fun pyramidFromLevel0(l0: FloatArray, w0: Int, h0: Int): Pyramid {
        val levels = arrayListOf(Level(w0, h0, l0, 2))
        repeat(2) {
            val p = levels.last()
            val nw = p.w / 4; val nh = p.h / 4
            val a = FloatArray(nw * nh)
            for (y in 0 until nh) for (x in 0 until nw) {
                var s = 0f
                for (j in 0 until 4) for (i in 0 until 4) s += p.px[(4 * y + j) * p.w + 4 * x + i]
                a[y * nw + x] = s / 16f
            }
            levels += Level(nw, nh, a, p.scale * 4)
        }
        return Pyramid(levels, w0 * 2, h0 * 2)
    }

    fun align(ref: Pyramid, alt: Pyramid): AlignmentField {
        val l0 = ref.levels[0]
        val tileL0 = TILE
        val tilesX = (l0.w + tileL0 - 1) / tileL0
        val tilesY = (l0.h + tileL0 - 1) / tileL0
        // Offsets in level-0 pixels per level-0 tile.
        var ox = IntArray(tilesX * tilesY); var oy = IntArray(tilesX * tilesY)
        for (lv in 2 downTo 0) {
            val r = ref.levels[lv]; val a = alt.levels[lv]
            val factor = 1 shl (2 * lv) // level-0 pixels per level pixel
            val radius = when (lv) { 2 -> 4; 1 -> 3; else -> 2 }
            val nx = IntArray(tilesX * tilesY); val ny = IntArray(tilesX * tilesY)
            parallelRows(tilesY) { ty ->
                for (tx in 0 until tilesX) {
                    val i = ty * tilesX + tx
                    // Matching window in this level's pixels: the tile's footprint, at least 8 px,
                    // centred on the tile (coarse levels see more context).
                    val tsz = maxOf(MIN_WINDOW, tileL0 / factor)
                    val cx = (tx * tileL0 + tileL0 / 2) / factor; val cy = (ty * tileL0 + tileL0 / 2) / factor
                    val x0 = cx - tsz / 2; val y0 = cy - tsz / 2
                    val bx = Math.floorDiv(ox[i], factor); val by = Math.floorDiv(oy[i], factor)
                    var best = Float.MAX_VALUE; var bdx = 0; var bdy = 0
                    for (dy in -radius..radius) for (dx in -radius..radius) {
                        val d = sad(r, a, x0, y0, tsz, bx + dx, by + dy, best)
                        if (d < best) { best = d; bdx = bx + dx; bdy = by + dy }
                    }
                    nx[i] = bdx * factor; ny[i] = bdy * factor
                }
            }
            ox = nx; oy = ny
        }
        // Sub-pixel refinement and residuals at level 0.
        val fdx = FloatArray(tilesX * tilesY); val fdy = FloatArray(tilesX * tilesY)
        val residual = FloatArray(tilesX * tilesY)
        parallelRows(tilesY) { ty ->
            for (tx in 0 until tilesX) {
                val i = ty * tilesX + tx
                val x0 = tx * tileL0; val y0 = ty * tileL0
                // Sum of squared differences is close to a parabola near the minimum (L1 is V-shaped
                // and biases the fit towards whole pixels).
                fun q(dx: Int, dy: Int) = ssd(l0, alt.levels[0], x0, y0, tileL0, ox[i] + dx, oy[i] + dy)
                val c = q(0, 0)
                val sx = subpixel(q(-1, 0), c, q(1, 0)); val sy = subpixel(q(0, -1), c, q(0, 1))
                fdx[i] = (ox[i] + sx) * 2f; fdy[i] = (oy[i] + sy) * 2f // level-0 -> full resolution
                residual[i] = sad(l0, alt.levels[0], x0, y0, tileL0, ox[i], oy[i], Float.MAX_VALUE) / (tileL0 * tileL0)
            }
        }
        // Noise: mean |difference| of well-aligned tiles. For Gaussian noise, E|a-b| = 2 sigma / sqrt(pi)
        // per level-0 pixel; level 0 averages 4 full-res pixels (sigma/2).
        val sorted = residual.sortedArray()
        val typical = sorted[sorted.size / 4] // lower quartile: textured/moving tiles inflate residuals
        val sigmaL0 = typical * sqrt(Math.PI) / 2.0
        val sigma = (sigmaL0 * 2).coerceAtLeast(0.5 / 255)
        return AlignmentField(tilesX, tilesY, tileL0 * 2, fdx, fdy, sigma)
    }

    private fun sad(r: Level, a: Level, x0: Int, y0: Int, size: Int, dx: Int, dy: Int, bound: Float): Float {
        var s = 0f
        val xs = maxOf(x0, 0); val ys = maxOf(y0, 0)
        val xe = minOf(x0 + size, r.w); val ye = minOf(y0 + size, r.h)
        for (y in ys until ye) {
            val ay = (y + dy).coerceIn(0, a.h - 1)
            val rowR = y * r.w; val rowA = ay * a.w
            for (x in xs until xe) {
                val ax = (x + dx).coerceIn(0, a.w - 1)
                s += abs(r.px[rowR + x] - a.px[rowA + ax])
            }
            if (s >= bound) return s
        }
        return s
    }

    private fun ssd(r: Level, a: Level, x0: Int, y0: Int, size: Int, dx: Int, dy: Int): Float {
        var s = 0f
        val xs = maxOf(x0, 0); val ys = maxOf(y0, 0)
        val xe = minOf(x0 + size, r.w); val ye = minOf(y0 + size, r.h)
        for (y in ys until ye) {
            val ay = (y + dy).coerceIn(0, a.h - 1)
            for (x in xs until xe) {
                val d = r.px[y * r.w + x] - a.px[ay * a.w + (x + dx).coerceIn(0, a.w - 1)]
                s += d * d
            }
        }
        return s
    }

    private fun subpixel(l: Float, c: Float, r: Float): Float {
        val den = l - 2 * c + r
        if (den <= 1e-9f) return 0f
        return (0.5f * (l - r) / den).coerceIn(-0.5f, 0.5f)
    }

    private fun parallelRows(rows: Int, body: (Int) -> Unit) {
        if (threads <= 1 || rows < threads) { for (y in 0 until rows) body(y); return }
        val ws = (0 until threads).map { t -> Thread { var y = t; while (y < rows) { body(y); y += threads } }.also { it.start() } }
        ws.forEach { it.join() }
    }

    companion object {
        /** Tile size at level 0 (= 32 full-resolution pixels). */
        const val TILE = 16
        const val MIN_WINDOW = 8
    }
}
