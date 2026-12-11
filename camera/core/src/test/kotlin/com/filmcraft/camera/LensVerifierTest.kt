package com.filmcraft.camera

import com.filmcraft.camera.capabilities.Facing
import com.filmcraft.camera.capabilities.LensOption
import com.filmcraft.camera.capabilities.LensStrategy
import com.filmcraft.camera.session.LensCheck
import com.filmcraft.camera.session.LensVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LensVerifierTest {
    // As reported by a Galaxy S25 Ultra: 3x tele (sensor 6) via logical camera 0 at 2.74.
    private val tele = LensOption("back:3", Facing.BACK, "3", 2.74f, 61f, "6", "0", LensStrategy.LOGICAL_ZOOM, 2.7408f, listOf(3f))

    @Test fun waitsForSettleThenVerifies() {
        val v = LensVerifier(tele, startMs = 0)
        assertEquals(LensCheck.Checking, v.onResult("5", 100).check)
        assertEquals(LensCheck.Verified, v.onResult("6", 800).check)
    }

    @Test fun stepsToNominalRatioWhenHalKeepsMainSensor() {
        val v = LensVerifier(tele, startMs = 0)
        val d = v.onResult("5", 800)
        assertTrue(d.zoomChanged)
        assertEquals(3f, d.zoomRatio, 0f)
        assertEquals(LensCheck.Checking, v.onResult("5", 1000).check) // settling at the new ratio
        assertEquals(LensCheck.Verified, v.onResult("6", 1600).check)
    }

    @Test fun reportsSubstitutionWhenNoRatioWorks() {
        val v = LensVerifier(tele, startMs = 0)
        v.onResult("5", 800)
        val d = v.onResult("5", 1600)
        assertEquals(LensCheck.Substituted("5"), d.check)
        assertFalse(d.zoomChanged)
    }

    @Test fun laterLowLightSwitchIsReportedNotFought() {
        val v = LensVerifier(tele, startMs = 0)
        v.onResult("6", 800)
        val d = v.onResult("5", 5000)
        assertEquals(LensCheck.Substituted("5"), d.check)
        assertEquals(2.7408f, d.zoomRatio, 0f)
        assertEquals(LensCheck.Verified, v.onResult("6", 6000).check)
    }

    @Test fun directAndUnreported() {
        val direct = tele.copy(strategy = LensStrategy.DIRECT, openCameraId = "6")
        assertEquals(LensCheck.Direct, LensVerifier(direct, 0).onResult(null, 0).check)
        assertEquals(LensCheck.Unreported, LensVerifier(tele, 0).onResult(null, 900).check)
    }
}
