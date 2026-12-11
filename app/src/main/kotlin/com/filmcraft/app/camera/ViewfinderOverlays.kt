package com.filmcraft.app.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.filmcraft.camera.perf.PerfSnapshot
import com.filmcraft.camera.perf.BenchmarkResult
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.gpu.Histogram
import com.filmcraft.storage.GridMode

@Composable
fun GridOverlay(mode: GridMode, modifier: Modifier = Modifier) {
    if (mode == GridMode.OFF) return
    Canvas(modifier) {
        val c = Color.White.copy(alpha = 0.32f)
        val w = size.width; val h = size.height
        fun v(x: Float) = drawLine(c, Offset(x, 0f), Offset(x, h), 1f)
        fun hz(y: Float) = drawLine(c, Offset(0f, y), Offset(w, y), 1f)
        when (mode) {
            GridMode.THIRDS -> { v(w / 3); v(2 * w / 3); hz(h / 3); hz(2 * h / 3) }
            GridMode.GOLDEN -> { val p = 0.382f; v(w * p); v(w * (1 - p)); hz(h * p); hz(h * (1 - p)) }
            GridMode.CROSSHAIR -> {
                val cx = w / 2; val cy = h / 2; val l = 18.dp.toPx()
                drawLine(c, Offset(cx - l, cy), Offset(cx + l, cy), 1.5f)
                drawLine(c, Offset(cx, cy - l), Offset(cx, cy + l), 1.5f)
            }
            GridMode.OFF -> Unit
        }
    }
}

/** Focus reticle drawn at a normalised point. Colour reflects the reported AF state, not a guess. */
@Composable
fun FocusReticle(x: Float, y: Float, afState: String, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val color = when (afState) {
            "FOCUSED_LOCKED", "PASSIVE_FOCUSED" -> FcColors.Ok
            "NOT_FOCUSED_LOCKED", "PASSIVE_UNFOCUSED" -> FcColors.Signal
            else -> FcColors.Paper
        }
        val s = 64.dp.toPx()
        val tl = Offset(x * size.width - s / 2, y * size.height - s / 2)
        val k = s * 0.22f
        val p = Path().apply {
            // corner brackets
            moveTo(tl.x, tl.y + k); lineTo(tl.x, tl.y); lineTo(tl.x + k, tl.y)
            moveTo(tl.x + s - k, tl.y); lineTo(tl.x + s, tl.y); lineTo(tl.x + s, tl.y + k)
            moveTo(tl.x + s, tl.y + s - k); lineTo(tl.x + s, tl.y + s); lineTo(tl.x + s - k, tl.y + s)
            moveTo(tl.x + k, tl.y + s); lineTo(tl.x, tl.y + s); lineTo(tl.x, tl.y + s - k)
        }
        drawPath(p, color, style = Stroke(width = 1.5.dp.toPx()))
    }
}

/** Histogram of the rendered (recipe-applied) preview, with clipping indicators. */
@Composable
fun HistogramView(h: Histogram, modifier: Modifier = Modifier) {
    Box(modifier.size(112.dp, 56.dp).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).padding(6.dp)) {
        Canvas(Modifier.size(100.dp, 44.dp)) {
            val max = (h.luma.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            val bw = size.width / h.luma.size
            val path = Path().apply {
                moveTo(0f, size.height)
                h.luma.forEachIndexed { i, v ->
                    val y = size.height * (1f - (kotlin.math.sqrt(v / max)))
                    lineTo(i * bw, y); lineTo((i + 1) * bw, y)
                }
                lineTo(size.width, size.height); close()
            }
            drawPath(path, FcColors.Paper.copy(alpha = 0.75f))
            if (h.highlightClip > 0.005f) drawRect(FcColors.Signal, Offset(size.width - 3.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
            if (h.shadowClip > 0.005f) drawRect(Color(0xFF4F7BD9), Offset.Zero, Size(3.dp.toPx(), size.height))
        }
    }
}

/** Measured numbers only. Values that cannot be measured on this device are shown as "n/a". */
@Composable
fun PerfOverlay(
    p: PerfSnapshot,
    modifier: Modifier = Modifier,
    benchmarkRemaining: Int = 0,
    lastBenchmark: BenchmarkResult? = null,
    onMeasure: (() -> Unit)? = null,
) {
    Column(modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(8.dp)) {
        val s = FcType.ReadoutSmall
        Text("camera ${"%.1f".format(p.cameraFps)} fps  preview ${"%.1f".format(p.previewFps)} fps", style = s)
        Text("render cpu ${"%.2f".format(p.renderCpuMs)} ms  gpu ${p.gpuMs?.let { "%.2f ms".format(it) } ?: "n/a"}", style = s)
        Text("lut bake ${p.lutBakeMs?.let { "$it ms" } ?: "-"}  thermal ${p.thermalStatus}  q ${p.qualityLevel}", style = s)
        p.lastCapture?.let {
            Text("shot ${it.width}x${it.height}: acq ${it.acquisitionMs} proc ${it.processingMs} save ${it.encodeAndSaveMs} = ${it.totalMs} ms", style = s)
        }
        if (p.capturesMeasured > 0) Text("avg capture ${"%.0f".format(p.avgCaptureTotalMs)} ms over ${p.capturesMeasured}", style = s)
        Text("heap java ${"%.0f".format(p.javaHeapMb)} MB native ${"%.0f".format(p.nativeHeapMb)} MB", style = s)
        lastBenchmark?.let { b ->
            Text(
                "${b.label}: preview avg ${"%.1f".format(b.previewFpsAvg)} / p5 ${"%.1f".format(b.previewFpsP5)} fps " +
                    if (b.sustained) "(sustained)" else "(NOT sustained)",
                style = s.copy(color = if (b.sustained) FcColors.Ok else FcColors.Signal),
            )
        }
        if (onMeasure != null) {
            Text(
                if (benchmarkRemaining > 0) "MEASURING… ${benchmarkRemaining}s" else "MEASURE 10 s",
                style = FcType.Label.copy(color = FcColors.Amber),
                modifier = Modifier.padding(top = 4.dp).clickable(enabled = benchmarkRemaining == 0, onClick = onMeasure),
            )
        }
    }
}
