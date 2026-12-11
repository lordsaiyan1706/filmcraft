package com.filmcraft.camera

import com.filmcraft.camera.perf.BenchmarkResult
import com.filmcraft.camera.perf.PerfSample
import com.filmcraft.camera.perf.PerformanceMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkTest {
    private fun samples(vararg fps: Float) = fps.map { PerfSample(it, it, 4f, null, 0) }

    @Test fun warmupSampleIsIgnored() {
        val r = BenchmarkResult.summarize("t", 30, samples(5f, 30f, 30f, 30f))!!
        assertEquals(3, r.seconds)
        assertEquals(30f, r.previewFpsMin, 0f)
        assertTrue(r.sustained)
        assertNull(r.gpuMsAvg)
    }

    @Test fun sixtyIsNotClaimedWhenSomeSecondsDrop() {
        val fps = FloatArray(21) { if (it == 0) 0f else if (it % 5 == 0) 48f else 60f }
        val r = BenchmarkResult.summarize("60", 60, samples(*fps))!!
        assertFalse(r.sustained)
        assertEquals(57.6f, r.previewFpsAvg, 0.01f)
    }

    @Test fun sixtyIsClaimedWhenMeasured() {
        val r = BenchmarkResult.summarize("60", 60, samples(0f, *FloatArray(10) { 59.8f }))!!
        assertTrue(r.sustained)
    }

    @Test fun monitorRecordsTicksIntoResult() {
        val m = PerformanceMonitor()
        m.onRender(30f, 3f, 1.5f); m.onCameraFps(30f)
        m.startBenchmark("x", 30, seconds = 3)
        repeat(4) { m.tick() }
        assertEquals(0, m.benchmarkRemaining.value)
        val r = m.benchmarks.value.single()
        assertEquals(3, r.seconds)
        assertEquals(1.5f, r.gpuMsAvg!!, 0f)
        m.tick() // idle ticks change nothing
        assertEquals(1, m.benchmarks.value.size)
    }
}
