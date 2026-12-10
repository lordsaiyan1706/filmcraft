package com.filmcraft.engine

import com.filmcraft.engine.color.OkLab
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.color.WhiteBalance
import com.filmcraft.engine.color.WhitePoints
import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.engine.math.Mat3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorMathTest {
    private fun assertMatEquals(expected: Mat3, actual: Mat3, tol: Double) {
        for (r in 0..2) for (c in 0..2) assertEquals("[$r,$c]", expected[r, c], actual[r, c], tol)
    }

    @Test fun matrixInverseRoundTrips() {
        val m = RgbColorSpace.DISPLAY_P3.toXyz
        assertMatEquals(Mat3.IDENTITY, m * m.inverse(), 1e-12)
    }

    @Test fun srgbMatrixMatchesIec61966() {
        val m = RgbColorSpace.SRGB.toXyz
        // IEC 61966-2-1 reference values (4 decimals).
        assertEquals(0.4124, m[0, 0], 2e-4); assertEquals(0.3576, m[0, 1], 2e-4); assertEquals(0.1805, m[0, 2], 2e-4)
        assertEquals(0.2126, m[1, 0], 2e-4); assertEquals(0.7152, m[1, 1], 2e-4); assertEquals(0.0722, m[1, 2], 2e-4)
        assertEquals(0.0193, m[2, 0], 2e-4); assertEquals(0.1192, m[2, 1], 2e-4); assertEquals(0.9505, m[2, 2], 2e-4)
    }

    @Test fun displayP3LuminanceWeights() {
        val w = RgbColorSpace.DISPLAY_P3.luminanceWeights
        assertEquals(0.2290, w[0], 3e-4); assertEquals(0.6917, w[1], 3e-4); assertEquals(0.0793, w[2], 3e-4)
    }

    @Test fun whiteMapsToWhiteAcrossSpaces() {
        for (a in RgbColorSpace.entries) for (b in RgbColorSpace.entries) {
            val v = a.conversionTo(b).apply(1.0, 1.0, 1.0)
            for (c in v) assertEquals(1.0, c, 1e-9)
        }
    }

    @Test fun transferFunctionRoundTrip() {
        var x = -0.5
        while (x <= 1.5) {
            assertEquals(x, TransferFunctions.srgbToLinear(TransferFunctions.linearToSrgb(x)), 1e-12)
            x += 0.001
        }
        assertEquals(0.214, TransferFunctions.srgbToLinear(0.5), 1e-3)
    }

    @Test fun oklabWhiteAndReferenceHues() {
        val w = RgbColorSpace.SRGB.toXyz.apply(1.0, 1.0, 1.0)
        OkLab.fromXyz(w)
        assertEquals(1.0, w[0], 1e-4); assertEquals(0.0, w[1], 1e-4); assertEquals(0.0, w[2], 1e-4)
        fun hue(r: Double, g: Double, b: Double): Double {
            val v = RgbColorSpace.SRGB.toXyz.apply(r, g, b); OkLab.fromXyz(v); OkLab.toLch(v); return v[2]
        }
        assertEquals(HueAnchor.RED.degrees, hue(1.0, 0.0, 0.0), 2.0)
        assertEquals(HueAnchor.YELLOW.degrees, hue(1.0, 1.0, 0.0), 6.0)
        assertEquals(HueAnchor.GREEN.degrees, hue(0.0, 1.0, 0.0), 2.0)
        assertEquals(HueAnchor.CYAN.degrees, hue(0.0, 1.0, 1.0), 2.0)
        assertEquals(HueAnchor.MAGENTA.degrees, hue(1.0, 0.0, 1.0), 2.0)
    }

    @Test fun oklabRoundTrip() {
        val v = doubleArrayOf(0.2, 0.5, 0.9)
        val orig = v.copyOf()
        OkLab.fromXyz(v); OkLab.toLch(v); OkLab.fromLch(v); OkLab.toXyz(v)
        for (i in 0..2) assertEquals(orig[i], v[i], 1e-9)
    }

    @Test fun planckianLocusKnownValues() {
        val c5000 = WhiteBalance.planckianXy(5000.0)
        assertEquals(0.3451, c5000.x, 2e-3); assertEquals(0.3516, c5000.y, 2e-3)
        val c2856 = WhiteBalance.planckianXy(2856.0) // CIE illuminant A
        assertEquals(0.4476, c2856.x, 2e-3); assertEquals(0.4074, c2856.y, 2e-3)
    }

    @Test fun bradfordIdentityAndMapping() {
        val same = WhiteBalance.bradford(WhitePoints.D65, WhitePoints.D65)
        assertMatEquals(Mat3.IDENTITY, same, 1e-12)
        val m = WhiteBalance.bradford(WhitePoints.D50, WhitePoints.D65)
        val d50 = WhitePoints.D50.toXyz(); val d65 = WhitePoints.D65.toXyz()
        val mapped = m.apply(d50[0], d50[1], d50[2])
        for (i in 0..2) assertEquals(d65[i], mapped[i], 1e-9)
    }

    @Test fun lowerKelvinRendersCoolerAndTintIsMagenta() {
        val toWorking = RgbColorSpace.SRGB
        fun neutralAfter(target: Double, tint: Double): DoubleArray {
            val cat = WhiteBalance.relativeCorrection(5500.0, target, tint)
            val m = toWorking.fromXyz * cat * toWorking.toXyz
            return m.apply(0.5, 0.5, 0.5)
        }
        val cool = neutralAfter(3200.0, 0.0)
        assertTrue("3200K setting under daylight balance should look blue", cool[2] > cool[0])
        val warm = neutralAfter(8000.0, 0.0)
        assertTrue("8000K setting should look warm", warm[0] > warm[2])
        val same = neutralAfter(5500.0, 0.0)
        for (c in same) assertEquals(0.5, c, 1e-6)
        val magenta = neutralAfter(5500.0, 50.0)
        assertTrue("positive tint compensates toward magenta (green lowered)", magenta[1] < magenta[0] && magenta[1] < magenta[2])
    }

    @Test fun tintIsPerpendicularAndSmall() {
        val base = WhiteBalance.planckianXy(5500.0)
        val t = WhiteBalance.kelvinTintXy(5500.0, 100.0)
        val (u0, v0) = WhiteBalance.xyToUv(base); val (u1, v1) = WhiteBalance.xyToUv(t)
        val dist = kotlin.math.sqrt((u1 - u0) * (u1 - u0) + (v1 - v0) * (v1 - v0))
        assertEquals(0.02, dist, 1e-4)
        val (ua, va) = WhiteBalance.xyToUv(WhiteBalance.planckianXy(5450.0))
        val (ub, vb) = WhiteBalance.xyToUv(WhiteBalance.planckianXy(5550.0))
        val dot = (u1 - u0) * (ub - ua) + (v1 - v0) * (vb - va)
        val tangentLen = kotlin.math.sqrt((ub - ua) * (ub - ua) + (vb - va) * (vb - va))
        assertEquals("offset must be perpendicular to the locus", 0.0, dot / (dist * tangentLen), 1e-3)
        assertTrue("positive tint must lie below the locus (magenta)", v1 < v0)
    }
}
