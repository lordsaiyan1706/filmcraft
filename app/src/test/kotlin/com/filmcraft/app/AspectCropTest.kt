package com.filmcraft.app

import com.filmcraft.app.camera.AspectCrop
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AspectCropTest {
    @Test fun landscapeCrops() {
        assertArrayEquals(intArrayOf(0, 0, 4080, 3060), AspectCrop.rect(4080, 3060, "4:3"))
        assertArrayEquals(intArrayOf(0, 170, 4080, 2720), AspectCrop.rect(4080, 3060, "3:2"))
        assertArrayEquals(intArrayOf(0, 383, 4080, 2294), AspectCrop.rect(4080, 3060, "16:9"))
        assertArrayEquals(intArrayOf(510, 0, 3060, 3060), AspectCrop.rect(4080, 3060, "1:1"))
    }

    @Test fun portraitFollowsOrientation() {
        // 3:2 on a portrait photo is 2:3.
        assertArrayEquals(intArrayOf(170, 0, 2720, 4080), AspectCrop.rect(3060, 4080, "3:2"))
    }

    @Test fun parsingAndCycling() {
        assertEquals(3 to 2, AspectCrop.parse("2:3"))
        assertEquals(4 to 3, AspectCrop.parse("nonsense"))
        assertEquals("3:2", AspectCrop.next("4:3"))
        assertEquals("4:3", AspectCrop.next("1:1"))
    }
}
