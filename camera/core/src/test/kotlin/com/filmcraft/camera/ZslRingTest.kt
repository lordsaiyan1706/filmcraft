package com.filmcraft.camera

import com.filmcraft.camera.session.FrameMeta
import com.filmcraft.camera.session.ZslRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZslRingTest {
    private class F(val id: Long) { var closed = false }
    private fun meta(iso: Int = 100, t: Long = 10_000_000, comp: Int = -10, zoom: Float? = 1f) = FrameMeta(iso, t, comp, zoom, null, null, null, null)

    @Test fun keepsNewestAndReleasesOld() {
        val ring = ZslRing<F>(3) { it.closed = true }
        val fs = (1L..5L).map { F(it).also { f -> ring.putFrame(it, f); ring.putMeta(it, meta()) } }
        assertEquals(3, ring.size)
        assertTrue(fs[0].closed && fs[1].closed)
        assertEquals(listOf(5L, 4L), ring.takeNewest(2).map { it.first.id })
        assertEquals(1, ring.size)
    }

    @Test fun resultsMayArriveBeforeFrames() {
        val ring = ZslRing<F>(4) { it.closed = true }
        ring.putMeta(7, meta()); ring.putFrame(7, F(7))
        ring.putFrame(8, F(8)) // no result yet: not usable
        assertEquals(listOf(7L), ring.takeNewest(4).map { it.first.id })
    }

    @Test fun onlyMergeableFramesArePicked() {
        val ring = ZslRing<F>(6) { it.closed = true }
        ring.putFrame(1, F(1)); ring.putMeta(1, meta(comp = 0))           // before HDR comp changed
        ring.putFrame(2, F(2)); ring.putMeta(2, meta(iso = 200))          // AE still moving: 2x exposure
        ring.putFrame(3, F(3)); ring.putMeta(3, meta(iso = 110))          // within tolerance
        ring.putFrame(4, F(4)); ring.putMeta(4, meta(zoom = 3f))          // other lens
        ring.putFrame(5, F(5)); ring.putMeta(5, meta())
        ring.putFrame(6, F(6)); ring.putMeta(6, meta())
        assertEquals(listOf(6L, 5L, 3L), ring.takeNewest(6).map { it.first.id })
    }

    @Test fun clearReleasesEverything() {
        val ring = ZslRing<F>(4) { it.closed = true }
        val f = F(1); ring.putFrame(1, f)
        ring.clear()
        assertTrue(f.closed); assertEquals(0, ring.size)
    }
}
