package com.filmcraft.camera.capabilities

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LensClassifierTest {
    private fun sensor(
        id: String, focal: Float, sensorW: Float, sensorH: Float, px: SizeI, openable: Boolean,
        facing: Facing = Facing.BACK, parent: String? = null,
    ) = CameraModule(
        id = id, logicalParentId = parent, openable = openable, facing = facing, hardwareLevel = "FULL",
        capabilities = listOf(Cap.BACKWARD_COMPATIBLE), focalLengthsMm = listOf(focal),
        sensorPhysicalSizeMm = listOf(sensorW, sensorH), pixelArray = px,
        activeArray = RectI(0, 0, px.width, px.height),
    )

    private fun logical(id: String, physical: List<String>, zoom: FloatRangeS, eqSource: CameraModule) =
        eqSource.copy(id = id, openable = true, physicalIds = physical, capabilities = listOf(Cap.BACKWARD_COMPATIBLE, Cap.LOGICAL_MULTI_CAMERA), zoomRatioRange = zoom)

    // Approximate S25 Ultra-like optics (focal lengths / sensor sizes chosen to give ~13/23/77/108mm eq).
    private val uw = sensor("52", 2.8f, 7.2f, 5.4f, SizeI(8160, 6120), openable = false)
    private val main = sensor("53", 6.3f, 9.6f, 7.2f, SizeI(16320, 12240), openable = false)
    private val tele3 = sensor("54", 6.6f, 3.0f, 2.2f, SizeI(3648, 2736), openable = false)
    private val tele5 = sensor("55", 17.5f, 5.6f, 4.2f, SizeI(8160, 6120), openable = false)

    @Test fun equivalentFocalUsesActiveAreaDiagonal() {
        assertEquals(22.7f, main.equivalentFocalMm!!, 0.5f)
        val cropped = main.copy(activeArray = RectI(0, 0, 8160, 6120))
        assertEquals(45.4f, cropped.equivalentFocalMm!!, 0.5f)
    }

    @Test fun logicalOnlyDeviceUsesZoomRatio() {
        val log = logical("0", listOf("52", "53", "54", "55"), FloatRangeS(0.6f, 100f), main)
        val opts = LensClassifier.classify(listOf(log, uw, main, tele3, tele5), Facing.BACK)
        assertEquals(listOf("0.6", "1", "3", "5"), opts.map { it.label })
        assertTrue(opts.all { it.strategy == LensStrategy.LOGICAL_ZOOM && it.openCameraId == "0" })
        assertEquals(1f, opts[1].zoomRatio, 0.01f)
        assertEquals(opts[3].relativeZoom, opts[3].zoomRatio, 0.01f)
        // Tele options also offer the nominal ratio as a fallback when it is above the optical one.
        opts.filter { it.relativeZoom > 1.5f }.forEach { o ->
            val nominal = o.label.toFloat()
            if (nominal > o.zoomRatio + 0.05f) assertEquals(listOf(nominal), o.fallbackZoomRatios)
            else assertTrue(o.fallbackZoomRatios.isEmpty())
        }
        assertTrue(opts[0].fallbackZoomRatios.isEmpty() && opts[1].fallbackZoomRatios.isEmpty())
    }

    @Test fun openablePhysicalSensorsAreOpenedDirectly() {
        val log = logical("0", listOf("52", "53", "54", "55"), FloatRangeS(0.6f, 100f), main)
        val uwOpen = uw.copy(id = "2", openable = true)
        val opts = LensClassifier.classify(listOf(log, uwOpen, main, tele3, tele5), Facing.BACK)
        val u = opts.first { it.label == "0.6" }
        assertEquals(LensStrategy.DIRECT, u.strategy)
        assertEquals("2", u.openCameraId)
    }

    @Test fun sensorsOutsideLogicalZoomRangeAreOmittedNotFaked() {
        val log = logical("0", listOf("53", "54"), FloatRangeS(1f, 10f), main)
        val opts = LensClassifier.classify(listOf(log, uw, main, tele3), Facing.BACK)
        assertEquals(listOf("1", "3"), opts.map { it.label })
    }

    @Test fun frontCameraIsIndependent() {
        val front = sensor("1", 3.0f, 5.0f, 3.75f, SizeI(4000, 3000), openable = true, facing = Facing.FRONT)
        val opts = LensClassifier.classify(listOf(front, main.copy(openable = true)), Facing.FRONT)
        assertEquals(1, opts.size); assertEquals("1", opts[0].openCameraId); assertEquals("1", opts[0].label)
    }

    @Test fun labels() {
        assertEquals("0.6", LensClassifier.label(0.57f))
        assertEquals("0.5", LensClassifier.label(0.52f))
        assertEquals("1", LensClassifier.label(1.02f))
        assertEquals("3", LensClassifier.label(2.9f))
        assertEquals("5", LensClassifier.label(4.8f))
    }
}
