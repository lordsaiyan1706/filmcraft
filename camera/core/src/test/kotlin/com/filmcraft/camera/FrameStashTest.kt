package com.filmcraft.camera

import com.filmcraft.camera.session.FrameStash
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FrameStashTest {
    private class Frame(val name: String) { var closed = false }

    private fun stash(keep: Int = 2) = FrameStash<Frame>(keep) { it.closed = true }

    /** The field bug: RAW arrives before YUV for the same shot. Each stream must get its own frame. */
    @Test fun rawArrivingFirstDoesNotWakeTheYuvWaiter() = runBlocking {
        val yuv = stash(); val raw = stash(1)
        val ts = 763129771067023L
        val waitingYuv = async { yuv.take(ts, 2_000) }
        yield()
        raw.put(ts, Frame("raw"))          // RAW first
        yuv.put(ts, Frame("yuv"))          // then YUV
        assertEquals("yuv", waitingYuv.await().name)
        assertEquals("raw", raw.take(ts, 100).name)
    }

    @Test fun frameArrivingBeforeTakeIsReturned() = runBlocking {
        val s = stash()
        s.put(5, Frame("a"))
        assertEquals("a", s.take(5, 100).name)
        assertEquals(0, s.size)
    }

    @Test fun unclaimedFramesAreReleasedBeyondKeep() {
        val s = stash(keep = 2)
        val frames = (1L..5L).map { Frame("f$it").also { f -> s.put(it, f) } }
        assertEquals(2, s.size)
        assertTrue(frames.take(3).all { it.closed })
        assertTrue(frames.drop(3).none { it.closed })
    }

    @Test fun timeoutLeavesNoWaiterAndLateFrameIsKeptForPruning() = runBlocking {
        val s = stash(keep = 1)
        try { s.take(9, 50); fail("expected timeout") } catch (_: TimeoutCancellationException) {}
        val late = Frame("late")
        s.put(9, late)                     // nobody waits any more: stashed, not leaked to a dead waiter
        assertEquals(1, s.size)
        s.put(10, Frame("next"))
        assertTrue(late.closed)
    }

    @Test fun clearReleasesEverything() {
        val s = stash()
        val a = Frame("a"); s.put(1, a)
        s.clear()
        assertTrue(a.closed)
        assertEquals(0, s.size)
    }

    @Test fun manyShotsInterleavedInBothOrders() = runBlocking {
        val yuv = stash(); val raw = stash(1)
        repeat(50) { i ->
            val ts = 1_000L + i
            val y = async { yuv.take(ts, 1_000) }
            yield()
            if (i % 2 == 0) { raw.put(ts, Frame("r$i")); yuv.put(ts, Frame("y$i")) } else { yuv.put(ts, Frame("y$i")); raw.put(ts, Frame("r$i")) }
            assertEquals("y$i", y.await().name)
            assertEquals("r$i", raw.take(ts, 100).name)
        }
    }
}
