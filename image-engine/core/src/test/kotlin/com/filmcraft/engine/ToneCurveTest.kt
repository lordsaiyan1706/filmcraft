package com.filmcraft.engine

import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.tone.MonotoneSpline
import com.filmcraft.engine.tone.NEUTRAL_MID_OUT
import com.filmcraft.engine.tone.ToneCurve
import com.filmcraft.engine.tone.ToneParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class ToneCurveTest {
    private fun assertMonotone(curve: ToneCurve) {
        var prev = -1.0
        var x = 1e-5
        while (x < 8.0) {
            val y = curve.applyEncoded(x)
            assertTrue("non-monotone at $x ($prev -> $y) for ${curve.params}", y >= prev - 1e-12)
            assertTrue(y in 0.0..1.0)
            prev = y
            x *= 1.01
        }
    }

    @Test fun splineIsMonotoneAndInterpolates() {
        val s = MonotoneSpline(doubleArrayOf(0.0, 1.0, 2.0, 3.0), doubleArrayOf(0.0, 0.1, 0.9, 1.0))
        assertEquals(0.1, s.eval(1.0), 1e-12)
        var prev = -1.0; var x = 0.0
        while (x <= 3.0) { val y = s.eval(x); assertTrue(y >= prev); prev = y; x += 0.001 }
    }

    @Test fun allParameterCombinationsAreMonotone() {
        for (c in listOf(-1.0, 0.0, 1.0)) for (h in listOf(-2.0, 0.0, 4.0)) for (s in listOf(-2.0, 0.0, 4.0))
            for (bp in listOf(-1.0, 0.0, 1.0)) for (dr in listOf(0.0, 1.0, 2.0)) for (bc in listOf(0.84, 1.0, 1.38)) {
                assertMonotone(ToneCurve(ToneParams(baseContrast = bc, contrast = c, highlights = h, shadows = s, blackPoint = bp, drStops = dr)))
            }
    }

    @Test fun neutralCurveIsNearIdentityOnDisplayReferredInput() {
        val curve = ToneCurve(ToneParams())
        var e = 0.02
        while (e <= 0.97) {
            val lin = TransferFunctions.srgbToLinear(e)
            assertEquals("at encoded $e", e, curve.applyEncoded(lin), 0.03)
            e += 0.01
        }
        assertEquals(NEUTRAL_MID_OUT, curve.applyEncoded(0.18), 1e-9)
    }

    @Test fun contrastSteepensMidtones() {
        val lo = ToneCurve(ToneParams(contrast = -1.0)); val hi = ToneCurve(ToneParams(contrast = 1.0))
        fun slope(c: ToneCurve) = c.applyEncoded(0.18 * 2.0.pow(0.5)) - c.applyEncoded(0.18 * 2.0.pow(-0.5))
        assertTrue(slope(hi) > slope(lo) * 1.3)
    }

    @Test fun highlightsAndShadowsMoveTheRightWay() {
        val base = ToneCurve(ToneParams())
        val hiUp = ToneCurve(ToneParams(highlights = 3.0))
        val shDeep = ToneCurve(ToneParams(shadows = 3.0))
        assertTrue(hiUp.applyEncoded(0.6) > base.applyEncoded(0.6))
        assertTrue(shDeep.applyEncoded(0.03) < base.applyEncoded(0.03))
        // Highlight control leaves deep shadows alone and vice versa.
        assertEquals(base.applyEncoded(0.02), hiUp.applyEncoded(0.02), 1e-3)
        assertEquals(base.applyEncoded(0.7), shDeep.applyEncoded(0.7), 1e-3)
    }

    @Test fun blackPointLiftsAndCrushes() {
        val lift = ToneCurve(ToneParams(blackPoint = -1.0)); val crush = ToneCurve(ToneParams(blackPoint = 1.0))
        val base = ToneCurve(ToneParams())
        assertTrue(lift.applyEncoded(0.0) > 0.05)
        assertTrue(crush.applyEncoded(0.01) < base.applyEncoded(0.01))
    }

    @Test fun dynamicRangeModesKeepMidGreyAndRecoverHighlights() {
        for (dr in listOf(1.0, 2.0)) {
            val c = ToneCurve(ToneParams(drStops = dr))
            assertEquals(NEUTRAL_MID_OUT, c.applyEncoded(0.18), 1e-9)
            // Highlights captured dr stops darker and lifted back still reach white without clipping early.
            val clipInput = 2.0.pow(dr)
            assertTrue(c.applyEncoded(clipInput) > 0.97)
            assertTrue("DR$dr must not clip before the extra headroom", c.applyEncoded(clipInput * 0.5) < 0.97)
        }
        val dr100 = ToneCurve(ToneParams()); val dr400 = ToneCurve(ToneParams(drStops = 2.0))
        assertTrue(abs(dr400.applyEncoded(0.9) - dr100.applyEncoded(0.9)) > 0.02)
    }
}
