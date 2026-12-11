package com.filmcraft.camera.perf

import kotlin.math.ceil
import kotlin.math.floor

/** One per-second sample taken while a benchmark runs. */
data class PerfSample(
    val cameraFps: Float,
    val previewFps: Float,
    val renderCpuMs: Float,
    val gpuMs: Float?,
    val thermalStatus: Int,
)

/**
 * Result of a timed preview measurement. [sustained] is true only if the slowest 5% of seconds
 * still reached 95% of the requested rate, so "60 fps" is claimed only when it was measured.
 */
data class BenchmarkResult(
    val label: String,
    val requestedFps: Int,
    val seconds: Int,
    val cameraFpsAvg: Float,
    val cameraFpsMin: Float,
    val previewFpsAvg: Float,
    val previewFpsP5: Float,
    val previewFpsMin: Float,
    val renderCpuMsAvg: Float,
    val renderCpuMsP95: Float,
    val gpuMsAvg: Float?,
    val gpuMsP95: Float?,
    val thermalStart: Int,
    val thermalEnd: Int,
) {
    val sustained: Boolean get() = previewFpsP5 >= requestedFps * 0.95f && cameraFpsMin >= requestedFps * 0.9f

    companion object {
        /** Number of leading samples ignored (frame-rate counters need a second to settle). */
        const val WARMUP = 1

        fun summarize(label: String, requestedFps: Int, all: List<PerfSample>): BenchmarkResult? {
            val s = all.drop(WARMUP)
            if (s.isEmpty()) return null
            val preview = s.map { it.previewFps }.sorted()
            val cpu = s.map { it.renderCpuMs }.sorted()
            val gpu = s.mapNotNull { it.gpuMs }.sorted()
            return BenchmarkResult(
                label = label, requestedFps = requestedFps, seconds = s.size,
                cameraFpsAvg = s.map { it.cameraFps }.average().toFloat(),
                cameraFpsMin = s.minOf { it.cameraFps },
                previewFpsAvg = preview.average().toFloat(),
                previewFpsP5 = percentileLow(preview, 0.05),
                previewFpsMin = preview.first(),
                renderCpuMsAvg = cpu.average().toFloat(),
                renderCpuMsP95 = percentileHigh(cpu, 0.95),
                gpuMsAvg = gpu.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                gpuMsP95 = gpu.takeIf { it.isNotEmpty() }?.let { percentileHigh(it, 0.95) },
                thermalStart = s.first().thermalStatus,
                thermalEnd = s.last().thermalStatus,
            )
        }

        /** Conservative low percentile (rounds toward the worse sample). */
        fun percentileLow(sorted: List<Float>, q: Double): Float = sorted[floor((sorted.size - 1) * q).toInt()]
        /** Conservative high percentile (rounds toward the worse sample). */
        fun percentileHigh(sorted: List<Float>, q: Double): Float = sorted[ceil((sorted.size - 1) * q).toInt()]
    }
}
