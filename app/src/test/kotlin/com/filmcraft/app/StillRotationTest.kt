package com.filmcraft.app

import com.filmcraft.app.camera.CameraViewModel.Companion.stillRotation
import com.filmcraft.camera.capabilities.Facing
import org.junit.Assert.assertEquals
import org.junit.Test

class StillRotationTest {
    @Test fun backCameraPortraitAndLandscape() {
        assertEquals(90, stillRotation(90, 0, Facing.BACK))
        assertEquals(180, stillRotation(90, 90, Facing.BACK))
        assertEquals(0, stillRotation(90, 270, Facing.BACK))
        assertEquals(90, stillRotation(90, 10, Facing.BACK)) // snaps to nearest quadrant
        assertEquals(90, stillRotation(90, 350, Facing.BACK))
    }

    @Test fun frontCameraCountsOppositeDirection() {
        assertEquals(270, stillRotation(270, 0, Facing.FRONT))
        assertEquals(180, stillRotation(270, 90, Facing.FRONT))
        assertEquals(0, stillRotation(270, 270, Facing.FRONT))
    }
}
