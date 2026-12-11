package com.filmcraft.app.camera

import android.content.Intent
import android.view.OrientationEventListener
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.camera.controls.ExposureMode
import com.filmcraft.camera.controls.ExposureScales
import com.filmcraft.camera.controls.FlashMode
import com.filmcraft.camera.controls.FocusMode
import com.filmcraft.camera.session.SessionState
import com.filmcraft.camera.session.LensCheck
import com.filmcraft.design.FcChip
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.design.LensSelector
import com.filmcraft.design.Readout
import com.filmcraft.design.RulerDial
import com.filmcraft.design.ShutterButton
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCategory
import com.filmcraft.app.recipes.RecipeEditorPanel
import com.filmcraft.app.recipes.RecipeRow
import com.filmcraft.app.recipes.RecipeSections
import androidx.activity.compose.BackHandler
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(vm: CameraViewModel, onOpenSettings: () -> Unit, onOpenLibrary: () -> Unit, onOpenGallery: (android.net.Uri?) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val vf by vm.viewfinder.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showRecipes by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> vm.onResume()
                Lifecycle.Event.ON_PAUSE -> vm.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vm.onResume()
        onDispose { lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) {
        val l = object : OrientationEventListener(context) {
            override fun onOrientationChanged(o: Int) { if (o != ORIENTATION_UNKNOWN) vm.onDeviceOrientation(o) }
        }
        l.enable()
        onDispose { l.disable() }
    }

    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding()) {
        TopInfoBar(ui, vf, onRecipe = { showRecipes = true }, onSettings = onOpenSettings)
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Viewfinder(vm, ui, vf)
        }
        val draft = ui.editing
        if (draft != null) {
            BackHandler { vm.discardDraft() }
            RecipeEditorPanel(
                draft = draft, dirty = ui.editingDirty, warnings = ui.warnings,
                onChange = vm::updateDraft, onSave = vm::saveDraft, onCancel = vm::discardDraft, onCompare = vm::setCompare,
            )
        } else {
            ControlDeck(vm, ui, vf, onGallery = { onOpenGallery(ui.lastPhotoUri) }, onRecipe = { showRecipes = true })
        }
    }
    if (showRecipes) RecipeSheet(
        library = ui.library, active = ui.recipe,
        onSelect = { vm.selectRecipe(it.id); showRecipes = false },
        onEdit = { vm.startEditing(it.id); showRecipes = false },
        onNew = { vm.newRecipe(); showRecipes = false },
        onFavorite = { vm.toggleFavorite(it.id) },
        onManage = { showRecipes = false; onOpenLibrary() },
        onDismiss = { showRecipes = false },
    )
}

@Composable
private fun TopInfoBar(ui: CameraUiState, vf: ViewfinderInfo, onRecipe: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(enabled = ui.editing == null, onClick = onRecipe)) {
            Text((ui.activeLook?.name ?: "—") + if (ui.editing != null) "  ✎" else "", style = FcType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val r = ui.activeLook
            val wb = ui.wbPlan
            val wbText = when {
                wb == null -> ""
                wb.halKelvin != null -> "${wb.halKelvin!!.roundToInt()}K"
                wb.engineCorrection != null -> "${wb.engineCorrection!!.targetKelvin.roundToInt()}K*"
                else -> wb.halAwb.name
            }
            Text(
                listOfNotNull(
                    r?.film?.profileId?.let { FilmProfiles.byId(it)?.displayName },
                    r?.dynamicRange?.label?.let { lbl -> if ((ui.plan?.appliedDrStops ?: 0) < (r.dynamicRange.stops)) "$lbl (limited)" else lbl },
                    wbText.ifEmpty { null },
                ).joinToString("  ·  "),
                style = FcType.Caption,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${ui.remainingShots}", style = FcType.Readout)
            Text(if (ui.settings.rawEnabled && ui.rawAvailable) "JPEG+RAW" else "JPEG", style = FcType.Label)
            if (ui.settings.rawProcessing && ui.rawAvailable && ui.rawDevelopmentAvailable) Text("RAW DEV β", style = FcType.Label.copy(color = FcColors.Amber))
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(36.dp).border(1.dp, FcColors.Line, CircleShape).clickable(onClick = onSettings), contentAlignment = Alignment.Center) {
            Text("⋯", style = FcType.Readout)
        }
    }
}

@Composable
private fun Viewfinder(vm: CameraViewModel, ui: CameraUiState, vf: ViewfinderInfo) {
    // Fit the preview inside the space left by the bars: full width when it fits, otherwise full
    // height (never overflow, which would cover the top bar and hide part of the frame).
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val aspect = ui.previewAspect.coerceIn(0.3f, 3f)
        val fitsWidth = maxWidth / aspect <= maxHeight
        val vfWidth = if (fitsWidth) maxWidth else maxHeight * aspect
        val vfHeight = if (fitsWidth) maxWidth / aspect else maxHeight
        Box(
            Modifier.size(vfWidth, vfHeight)
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { o -> vm.onTapToFocus(o.x / size.width, o.y / size.height) },
                        onLongPress = { vm.resetFocus() },
                    )
                }
                .pointerInput(Unit) {
                    // Vertical drag = exposure compensation (auto mode), ~1 EV per 25% of height.
                    detectDragGestures { change, drag ->
                        change.consume()
                        if (abs(drag.y) > abs(drag.x)) vm.adjustExposure(-drag.y / size.height * 4f)
                    }
                },
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) = Unit
                            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = vm.onViewfinderSurface(h.surface, w, hh)
                            override fun surfaceDestroyed(h: SurfaceHolder) = vm.onViewfinderSurface(null, 0, 0)
                        })
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            GridOverlay(ui.settings.grid, Modifier.fillMaxSize())
            // Shutter blackout: instant black, then open again over ~160 ms, like a shutter cycling.
            val blackout = remember { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(Unit) {
                vm.shutterEvents.collect {
                    blackout.snapTo(1f)
                    blackout.animateTo(0f, androidx.compose.animation.core.tween(160, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
                }
            }
            if (blackout.value > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = blackout.value)))
            val focus = ui.controls.focus
            if (focus is FocusMode.Locked && focus.point != null) {
                FocusReticle(focus.point!!.x, focus.point!!.y, vf.live.afState, Modifier.fillMaxSize())
            }
            if (ui.settings.histogram) vf.histogram?.let { HistogramView(it, Modifier.align(Alignment.TopEnd).padding(8.dp)) }
            if (ui.settings.perfOverlay) {
                val remaining by vm.benchmarkRemaining.collectAsStateWithLifecycle()
                val results by vm.benchmarks.collectAsStateWithLifecycle()
                PerfOverlay(
                    vf.perf, Modifier.align(Alignment.TopStart).padding(8.dp),
                    benchmarkRemaining = remaining, lastBenchmark = results.lastOrNull(), onMeasure = { vm.startBenchmark() },
                )
            }
            if (ui.manualParam != null && ui.module != null) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))) { ManualDial(vm, ui) }
            } else {
                StatusBadges(ui, vf, Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
            when (val s = ui.session) {
                is SessionState.Error -> Text(s.message, style = FcType.Body, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                is SessionState.Opening, SessionState.Closed -> if (!ui.lookReady) Text("…", style = FcType.Readout, modifier = Modifier.align(Alignment.Center))
                else -> Unit
            }
        }
    }
}

@Composable
private fun StatusBadges(ui: CameraUiState, vf: ViewfinderInfo, modifier: Modifier) {
    val badges = buildList {
        if (ui.compare) add("BEFORE (NO RECIPE)")
        if (ui.night) add(ui.nightProgress?.let { "NIGHT · HOLD STILL ${it}%" } ?: "NIGHT")
        if (ui.controls.aeLock) add("AE-L")
        if (ui.controls.awbLock) add("AWB-L")
        if (ui.processing > 0) add("SAVING ${ui.processing}")
        if (vf.live.flashRequired && ui.controls.flash == FlashMode.OFF) add("LOW LIGHT")
        if (ui.wbPlan?.approximate == true) add("WB≈")
        when (val lc = ui.lensCheck) {
            is LensCheck.Substituted -> add("${ui.activeLens?.label}× = CROP OF ${ui.lenses.firstOrNull { it.sensorId == lc.activeSensorId }?.label ?: "?"}× SENSOR")
            LensCheck.Checking -> add("LENS…")
            else -> Unit
        }
        addAll(ui.warnings.take(2))
    }
    Column(modifier) {
        ui.message?.let { Text(it, style = FcType.Caption.copy(color = FcColors.Amber), maxLines = 2) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            badges.forEach {
                Text(it, style = FcType.ReadoutSmall, modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
            }
        }
    }
}

@Composable
private fun ControlDeck(vm: CameraViewModel, ui: CameraUiState, vf: ViewfinderInfo, onGallery: () -> Unit, onRecipe: () -> Unit) {
    val module = ui.module
    val manual = ui.controls.exposureMode == ExposureMode.MANUAL
    val c = ui.controls
    Column(Modifier.fillMaxWidth().background(FcColors.Body).padding(top = 8.dp, bottom = 12.dp)) {
        // Readouts: in AUTO they show what the camera measured; in MANUAL what the user set.
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val iso = if (manual) c.iso else vf.live.iso?.let { it * (1 shl (ui.plan?.appliedDrStops ?: 0)) }
            val shutter = if (manual) c.exposureTimeNs else vf.live.exposureTimeNs
            Readout("ISO", iso?.toString() ?: "—", highlight = ui.manualParam == ManualParam.ISO,
                onClick = if (manual) ({ vm.selectManualParam(ManualParam.ISO) }) else null)
            Readout("SHUTTER", shutter?.let { ExposureScales.formatShutter(it) } ?: "—", highlight = ui.manualParam == ManualParam.SHUTTER,
                onClick = if (manual) ({ vm.selectManualParam(ManualParam.SHUTTER) }) else null)
            Readout("EV", ExposureScales.formatEv(c.evCompensation), highlight = ui.manualParam == ManualParam.EV,
                onClick = if (!manual && module?.evCompensationRange != null) ({ vm.selectManualParam(ManualParam.EV) }) else null)
            Readout("ƒ", vf.live.aperture?.let { "%.1f".format(it) } ?: "—")
            Readout("FOCUS", (c.focus as? FocusMode.Manual)?.let { ExposureScales.formatFocus(it.diopters) } ?: "AF",
                highlight = ui.manualParam == ManualParam.FOCUS,
                onClick = if (module?.supportsManualFocus == true) ({ vm.selectManualParam(ManualParam.FOCUS) }) else null)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (ui.nightAvailable || ui.night) FcChip("NIGHT", ui.night, vm::toggleNight)
            FcChip("AUTO", !manual, { vm.setExposureMode(ExposureMode.AUTO) })
            FcChip("MANUAL", manual, { vm.setExposureMode(ExposureMode.MANUAL) }, enabled = module?.supportsManualSensor == true && !ui.night)
            FcChip("FLASH ${c.flash.label.uppercase()}", c.flash != FlashMode.OFF, vm::cycleFlash, enabled = module?.flashAvailable == true && !ui.night)
            FcChip(c.metering.label.uppercase(), c.metering != com.filmcraft.camera.controls.Metering.MULTI, vm::cycleMetering, enabled = !manual)
            FcChip("AE-L", c.aeLock, { vm.updateControls { it.copy(aeLock = !it.aeLock) } }, enabled = !manual && module?.aeLockAvailable == true)
            FcChip("AWB-L", c.awbLock, { vm.updateControls { it.copy(awbLock = !it.awbLock) } }, enabled = module?.awbLockAvailable == true)
            FcChip(
                "HDR ${ui.settings.hdrMode}", ui.settings.hdrMode != "OFF",
                { vm.updateSettings { it.copy(hdrMode = when (it.hdrMode) { "OFF" -> "AUTO"; "AUTO" -> "ON"; else -> "OFF" }) } },
                enabled = ui.rawDevelopmentAvailable && c.flash == FlashMode.OFF && !ui.night,
            )
            FcChip("RAW", ui.settings.rawEnabled && ui.rawAvailable, { vm.updateSettings { it.copy(rawEnabled = !it.rawEnabled) } }, enabled = ui.rawAvailable)
        }
        if (ui.lenses.size > 1) {
            LensSelector(ui.lenses.map { it.label }, ui.lenses.indexOfFirst { it.key == ui.activeLens?.key }, vm::selectLens,
                Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).border(1.dp, FcColors.Line, RoundedCornerShape(8.dp)).clickable(onClick = onGallery),
                contentAlignment = Alignment.Center,
            ) { Text(if (ui.lastPhotoUri != null) "VIEW" else "PHOTOS", style = FcType.Label) }
            Spacer(Modifier.weight(1f))
            ShutterButton(
                enabled = ui.session is SessionState.Active && ui.lookReady && !ui.capturing,
                busy = ui.capturing, onClick = vm::capture, onPress = vm::shutterPressed,
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(52.dp).border(1.dp, FcColors.Line, CircleShape).clickable(enabled = ui.hasFront, onClick = vm::switchFacing),
                contentAlignment = Alignment.Center,
            ) { Text(if (ui.hasFront) "⇄" else "", style = FcType.Readout) }
        }
    }
}

@Composable
private fun ManualDial(vm: CameraViewModel, ui: CameraUiState) {
    val module = ui.module ?: return
    val c = ui.controls
    Box(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 8.dp)) {
        when (ui.manualParam) {
            ManualParam.ISO -> {
                val values = remember(module.id) { ExposureScales.isoValues(module) }
                RulerDial(values, values.indexOf(ExposureScales.nearestIso(values, c.iso)), { it.toString() },
                    { i -> vm.updateControls { it.copy(iso = values[i]) } }, title = "ISO")
            }
            ManualParam.SHUTTER -> {
                val values = remember(module.id) { ExposureScales.shutterSpeeds(module) }
                RulerDial(values, values.indexOf(ExposureScales.nearest(values, c.exposureTimeNs)), ExposureScales::formatShutter,
                    { i -> vm.updateControls { it.copy(exposureTimeNs = values[i]) } }, title = "SHUTTER")
            }
            ManualParam.EV -> {
                val range = module.evCompensationRange ?: return@Box
                val step = module.evCompensationStep ?: return@Box
                val values = remember(module.id) { (range.lower..range.upper).map { it * step } }
                val idx = values.indexOfFirst { abs(it - c.evCompensation) < step / 2 }.coerceAtLeast(0)
                RulerDial(values, idx, ExposureScales::formatEv, { i -> vm.updateControls { it.copy(evCompensation = values[i]) } }, title = "EV")
            }
            ManualParam.FOCUS -> {
                val min = module.minFocusDistanceDiopters ?: return@Box
                val values = remember(module.id) { (0..60).map { min * it / 60f } }
                val cur = (c.focus as? FocusMode.Manual)?.diopters ?: (module.hyperfocalDistanceDiopters ?: 0f)
                val idx = values.indices.minByOrNull { abs(values[it] - cur) } ?: 0
                RulerDial(values, idx, ExposureScales::formatFocus, { i -> vm.updateControls { it.copy(focus = FocusMode.Manual(values[i])) } }, title = "FOCUS", majorEvery = 10)
            }
            null -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecipeSheet(
    library: List<Recipe>,
    active: Recipe?,
    onSelect: (Recipe) -> Unit,
    onEdit: (Recipe) -> Unit,
    onNew: () -> Unit,
    onFavorite: (Recipe) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = FcColors.Panel) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("+ NEW", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable(onClick = onNew).padding(vertical = 8.dp))
            active?.let { a -> Text("EDIT CURRENT", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable { onEdit(a) }.padding(vertical = 8.dp)) }
            Spacer(Modifier.weight(1f))
            Text("LIBRARY ›", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable(onClick = onManage).padding(vertical = 8.dp))
        }
        val sections = remember(library) { RecipeSections.of(library) }
        LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            sections.forEach { (title, list) ->
                item(key = "h_$title") { Text(title.uppercase(), style = FcType.Label, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp)) }
                items(list, key = { "${title}_${it.id}" }) { r ->
                    RecipeRow(r, selected = r.id == active?.id, onClick = { onSelect(r) }, onFavorite = { onFavorite(r) }, onLongClick = { onEdit(r) })
                }
            }
        }
    }
}
