package com.filmcraft.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.app.camera.CameraViewModel
import com.filmcraft.design.FcChip
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcSectionHeader
import com.filmcraft.design.FcSwitch
import com.filmcraft.design.FcType
import com.filmcraft.storage.GridMode

@Composable
fun SettingsScreen(vm: CameraViewModel, onBack: () -> Unit, onAudit: () -> Unit, onValidation: () -> Unit, onShowIntroduction: () -> Unit, onRecipeGuide: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s = ui.settings
    val supports60 = ui.module?.let { com.filmcraft.camera.controls.RequestPlanner.supports60Fps(it) } ?: false
    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Text("SETTINGS", style = FcType.Mono.copy(fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp), letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp)))
        }
        Section("VIEWFINDER")
        Text("Grid", style = FcType.Body)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            GridMode.entries.forEach { g -> FcChip(g.name, s.grid == g, { vm.updateSettings { it.copy(grid = g) } }) }
        }
        Toggle("Live histogram (of the processed image)", s.histogram) { v -> vm.updateSettings { it.copy(histogram = v) } }
        Toggle("Focus peaking", s.focusPeaking) { v -> vm.updateSettings { it.copy(focusPeaking = v) } }
        Toggle("Highlight zebra", s.zebra) { v -> vm.updateSettings { it.copy(zebra = v) } }
        Text("Preview frame rate", style = FcType.Body, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            FcChip("30", s.targetFps == 30, { vm.updateSettings { it.copy(targetFps = 30) } })
            FcChip("60", s.targetFps == 60, { vm.updateSettings { it.copy(targetFps = 60) } }, enabled = supports60)
        }
        Text(
            if (supports60) "60 fps is requested from the camera; the performance overlay shows the rate actually delivered."
            else "This camera does not advertise a 60 fps AE range at preview size.",
            style = FcType.Caption,
        )
        Section("CAPTURE")
        Toggle("Save RAW (DNG) alongside JPEG", s.rawEnabled, enabled = ui.rawAvailable) { v -> vm.updateSettings { it.copy(rawEnabled = v) } }
        Toggle("Wide colour (Display P3)", s.wideColor, enabled = ui.module?.colorSpaceProfiles?.contains("DISPLAY_P3") == true) { v ->
            vm.updateSettings { it.copy(wideColor = v) }
        }
        Text(
            "Captures and saves photos in Display P3, keeping saturated colours that sRGB clips. The JPEG carries a P3 " +
                "colour profile. The viewfinder shows sRGB, so colours beyond sRGB look clipped there but not in the photo." +
                if (s.wideColor && !ui.wideColorActive) " (Requested, but the current camera configuration uses sRGB.)" else "",
            style = FcType.Caption,
        )
        // Lenses reached through the main camera's zoom: the ones this setting can bind to their own sensor.
        val secondary = ui.lenses.filter {
            it.strategy == com.filmcraft.camera.capabilities.LensStrategy.LOGICAL_ZOOM && kotlin.math.abs(it.relativeZoom - 1f) > 0.05f
        }
        val names = secondary.joinToString(", ") { "${it.label}×" }
        Toggle("Force secondary lenses", s.forceLenses && secondary.isNotEmpty(), enabled = secondary.isNotEmpty()) { v -> vm.updateSettings { it.copy(forceLenses = v) } }
        Text(
            if (ui.lenses.isEmpty()) {
                "Open the camera once to check which lenses this phone can force."
            } else if (secondary.isEmpty()) {
                "Not available on this phone: its lenses are already separate cameras, or it has a single lens, so each lens always uses its own sensor."
            } else {
                "Available on this phone for $names. On: these lenses always use their own sensors, also with RAW. " +
                    "Off: the camera chooses the sensor (it may crop the main sensor instead, e.g. in low light or with RAW; " +
                    "a CROP badge shows when it does), and switching lenses is faster."
            },
            style = FcType.Caption,
        )
        Toggle("Develop photos from RAW (beta)", s.rawProcessing, enabled = ui.rawAvailable && ui.rawDevelopmentAvailable) { v ->
            vm.updateSettings { it.copy(rawProcessing = v) }
        }
        Text(
            "Photos are developed from the sensor's RAW data by NOIRA (demosaic, colour matrix, noise reduction, " +
                "tone) instead of the camera's processing, with brightness matched to the viewfinder. The viewfinder " +
                "still shows the camera's processing, so noise and detail can differ. With the option below on, the " +
                "camera-processed version (_isp) is saved too for comparison.",
            style = FcType.Caption,
        )
        Toggle("Also keep an unprocessed JPEG of each shot", s.keepOriginal) { v -> vm.updateSettings { it.copy(keepOriginal = v) } }
        Toggle("Mirror selfies", s.mirrorSelfies, enabled = ui.hasFront) { v -> vm.updateSettings { it.copy(mirrorSelfies = v) } }
        Text(
            if (!ui.hasFront) "This phone has no front camera."
            else "On: front-camera photos are saved mirrored, as the viewfinder shows them. Off: saved as others see you " +
                "(text reads correctly). RAW (DNG) files are never mirrored.",
            style = FcType.Caption,
        )
        Text("Aspect ratio", style = FcType.Body, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            com.filmcraft.app.camera.AspectCrop.RATIOS.forEach { r -> FcChip(r, s.aspectRatio == r, { vm.updateSettings { it.copy(aspectRatio = r) } }) }
        }
        Text(
            "4:3 is the sensor's full frame; other ratios crop the photo's centre (shown in the viewfinder). " +
                "RAW (DNG) files keep the full frame.",
            style = FcType.Caption,
        )
        Text("JPEG quality", style = FcType.Body, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf(85, 92, 95, 98).forEach { q -> FcChip("$q", s.jpegQuality == q, { vm.updateSettings { it.copy(jpegQuality = q) } }) }
        }
        Section("SHUTTER")
        Text("Shutter sound", style = FcType.Body)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("CLASSIC" to "CLASSIC", "SYSTEM" to "SYSTEM", "OFF" to "OFF").forEach { (v, l) ->
                FcChip(l, s.shutterSound == v, { vm.updateSettings { it.copy(shutterSound = v) } })
            }
        }
        Text(
            "Classic is NOIRA's own quiet leaf-shutter sound. Silent and vibrate mode mute it, except in regions " +
                "where a camera sound is required by law (then the system shutter sound always plays).",
            style = FcType.Caption,
        )
        Text("Volume buttons", style = FcType.Body, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("SHUTTER" to "SHUTTER", "VOLUME" to "VOLUME").forEach { (v, l) ->
                FcChip(l, s.volumeKeys == v, { vm.updateSettings { it.copy(volumeKeys = v) } })
            }
        }
        Text(
            "Shutter: either volume button takes a photo while the camera is open (in the recipe editor, a test shot). " +
                "Holding the button takes one photo. Volume: the buttons change the volume as usual.",
            style = FcType.Caption,
        )
        Toggle("Haptic feedback", s.shutterHaptics) { v -> vm.updateSettings { it.copy(shutterHaptics = v) } }
        Toggle("Shutter animation", s.shutterAnimation) { v -> vm.updateSettings { it.copy(shutterAnimation = v) } }
        Section("GALLERY")
        Text("Keep sources for re-rendering", style = FcType.Body)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("OFF" to 0, "1 GB" to 1024, "3 GB" to 3072).forEach { (l, mb) ->
                FcChip(l, s.sourceBudgetMb == mb, { vm.updateSettings { it.copy(sourceBudgetMb = mb) } })
            }
        }
        var used by remember { mutableStateOf<Long?>(null) }
        var refresh by remember { mutableStateOf(0) }
        LaunchedEffect(s.sourceBudgetMb, refresh) { used = vm.sourceUsageBytes() }
        Text(
            "An unprocessed copy of each new photo is kept privately by the app so it can be re-rendered with another " +
                "recipe later (oldest removed first). Used: ${used?.let { "%.0f MB".format(it / 1048576.0) } ?: "…"}",
            style = FcType.Caption,
        )
        Link("Clear kept sources") { vm.clearSources(); refresh++ }
        Section("DIAGNOSTICS")
        ui.device?.let { d ->
            Text(
                "This phone: ${d.tier.label} tier · ${"%.0f".format(d.totalRamMb / 1024.0)} GB RAM" +
                    (if (d.performanceClass > 0) " · performance class ${d.performanceClass}" else "") +
                    ". Stills are processed up to ${"%.1f".format(d.maxStillPixels / 1e6)} MP" +
                    if (d.hdrAllowed) "." else "; multi-frame HDR is off to save memory.",
                style = FcType.Caption, modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Toggle("Performance overlay (measured)", s.perfOverlay) { v -> vm.updateSettings { it.copy(perfOverlay = v) } }
        Link("Camera capability report", onAudit)
        Link("Validation self-test", onValidation)
        Section("ABOUT")
        Link("Recipe guide", onRecipeGuide)
        Link("Show introduction again", onShowIntroduction)
        Text("NOIRA colour is an original engine. Film looks are inspired approximations and are not affiliated with any film or camera manufacturer.", style = FcType.Caption, modifier = Modifier.padding(top = 24.dp))
    }
}

@Composable
private fun Section(title: String) = FcSectionHeader(title)

@Composable
private fun Toggle(label: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!value) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = FcType.Body.copy(color = if (enabled) FcColors.Paper else FcColors.Faint), modifier = Modifier.weight(1f).padding(end = 16.dp))
        FcSwitch(checked = value && enabled, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = FcType.Body, modifier = Modifier.weight(1f))
        Text("→", style = FcType.Mono.copy(color = FcColors.Muted))
    }
}
