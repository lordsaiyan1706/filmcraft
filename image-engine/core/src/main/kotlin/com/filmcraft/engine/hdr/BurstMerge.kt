package com.filmcraft.engine.hdr

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/**
 * Reference implementation of the GPU merge (double precision, small images). For every pixel
 * of the reference frame, each alternate frame is sampled at the pixel's aligned position
 * (bilinear in the displacement field and in the image) and averaged in with a robustness weight
 * that falls off where the local 3x3 luma differs from the reference by more than the measured
 * noise — moving objects or misaligned areas keep the reference's content (no ghosts).
 *
 * Images are interleaved display-referred RGB in [0,1].
 */
object BurstMerge {
    /** Robustness: differences below T = K_T * sigma_local count fully; weight falls as a Gaussian beyond. */
    const val K_T = 2.0

    fun luma(r: Double, g: Double, b: Double) = 0.299 * r + 0.587 * g + 0.114 * b

    /** Bilinear displacement at full-res pixel (x, y). */
    fun displacement(f: AlignmentField, x: Double, y: Double): Pair<Double, Double> {
        val u = ((x + 0.5) / f.tile - 0.5).coerceIn(0.0, (f.tilesX - 1).toDouble())
        val v = ((y + 0.5) / f.tile - 0.5).coerceIn(0.0, (f.tilesY - 1).toDouble())
        val x0 = floor(u).toInt().coerceAtMost(f.tilesX - 2).coerceAtLeast(0)
        val y0 = floor(v).toInt().coerceAtMost(f.tilesY - 2).coerceAtLeast(0)
        if (f.tilesX < 2 || f.tilesY < 2) return f.dx[0].toDouble() to f.dy[0].toDouble()
        val fu = u - x0; val fv = v - y0
        fun g(a: FloatArray, i: Int, j: Int) = a[j * f.tilesX + i].toDouble()
        fun bl(a: FloatArray) = (g(a, x0, y0) * (1 - fu) + g(a, x0 + 1, y0) * fu) * (1 - fv) + (g(a, x0, y0 + 1) * (1 - fu) + g(a, x0 + 1, y0 + 1) * fu) * fv
        return bl(f.dx) to bl(f.dy)
    }

    fun sample(img: DoubleArray, w: Int, h: Int, x: Double, y: Double, c: Int): Double {
        val xc = x.coerceIn(0.0, w - 1.0); val yc = y.coerceIn(0.0, h - 1.0)
        val x0 = floor(xc).toInt().coerceAtMost(w - 2).coerceAtLeast(0); val y0 = floor(yc).toInt().coerceAtMost(h - 2).coerceAtLeast(0)
        val fx = xc - x0; val fy = yc - y0
        fun p(i: Int, j: Int) = img[(j * w + i) * 3 + c]
        return (p(x0, y0) * (1 - fx) + p(x0 + 1, y0) * fx) * (1 - fy) + (p(x0, y0 + 1) * (1 - fx) + p(x0 + 1, y0 + 1) * fx) * fy
    }

    fun weight(diff: Double, sigma: Double): Double {
        val t = K_T * sigma / 3.0 * 1.4142135623730951 // noise of a 3x3 mean difference
        val e = max(diff - t, 0.0)
        return exp(-e * e / (2 * t * t))
    }

    fun merge(ref: DoubleArray, alts: List<Pair<DoubleArray, AlignmentField>>, w: Int, h: Int): DoubleArray {
        val out = DoubleArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
            val o = (y * w + x) * 3
            sr += ref[o]; sg += ref[o + 1]; sb += ref[o + 2]; sw += 1.0
            var refL = 0.0
            for (j in -1..1) for (i in -1..1) {
                val xx = (x + i).coerceIn(0, w - 1); val yy = (y + j).coerceIn(0, h - 1)
                val q = (yy * w + xx) * 3
                refL += luma(ref[q], ref[q + 1], ref[q + 2])
            }
            refL /= 9
            for ((img, f) in alts) {
                val (dx, dy) = displacement(f, x.toDouble(), y.toDouble())
                val ax = x + dx; val ay = y + dy
                var altL = 0.0
                for (j in -1..1) for (i in -1..1) {
                    altL += luma(sample(img, w, h, ax + i, ay + j, 0), sample(img, w, h, ax + i, ay + j, 1), sample(img, w, h, ax + i, ay + j, 2))
                }
                altL /= 9
                val wgt = weight(kotlin.math.abs(altL - refL), f.noiseSigma)
                sr += wgt * sample(img, w, h, ax, ay, 0); sg += wgt * sample(img, w, h, ax, ay, 1); sb += wgt * sample(img, w, h, ax, ay, 2)
                sw += wgt
            }
            out[o] = sr / sw; out[o + 1] = sg / sw; out[o + 2] = sb / sw
        }
        return out
    }

    /**
     * Merge of [channels]-channel images (e.g. RAW quads, 4 channels) with the luma used for
     * robustness being the channel mean. Same weights and sampling as [merge].
     */
    fun mergeChannels(ref: DoubleArray, alts: List<Pair<DoubleArray, AlignmentField>>, w: Int, h: Int, channels: Int): DoubleArray {
        fun lum(img: DoubleArray, i: Int): Double { var s = 0.0; for (c in 0 until channels) s += img[i * channels + c]; return s / channels }
        fun sampleC(img: DoubleArray, x: Double, y: Double, c: Int): Double {
            val xc = x.coerceIn(0.0, w - 1.0); val yc = y.coerceIn(0.0, h - 1.0)
            val x0 = floor(xc).toInt().coerceAtMost(w - 2).coerceAtLeast(0); val y0 = floor(yc).toInt().coerceAtMost(h - 2).coerceAtLeast(0)
            val fx = xc - x0; val fy = yc - y0
            fun p(i: Int, j: Int) = img[(j * w + i) * channels + c]
            return (p(x0, y0) * (1 - fx) + p(x0 + 1, y0) * fx) * (1 - fy) + (p(x0, y0 + 1) * (1 - fx) + p(x0 + 1, y0 + 1) * fx) * fy
        }
        val out = DoubleArray(w * h * channels)
        for (y in 0 until h) for (x in 0 until w) {
            val sums = DoubleArray(channels) { ref[(y * w + x) * channels + it] }
            var sw = 1.0
            var refL = 0.0
            for (j in -1..1) for (i in -1..1) refL += lum(ref, (y + j).coerceIn(0, h - 1) * w + (x + i).coerceIn(0, w - 1))
            refL /= 9
            for ((img, f) in alts) {
                val (dx, dy) = displacement(f, x.toDouble(), y.toDouble())
                val ax = x + dx; val ay = y + dy
                var altL = 0.0
                for (j in -1..1) for (i in -1..1) {
                    var l = 0.0
                    for (c in 0 until channels) l += sampleC(img, ax + i, ay + j, c)
                    altL += l / channels
                }
                altL /= 9
                val wgt = weight(kotlin.math.abs(altL - refL), f.noiseSigma)
                for (c in 0 until channels) sums[c] += wgt * sampleC(img, ax, ay, c)
                sw += wgt
            }
            for (c in 0 until channels) out[(y * w + x) * channels + c] = sums[c] / sw
        }
        return out
    }

    /** Converts an aligner field (full-res mosaic pixels) to RAW quad units (half resolution). */
    fun toQuadUnits(f: AlignmentField): AlignmentField = AlignmentField(
        f.tilesX, f.tilesY, f.tile / 2, FloatArray(f.dx.size) { f.dx[it] / 2 }, FloatArray(f.dy.size) { f.dy[it] / 2 }, f.noiseSigma / 2,
    )
}
