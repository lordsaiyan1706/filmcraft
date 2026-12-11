package com.filmcraft.engine.raw

/**
 * A Bayer mosaic as a half-resolution 4-channel image: each texel is one 2x2 CFA tile, channel k
 * holding CFA position k (index `(y and 1) * 2 + (x and 1)`), black-subtracted and scaled to
 * 0..1 by the white level. No white balance or shading yet. Merging in this layout keeps every
 * colour plane separate (no demosaicing before the merge, as in HDR+), and integer displacements
 * in it never change CFA phase.
 */
object RawQuad {
    fun fromMosaic(data: ShortArray, m: RawMetadata): FloatArray {
        val w0 = m.width / 2; val h0 = m.height / 2
        val out = FloatArray(w0 * h0 * 4)
        for (y in 0 until h0) for (x in 0 until w0) for (k in 0..3) {
            val px = 2 * x + (k and 1); val py = 2 * y + (k shr 1)
            val raw = (data[py * m.width + px].toInt() and 0xFFFF).toFloat()
            out[(y * w0 + x) * 4 + k] = (raw - m.black[k]) / (m.white - m.black[k])
        }
        return out
    }

    /** Mean of the 4 CFA samples per tile: the grey image used for alignment and sharpness. */
    fun gray(quad: FloatArray, w0: Int, h0: Int): FloatArray =
        FloatArray(w0 * h0) { i -> (quad[i * 4] + quad[i * 4 + 1] + quad[i * 4 + 2] + quad[i * 4 + 3]) * 0.25f }

    /** [gray] directly from a mosaic, without building the 4-channel image (memory: w*h/4 floats). */
    fun grayFromMosaic(data: ShortArray, m: RawMetadata): FloatArray {
        val w0 = m.width / 2; val h0 = m.height / 2
        val out = FloatArray(w0 * h0)
        for (y in 0 until h0) for (x in 0 until w0) {
            var s = 0f
            for (k in 0..3) {
                val raw = (data[(2 * y + (k shr 1)) * m.width + 2 * x + (k and 1)].toInt() and 0xFFFF).toFloat()
                s += (raw - m.black[k]) / (m.white - m.black[k])
            }
            out[y * w0 + x] = s * 0.25f
        }
        return out
    }

    /** Back to a full-resolution normalised mosaic (levels applied, no gains). */
    fun toMosaic(quad: FloatArray, w0: Int, h0: Int): DoubleArray {
        val w = w0 * 2
        val out = DoubleArray(w * h0 * 2)
        for (y in 0 until h0) for (x in 0 until w0) for (k in 0..3) {
            out[(2 * y + (k shr 1)) * w + 2 * x + (k and 1)] = quad[(y * w0 + x) * 4 + k].toDouble()
        }
        return out
    }
}
