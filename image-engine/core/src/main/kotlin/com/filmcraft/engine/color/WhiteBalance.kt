package com.filmcraft.engine.color

import com.filmcraft.engine.math.Mat3
import com.filmcraft.engine.math.clamp
import kotlin.math.sqrt

/**
 * Correlated colour temperature helpers and Bradford chromatic adaptation.
 */
object WhiteBalance {
    const val MIN_KELVIN = 2000.0
    const val MAX_KELVIN = 12000.0

    /** Bradford cone-response matrix (XYZ -> LMS-like). */
    private val BRADFORD = Mat3.of(
        0.8951, 0.2664, -0.1614,
        -0.7502, 1.7135, 0.0367,
        0.0389, -0.0685, 1.0296,
    )
    private val BRADFORD_INV = BRADFORD.inverse()

    /** Planckian locus chromaticity (Kim et al. 2002 cubic approximation, 1667K-25000K). */
    fun planckianXy(kelvin: Double): Chromaticity {
        val t = clamp(kelvin, 1667.0, 25000.0)
        val t2 = t * t; val t3 = t2 * t
        val x = if (t <= 4000.0) {
            -0.2661239e9 / t3 - 0.2343589e6 / t2 + 0.8776956e3 / t + 0.179910
        } else {
            -3.0258469e9 / t3 + 2.1070379e6 / t2 + 0.2226347e3 / t + 0.240390
        }
        val x2 = x * x; val x3 = x2 * x
        val y = when {
            t <= 2222.0 -> -1.1063814 * x3 - 1.34811020 * x2 + 2.18555832 * x - 0.20219683
            t <= 4000.0 -> -0.9549476 * x3 - 1.37418593 * x2 + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x3 - 5.87338670 * x2 + 3.75112997 * x - 0.37001483
        }
        return Chromaticity(x, y)
    }

    /**
     * Chromaticity for a temperature with a tint offset perpendicular to the Planckian locus
     * in CIE 1960 uv. Positive [tint] moves toward magenta (below the locus), matching common
     * photo-editor conventions. [tint] is in [-100, 100] and maps to Duv of +/-0.02.
     */
    fun kelvinTintXy(kelvin: Double, tint: Double): Chromaticity {
        val base = planckianXy(kelvin)
        if (tint == 0.0) return base
        val (u, v) = xyToUv(base)
        val (u1, v1) = xyToUv(planckianXy(kelvin - 50.0))
        val (u2, v2) = xyToUv(planckianXy(kelvin + 50.0))
        var du = u2 - u1; var dv = v2 - v1
        val len = sqrt(du * du + dv * dv)
        du /= len; dv /= len
        // Unit normal to the locus pointing to the magenta side (lower v in the uv diagram).
        var nu = -dv; var nv = du
        if (nv > 0) { nu = -nu; nv = -nv }
        val amount = clamp(tint, -100.0, 100.0) * 0.0002
        return uvToXy(u + nu * amount, v + nv * amount)
    }

    fun xyToUv(c: Chromaticity): Pair<Double, Double> {
        val d = -2.0 * c.x + 12.0 * c.y + 3.0
        return Pair(4.0 * c.x / d, 6.0 * c.y / d)
    }

    fun uvToXy(u: Double, v: Double): Chromaticity {
        val d = 2.0 * u - 8.0 * v + 4.0
        return Chromaticity(3.0 * u / d, 2.0 * v / d)
    }

    /** Bradford adaptation matrix in XYZ that maps colours seen under [src] white to [dst] white. */
    fun bradford(src: Chromaticity, dst: Chromaticity): Mat3 {
        val s = BRADFORD.apply(src.toXyz()[0], 1.0, src.toXyz()[2])
        val d = BRADFORD.apply(dst.toXyz()[0], 1.0, dst.toXyz()[2])
        return BRADFORD_INV * Mat3.diagonal(d[0] / s[0], d[1] / s[1], d[2] / s[2]) * BRADFORD
    }

    /**
     * Relative correction used by the YUV path: the ISP has already balanced the frame for
     * [referenceKelvin] (HAL daylight preset). To render the scene as if lit by [targetKelvin]
     * we neutralise [targetKelvin] relative to the reference. Because Bradford is diagonal in
     * cone space this equals bradford(target -> reference), independent of the output white.
     *
     * [tint] follows the photo-editor convention for the *result*: positive renders more magenta,
     * which means neutralising an illuminant displaced toward green.
     */
    fun relativeCorrection(referenceKelvin: Double, targetKelvin: Double, tint: Double): Mat3 =
        bradford(kelvinTintXy(targetKelvin, -tint), planckianXy(referenceKelvin))
}
