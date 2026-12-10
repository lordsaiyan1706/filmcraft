package com.filmcraft.gpu

import org.junit.Assert.assertEquals
import org.junit.Test

class StillGeometryTest {
    private fun check(rotation: Int, mirror: Boolean, u: Float, v: Float, s: Float, t: Float) {
        val (rs, rt) = StillRenderer.mapUv(StillRenderer.uvMatrix(rotation, mirror), u, v)
        assertEquals("rot=$rotation mirror=$mirror s", s, rs, 1e-6f)
        assertEquals("rot=$rotation mirror=$mirror t", t, rt, 1e-6f)
    }

    @Test fun rotationsMapCornersCorrectly() {
        // Upright top-left corner (0,0) comes from:
        check(0, false, 0f, 0f, 0f, 0f)
        check(90, false, 0f, 0f, 0f, 1f)   // sensor bottom-left (rotated 90 CW)
        check(180, false, 0f, 0f, 1f, 1f)
        check(270, false, 0f, 0f, 1f, 0f)
        // Upright top-right corner (1,0):
        check(90, false, 1f, 0f, 0f, 0f)
        check(270, false, 1f, 0f, 1f, 1f)
    }

    @Test fun mirrorFlipsHorizontallyInOutputSpace() {
        check(0, true, 0f, 0f, 1f, 0f)
        check(270, true, 0f, 0f, 1f, 1f) // same source as unmirrored top-right
        check(90, true, 1f, 0.5f, 0.5f, 1f)
    }

    @Test fun sharpAmountIsMonotone() {
        assertEquals(0f, ShaderLibrary.sharpAmount(0.0), 0f)
        assertEquals(0.9f, ShaderLibrary.sharpAmount(1.0), 1e-6f)
        assertEquals(-0.8f, ShaderLibrary.sharpAmount(-1.0), 1e-6f)
    }
}
