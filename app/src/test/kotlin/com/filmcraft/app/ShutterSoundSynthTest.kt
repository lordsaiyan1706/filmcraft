package com.filmcraft.app

import com.filmcraft.app.camera.ShutterSoundSynth
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ShutterSoundSynthTest {
    private val pcm = ShutterSoundSynth.pcm()

    @Test fun lengthPeakAndDeterminism() {
        assertEquals(ShutterSoundSynth.SAMPLE_RATE * ShutterSoundSynth.DURATION_MS / 1000, pcm.size)
        val peak = pcm.maxOf { abs(it.toInt()) }
        assertEquals(0.708 * Short.MAX_VALUE, peak.toDouble(), 2.0) // -3 dBFS, no clipping
        assertArrayEquals(pcm, ShutterSoundSynth.pcm())
        assertEquals(0, pcm.last().toInt()) // faded out
    }

    @Test fun twoDistinctClicks() {
        // Energy in 2 ms windows: two peaks ~26 ms apart, quiet in between and at the end.
        val win = ShutterSoundSynth.SAMPLE_RATE / 500
        val energy = (0 until pcm.size / win).map { w -> (0 until win).sumOf { val v = pcm[w * win + it].toDouble(); v * v } }
        val first = energy.indices.take(5).maxBy { energy[it] }
        val second = (first + 8 until first + 18).maxBy { energy[it] }
        assertEquals(ShutterSoundSynth.SECOND_CLICK_MS, (second - first) * 2.0, 4.0)
        assertTrue("gap should be quieter", energy[first + 7] < 0.2 * energy[second])
        assertTrue("tail should be near silent", energy.takeLast(5).max() < 0.01 * energy[first])
    }
}
