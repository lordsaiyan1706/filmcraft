package com.filmcraft.app.audit

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.camera.capabilities.CameraCapabilityRepository
import com.filmcraft.camera.capabilities.CapabilityReport
import com.filmcraft.camera.capabilities.DeviceInfo
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class AuditViewModel @Inject constructor(private val repo: CameraCapabilityRepository) : ViewModel() {
    private val _report = MutableStateFlow<Pair<CapabilityReport, String>?>(null)
    val report: StateFlow<Pair<CapabilityReport, String>?> = _report

    init {
        viewModelScope.launch {
            val r = repo.report(deviceInfo())
            val json = withContext(Dispatchers.Default) { CameraCapabilityRepository.reportJson.encodeToString(CapabilityReport.serializer(), r) }
            _report.value = r to json
        }
    }

    private fun deviceInfo() = DeviceInfo(
        manufacturer = Build.MANUFACTURER, model = Build.MODEL, device = Build.DEVICE, sdkInt = Build.VERSION.SDK_INT,
        release = Build.VERSION.RELEASE, socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE, securityPatch = Build.VERSION.SECURITY_PATCH,
    )
}

@Composable
fun AuditScreen(vm: AuditViewModel, onBack: () -> Unit) {
    val state by vm.report.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Text("Capability report", style = FcType.Title, modifier = Modifier.weight(1f))
            if (state != null) Text("SHARE", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable { share(context, state!!.second) }.padding(8.dp))
        }
        val s = state
        if (s == null) {
            Text("Reading camera characteristics…", style = FcType.Caption, modifier = Modifier.padding(top = 16.dp))
            return@Column
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
            s.first.notes.forEach { Text("• $it", style = FcType.Caption.copy(color = FcColors.Paper), modifier = Modifier.padding(vertical = 3.dp)) }
            Text("RAW JSON", style = FcType.Label, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
            Text(s.second, style = FcType.ReadoutSmall, modifier = Modifier.horizontalScroll(rememberScrollState()))
        }
    }
}

private fun share(context: Context, json: String) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val f = File(dir, "filmcraft-capabilities-${Build.MODEL.replace(' ', '_')}.json")
    f.writeText(json)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val i = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(i, "Share capability report"))
}
