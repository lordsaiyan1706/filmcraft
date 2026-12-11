package com.filmcraft.camera

import com.filmcraft.camera.capabilities.Cap
import com.filmcraft.camera.capabilities.CameraModule
import com.filmcraft.camera.capabilities.Facing
import com.filmcraft.camera.capabilities.IntRangeS
import com.filmcraft.camera.capabilities.LongRangeS
import com.filmcraft.camera.capabilities.RectI
import com.filmcraft.camera.controls.AePlan
import com.filmcraft.camera.controls.AfPlan
import com.filmcraft.camera.controls.CaptureControls
import com.filmcraft.camera.controls.ExposureMode
import com.filmcraft.camera.controls.ExposureScales
import com.filmcraft.camera.controls.FocusMode
import com.filmcraft.camera.controls.Metering
import com.filmcraft.camera.controls.MeteringMapper
import com.filmcraft.camera.controls.NormPoint
import com.filmcraft.camera.controls.RecipeCaptureInputs
import com.filmcraft.camera.controls.RequestPlanner
import com.filmcraft.recipe.DynamicRange
import com.filmcraft.recipe.HalAwb
import com.filmcraft.recipe.WbPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPlannerTest {
    private val full = CameraModule(
        id = "0", openable = true, facing = Facing.BACK, hardwareLevel = "LEVEL_3",
        capabilities = listOf(Cap.BACKWARD_COMPATIBLE, Cap.MANUAL_SENSOR, Cap.RAW),
        isoRange = IntRangeS(50, 3200), exposureTimeRangeNs = LongRangeS(10_000, 30_000_000_000),
        maxFrameDurationNs = 30_000_000_000, minFocusDistanceDiopters = 10f,
        afModes = listOf("OFF", "AUTO", "CONTINUOUS_PICTURE"), aeModes = listOf("OFF", "ON", "ON_AUTO_FLASH", "ON_ALWAYS_FLASH"),
        awbModes = listOf("AUTO", "DAYLIGHT", "SHADE"), evCompensationRange = IntRangeS(-12, 12), evCompensationStep = 1f / 6,
        maxRegionsAe = 1, maxRegionsAf = 1, flashAvailable = true,
        aeTargetFpsRanges = listOf(IntRangeS(15, 30), IntRangeS(30, 30), IntRangeS(24, 60), IntRangeS(60, 60)),
        activeArray = RectI(0, 0, 4000, 3000), sensorOrientation = 90, oisModes = listOf("OFF", "ON"),
    )
    private val limited = full.copy(
        capabilities = listOf(Cap.BACKWARD_COMPATIBLE), aeModes = listOf("ON"), afModes = listOf("OFF"),
        minFocusDistanceDiopters = 0f, maxRegionsAe = 0, maxRegionsAf = 0, flashAvailable = false,
        evCompensationRange = IntRangeS(-6, 6), evCompensationStep = 1f / 3, awbModes = listOf("AUTO"),
    )
    private val mapper = MeteringMapper(full.activeArray!!, 90, mirrored = false)

    @Test fun autoExposureWithDrLowersExposure() {
        val p = RequestPlanner.plan(full, CaptureControls(), RecipeCaptureInputs(DynamicRange.DR200), mapper)
        assertEquals(AePlan.ON, p.ae)
        assertEquals(1, p.appliedDrStops)
        assertEquals(-6, p.aeCompensationIndex) // -1 EV at 1/6 EV steps
        assertTrue(p.warnings.isEmpty())
    }

    @Test fun drIsLimitedByCompensationRange() {
        val p = RequestPlanner.plan(limited, CaptureControls(evCompensation = -1.5f), RecipeCaptureInputs(DynamicRange.DR400), null)
        // userIdx=-5 (at 1/3 steps -> -1.67 EV rounded), min -6: only 0.33 EV left -> DR100.
        assertEquals(0, p.appliedDrStops)
        assertTrue(p.warnings.any { it.contains("limited") })
    }

    @Test fun manualExposureAppliesDrThroughIso() {
        val c = CaptureControls(exposureMode = ExposureMode.MANUAL, iso = 400, exposureTimeNs = 4_000_000)
        val p = RequestPlanner.plan(full, c, RecipeCaptureInputs(DynamicRange.DR400), mapper)
        assertEquals(AePlan.OFF, p.ae)
        assertEquals(100, p.sensitivity)
        assertEquals(400, p.effectiveIso)
        assertEquals(2, p.appliedDrStops)
        assertEquals(4_000_000L, p.exposureTimeNs)
        assertTrue(p.frameDurationNs!! >= p.exposureTimeNs!!)
    }

    @Test fun manualDrNeedsHighEnoughIso() {
        val c = CaptureControls(exposureMode = ExposureMode.MANUAL, iso = 100)
        val p = RequestPlanner.plan(full, c, RecipeCaptureInputs(DynamicRange.DR400), mapper)
        assertEquals(1, p.appliedDrStops); assertEquals(50, p.sensitivity)
    }

    @Test fun unsupportedManualFallsBackWithWarning() {
        val c = CaptureControls(exposureMode = ExposureMode.MANUAL, focus = FocusMode.Manual(2f), metering = Metering.SPOT)
        val p = RequestPlanner.plan(limited, c, RecipeCaptureInputs(), null)
        assertEquals(AePlan.ON, p.ae)
        assertNull(p.sensitivity)
        assertNull(p.focusDistance)
        assertEquals(3, p.warnings.size)
    }

    @Test fun manualFocusIsClampedToHardwareRange() {
        val p = RequestPlanner.plan(full, CaptureControls(focus = FocusMode.Manual(50f)), RecipeCaptureInputs(), mapper)
        assertEquals(AfPlan.OFF, p.af); assertEquals(10f, p.focusDistance!!, 0f)
    }

    @Test fun tapToFocusCreatesRegionAndTrigger() {
        val p = RequestPlanner.plan(full, CaptureControls(focus = FocusMode.Locked(NormPoint(0.5f, 0.5f), 7)), RecipeCaptureInputs(), mapper)
        assertEquals(AfPlan.AUTO, p.af); assertEquals(7L, p.afTriggerId); assertEquals(1, p.afRegions.size)
        val r = p.afRegions.single()
        assertEquals(2000f, r.x + r.width / 2f, 2f); assertEquals(1500f, r.y + r.height / 2f, 2f)
    }

    @Test fun whiteBalanceFallsBackWhenPresetMissing() {
        val p = RequestPlanner.plan(full, CaptureControls(), RecipeCaptureInputs(wb = WbPlan(HalAwb.INCANDESCENT)), mapper)
        assertEquals(HalAwb.AUTO, p.awb); assertTrue(p.warnings.isNotEmpty())
        val cct = RequestPlanner.plan(full, CaptureControls(), RecipeCaptureInputs(wb = WbPlan(HalAwb.CCT, 4000.0, 0.0)), mapper)
        assertEquals(HalAwb.AUTO, cct.awb)
    }

    @Test fun fpsRangeSelection() {
        assertEquals(IntRangeS(30, 30), RequestPlanner.chooseFpsRange(full.aeTargetFpsRanges, 30))
        assertEquals(IntRangeS(60, 60), RequestPlanner.chooseFpsRange(full.aeTargetFpsRanges, 60))
        assertEquals(IntRangeS(15, 30), RequestPlanner.chooseFpsRange(listOf(IntRangeS(15, 30), IntRangeS(7, 30)).reversed().let { listOf(IntRangeS(15, 30)) }, 60))
        assertNull(RequestPlanner.chooseFpsRange(emptyList(), 30))
    }

    @Test fun meteringMapperRotationsAndMirror() {
        val aa = RectI(0, 0, 4000, 3000)
        // Back camera, sensor rotated 90: top-right of the upright preview is the sensor's top-left.
        val back = MeteringMapper(aa, 90, mirrored = false)
        val (x, y) = back.toSensorNormalized(NormPoint(1f, 0f))
        assertEquals(0f, x, 1e-6f); assertEquals(0f, y, 1e-6f)
        // Front camera (270, mirrored): top-left of preview maps to sensor top-left... after mirror.
        val front = MeteringMapper(aa, 270, mirrored = true)
        val (fx, fy) = front.toSensorNormalized(NormPoint(0f, 0f))
        assertEquals(1f, fx, 1e-6f); assertEquals(1f, fy, 1e-6f)
        // Zoom 2x pulls points toward the centre.
        val zoomed = MeteringMapper(aa, 0, false, zoomRatio = 2f)
        val (zx, _) = zoomed.toSensorNormalized(NormPoint(0f, 0.5f))
        assertEquals(0.25f, zx, 1e-6f)
    }

    @Test fun exposureScalesAreFilteredAndFormatted() {
        assertTrue(ExposureScales.isoValues(full).first() == 50 && ExposureScales.isoValues(full).last() == 3200)
        assertEquals("1/125", ExposureScales.formatShutter(8_000_000))
        assertEquals("2\"", ExposureScales.formatShutter(2_000_000_000))
        assertEquals("+0.7", ExposureScales.formatEv(0.66f))
        assertEquals("∞", ExposureScales.formatFocus(0f))
        assertEquals("50cm", ExposureScales.formatFocus(2f))
    }

    @Test fun recipeNoiseReductionMapsToSupportedHalModes() {
        val all = full.copy(noiseReductionModes = listOf("OFF", "FAST", "HIGH_QUALITY", "MINIMAL"))
        fun nr(m: com.filmcraft.camera.capabilities.CameraModule, v: Double) =
            RequestPlanner.plan(m, CaptureControls(), RecipeCaptureInputs(noiseReduction = v), mapper).stillNoiseReduction
        assertEquals(com.filmcraft.camera.controls.StillNr.HIGH_QUALITY, nr(all, 0.0))
        assertEquals(com.filmcraft.camera.controls.StillNr.HIGH_QUALITY, nr(all, 4.0))
        assertEquals(com.filmcraft.camera.controls.StillNr.MINIMAL, nr(all, -2.0))
        assertEquals(com.filmcraft.camera.controls.StillNr.OFF, nr(all, -4.0))
        val noOff = full.copy(noiseReductionModes = listOf("FAST", "HIGH_QUALITY", "MINIMAL"))
        assertEquals(com.filmcraft.camera.controls.StillNr.MINIMAL, nr(noOff, -4.0))
        val p = RequestPlanner.plan(noOff, CaptureControls(), RecipeCaptureInputs(noiseReduction = -4.0), mapper)
        assertTrue(p.warnings.any { it.contains("Noise reduction") })
    }
}
