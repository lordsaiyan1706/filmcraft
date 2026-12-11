package com.filmcraft.camera.perf

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class CaptureTiming(
    val acquisitionMs: Long,
    val processingMs: Long,
    val encodeAndSaveMs: Long,
    val totalMs: Long,
    val width: Int,
    val height: Int,
)

data class PerfSnapshot(
    val cameraFps: Float = 0f,
    val previewFps: Float = 0f,
    val renderCpuMs: Float = 0f,
    val gpuMs: Float? = null,
    val lutBakeMs: Long? = null,
    val lastCapture: CaptureTiming? = null,
    val capturesMeasured: Int = 0,
    val avgCaptureTotalMs: Float = 0f,
    val thermalStatus: Int = 0,
    val javaHeapMb: Float = 0f,
    val nativeHeapMb: Float = 0f,
    val qualityLevel: String = "full",
)

/**
 * Collects measured (never assumed) performance numbers: camera frame rate from capture results,
 * preview frame rate and render cost from the GL thread, LUT bake time, capture-to-save timings,
 * thermal status and memory. Shown in the debug overlay and exported with the audit report.
 */
@Singleton
class PerformanceMonitor @Inject constructor() {
    private val _snapshot = MutableStateFlow(PerfSnapshot())
    val snapshot: StateFlow<PerfSnapshot> = _snapshot.asStateFlow()
    private val history = ArrayDeque<CaptureTiming>()

    private val _benchmarks = MutableStateFlow<List<BenchmarkResult>>(emptyList())
    /** Completed benchmarks this session, newest last. */
    val benchmarks: StateFlow<List<BenchmarkResult>> = _benchmarks.asStateFlow()
    private val _benchmarkRemaining = MutableStateFlow(0)
    /** Seconds left in the running benchmark, 0 when idle. */
    val benchmarkRemaining: StateFlow<Int> = _benchmarkRemaining.asStateFlow()
    private var benchLabel = ""
    private var benchFps = 30
    private var benchTarget = 0
    private val benchSamples = ArrayList<PerfSample>()

    /** Starts a measurement of [seconds] (+ warm-up) one-second samples, fed by [tick]. */
    @Synchronized
    fun startBenchmark(label: String, requestedFps: Int, seconds: Int = 10) {
        benchLabel = label; benchFps = requestedFps
        benchTarget = seconds + BenchmarkResult.WARMUP
        benchSamples.clear()
        _benchmarkRemaining.value = benchTarget
    }

    /** Called once per second after the counters were updated. */
    @Synchronized
    fun tick() {
        if (benchTarget == 0) return
        val s = _snapshot.value
        benchSamples += PerfSample(s.cameraFps, s.previewFps, s.renderCpuMs, s.gpuMs, s.thermalStatus)
        _benchmarkRemaining.value = benchTarget - benchSamples.size
        if (benchSamples.size >= benchTarget) {
            BenchmarkResult.summarize(benchLabel, benchFps, benchSamples)?.let { r -> _benchmarks.update { (it + r).takeLast(20) } }
            benchTarget = 0
            _benchmarkRemaining.value = 0
        }
    }

    fun onCameraFps(fps: Float) = _snapshot.update { it.copy(cameraFps = fps) }
    fun onRender(fps: Float, cpuMs: Float, gpuMs: Float?) = _snapshot.update { it.copy(previewFps = fps, renderCpuMs = cpuMs, gpuMs = gpuMs) }
    fun onLutBake(ms: Long) = _snapshot.update { it.copy(lutBakeMs = ms) }
    fun onThermal(status: Int) = _snapshot.update { it.copy(thermalStatus = status) }
    fun onQualityLevel(level: String) = _snapshot.update { it.copy(qualityLevel = level) }

    fun onCapture(t: CaptureTiming) {
        synchronized(history) {
            history.addLast(t)
            while (history.size > 50) history.removeFirst()
        }
        val avg = synchronized(history) { history.map { it.totalMs }.average().toFloat() }
        _snapshot.update { it.copy(lastCapture = t, capturesMeasured = it.capturesMeasured + 1, avgCaptureTotalMs = avg) }
    }

    fun sampleMemory() {
        val rt = Runtime.getRuntime()
        _snapshot.update {
            it.copy(
                javaHeapMb = (rt.totalMemory() - rt.freeMemory()) / 1_048_576f,
                nativeHeapMb = android.os.Debug.getNativeHeapAllocatedSize() / 1_048_576f,
            )
        }
    }

    fun captureHistory(): List<CaptureTiming> = synchronized(history) { history.toList() }

    companion object {
        fun now() = SystemClock.elapsedRealtime()
    }
}
