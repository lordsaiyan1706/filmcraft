package com.filmcraft.app.validation

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.filmcraft.camera.perf.PerformanceMonitor
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.engine.validation.CheckResult
import com.filmcraft.engine.validation.CheckStatus
import com.filmcraft.gpu.StillRenderer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

data class ValidationState(
    val running: Boolean = false,
    val step: String = "",
    val results: List<CheckResult> = emptyList(),
    val finishedAt: Long? = null,
)

@HiltViewModel
class ValidationViewModel @Inject constructor(
    private val context: Context,
    still: StillRenderer,
    perf: PerformanceMonitor,
    captureLog: CaptureLog,
) : ViewModel() {
    private val selfTest = SelfTest(context, still, perf, captureLog)
    private val _state = MutableStateFlow(ValidationState())
    val state: StateFlow<ValidationState> = _state.asStateFlow()

    fun run() {
        if (_state.value.running) return
        _state.value = ValidationState(running = true, step = "starting")
        viewModelScope.launch {
            val results = selfTest.runAll { step -> _state.value = _state.value.copy(step = step) }
            _state.value = ValidationState(running = false, results = results, finishedAt = System.currentTimeMillis())
        }
    }

    fun share(ctx: Context) {
        val s = _state.value
        if (s.results.isEmpty()) return
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                File(dir, "filmcraft-validation-${Build.MODEL.replace(' ', '_')}.json").apply { writeText(reportJson(s).toString(2)) }
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            val i = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "Share validation report"))
        }
    }

    companion object {
        fun reportJson(s: ValidationState): JSONObject = JSONObject().apply {
            put("format", "filmcraft.validation")
            put("version", 1)
            put("device", SelfTest.deviceSummary())
            put("finishedAt", s.finishedAt)
            put("checks", JSONArray().apply {
                s.results.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id); put("title", r.title); put("status", r.status.name); put("detail", r.detail)
                        if (r.metrics.isNotEmpty()) put("metrics", JSONObject().apply { r.metrics.forEach { (k, v) -> put(k, v) } })
                    })
                }
            })
        }
    }
}

@Composable
fun ValidationScreen(vm: ValidationViewModel, onBack: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Text("Validation", style = FcType.Title, modifier = Modifier.weight(1f))
            if (s.results.isNotEmpty() && !s.running) {
                Text("SHARE", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable { vm.share(context) }.padding(8.dp))
            }
        }
        Text(
            "Checks this phone's GPU output against the reference engine, rotation handling, the last DNG saved, and measured " +
                "preview frame rates. Take a RAW photo and run MEASURE in the performance overlay first for a complete report.",
            style = FcType.Caption, modifier = Modifier.padding(vertical = 8.dp),
        )
        Text(
            when {
                s.running -> "RUNNING: ${s.step}…"
                s.results.isEmpty() -> "RUN SELF-TEST"
                else -> "RUN AGAIN"
            },
            style = FcType.Label.copy(color = if (s.running) FcColors.Muted else FcColors.Amber),
            modifier = Modifier.clickable(enabled = !s.running) { vm.run() }.padding(vertical = 10.dp),
        )
        if (s.results.isNotEmpty()) {
            val counts = s.results.groupingBy { it.status }.eachCount()
            Text(CheckStatus.entries.filter { counts[it] != null }.joinToString("  ") { "${it.name} ${counts[it]}" }, style = FcType.Readout)
        }
        LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(s.results, key = { it.id }) { r ->
                Row {
                    Text(
                        r.status.name, style = FcType.ReadoutSmall.copy(color = statusColor(r.status)),
                        modifier = Modifier.width(64.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = FcType.Body)
                        Text(r.detail, style = FcType.Caption)
                    }
                }
            }
        }
    }
}

private fun statusColor(s: CheckStatus) = when (s) {
    CheckStatus.PASS -> FcColors.Ok
    CheckStatus.FAIL -> FcColors.Signal
    CheckStatus.WARN -> FcColors.Amber
    CheckStatus.INFO -> FcColors.Paper
    CheckStatus.SKIPPED -> FcColors.Faint
}
