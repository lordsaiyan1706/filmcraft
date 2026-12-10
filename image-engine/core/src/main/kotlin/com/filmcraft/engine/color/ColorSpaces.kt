package com.filmcraft.engine.color

import com.filmcraft.engine.math.Mat3

/** CIE 1931 xy chromaticity. */
data class Chromaticity(val x: Double, val y: Double) {
    fun toXyz(luminance: Double = 1.0): DoubleArray =
        doubleArrayOf(x / y * luminance, luminance, (1.0 - x - y) / y * luminance)
}

/**
 * An RGB colour space defined by primaries and white point. The RGB->XYZ matrix is
 * derived from the primaries rather than copied as magic numbers, and verified in tests.
 */
enum class RgbColorSpace(
    val red: Chromaticity,
    val green: Chromaticity,
    val blue: Chromaticity,
    val white: Chromaticity,
) {
    SRGB(Chromaticity(0.640, 0.330), Chromaticity(0.300, 0.600), Chromaticity(0.150, 0.060), WhitePoints.D65),
    DISPLAY_P3(Chromaticity(0.680, 0.320), Chromaticity(0.265, 0.690), Chromaticity(0.150, 0.060), WhitePoints.D65),
    REC2020(Chromaticity(0.708, 0.292), Chromaticity(0.170, 0.797), Chromaticity(0.131, 0.046), WhitePoints.D65);

    val toXyz: Mat3 by lazy { rgbToXyz(red, green, blue, white) }
    val fromXyz: Mat3 by lazy { toXyz.inverse() }

    /** Luminance (Y) coefficients of the linear RGB channels. */
    val luminanceWeights: DoubleArray by lazy { doubleArrayOf(toXyz[1, 0], toXyz[1, 1], toXyz[1, 2]) }

    fun conversionTo(other: RgbColorSpace): Mat3 = if (other == this) Mat3.IDENTITY else other.fromXyz * toXyz

    companion object {
        fun rgbToXyz(r: Chromaticity, g: Chromaticity, b: Chromaticity, w: Chromaticity): Mat3 {
            val xr = r.toXyz(); val xg = g.toXyz(); val xb = b.toXyz()
            val p = Mat3.of(
                xr[0], xg[0], xb[0],
                xr[1], xg[1], xb[1],
                xr[2], xg[2], xb[2],
            )
            val s = p.inverse().apply(w.toXyz()[0], 1.0, w.toXyz()[2])
            return Mat3.of(
                xr[0] * s[0], xg[0] * s[1], xb[0] * s[2],
                xr[1] * s[0], xg[1] * s[1], xb[1] * s[2],
                xr[2] * s[0], xg[2] * s[1], xb[2] * s[2],
            )
        }
    }
}

object WhitePoints {
    val D65 = Chromaticity(0.31271, 0.32902)
    val D50 = Chromaticity(0.34567, 0.35850)
}
