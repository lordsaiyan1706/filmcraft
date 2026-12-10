package com.filmcraft.engine.color

import com.filmcraft.engine.math.Mat3
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Oklab perceptual colour space (B. Ottosson, 2020), used for hue-selective processing because
 * its hue angle stays stable when chroma or lightness change. Defined from D65 XYZ.
 */
object OkLab {
    private val M1 = Mat3.of(
        0.8189330101, 0.3618667424, -0.1288597137,
        0.0329845436, 0.9293118715, 0.0361456387,
        0.0482003018, 0.2643662691, 0.6338517070,
    )
    private val M2 = Mat3.of(
        0.2104542553, 0.7936177850, -0.0040720468,
        1.9779984951, -2.4285922050, 0.4505937099,
        0.0259040371, 0.7827717662, -0.8086757660,
    )
    private val M1_INV = M1.inverse()
    private val M2_INV = M2.inverse()

    /** XYZ (D65, Y=1 white) -> Oklab, in place. */
    fun fromXyz(v: DoubleArray) {
        M1.applyInPlace(v)
        v[0] = cbrt(v[0]); v[1] = cbrt(v[1]); v[2] = cbrt(v[2])
        M2.applyInPlace(v)
    }

    fun toXyz(v: DoubleArray) {
        M2_INV.applyInPlace(v)
        v[0] = v[0] * v[0] * v[0]; v[1] = v[1] * v[1] * v[1]; v[2] = v[2] * v[2] * v[2]
        M1_INV.applyInPlace(v)
    }

    /** Lab -> LCh in place; hue in degrees [0,360). */
    fun toLch(v: DoubleArray) {
        val c = sqrt(v[1] * v[1] + v[2] * v[2])
        var h = Math.toDegrees(atan2(v[2], v[1]))
        if (h < 0) h += 360.0
        v[1] = c; v[2] = h
    }

    fun fromLch(v: DoubleArray) {
        val r = Math.toRadians(v[2])
        val c = v[1]
        v[1] = c * cos(r); v[2] = c * sin(r)
    }

    /** Euclidean distance in Oklab, approximately perceptual (JND ~ 0.002-0.005). */
    fun deltaE(a: DoubleArray, b: DoubleArray): Double {
        val dl = a[0] - b[0]; val da = a[1] - b[1]; val db = a[2] - b[2]
        return sqrt(dl * dl + da * da + db * db)
    }
}
