package com.filmcraft.app.gallery

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.filmcraft.design.FcChip
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.Recipe
import com.filmcraft.storage.SettingsRepository
import com.filmcraft.storage.recipes.RecipeStore
import com.filmcraft.storage.sources.SourceInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

// ------------------------------------------------------------------------------------- grid

@HiltViewModel
class GalleryViewModel @Inject constructor(val repo: GalleryRepository) : ViewModel() {
    private val _items = MutableStateFlow<List<GalleryItem<Uri>>?>(null)
    val items: StateFlow<List<GalleryItem<Uri>>?> = _items.asStateFlow()
    fun refresh() = viewModelScope.launch { _items.value = runCatching { repo.items() }.getOrDefault(emptyList()) }
}

@Composable
fun GalleryScreen(vm: GalleryViewModel, onBack: () -> Unit, onOpen: (Uri) -> Unit) {
    val items by vm.items.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Text("Photos", style = FcType.Title, modifier = Modifier.weight(1f))
            items?.let { Text("${it.size}", style = FcType.Readout) }
        }
        val list = items
        when {
            list == null -> Text("Loading…", style = FcType.Caption, modifier = Modifier.padding(16.dp))
            list.isEmpty() -> Text("No FilmCraft photos yet.", style = FcType.Caption, modifier = Modifier.padding(16.dp))
            else -> LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(list, key = { it.key.toString() }) { item ->
                    val thumb by produceState<Bitmap?>(null, item.key) { value = vm.repo.thumbnail(item.key, 360) }
                    Box(Modifier.aspectRatio(1f).background(FcColors.Panel).clickable { onOpen(item.key) }) {
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        val tags = listOfNotNull(item.rerender?.let { "R$it" }, if (item.dng != null) "RAW" else null)
                        if (tags.isNotEmpty()) Text(
                            tags.joinToString(" "), style = FcType.ReadoutSmall,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------- detail

data class PhotoState(
    val item: GalleryItem<Uri>? = null,
    val after: Bitmap? = null,
    val before: Bitmap? = null,
    /** Where [before] came from: "source" (same development, no recipe) or "original" (camera image). */
    val beforeKind: String? = null,
    val info: PhotoInfo? = null,
    val source: SourceInfo? = null,
    val library: List<Recipe> = emptyList(),
    val rerendering: Boolean = false,
    val selected: Recipe? = null,
    val preview: Bitmap? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val deleted: Boolean = false,
)

@HiltViewModel
class PhotoViewModel @Inject constructor(
    private val repo: GalleryRepository,
    private val recipes: RecipeStore,
    private val settings: SettingsRepository,
    handle: SavedStateHandle,
) : ViewModel() {
    private val uri: Uri = Uri.parse(Uri.decode(handle.get<String>("uri")!!))
    private val _s = MutableStateFlow(PhotoState())
    val state: StateFlow<PhotoState> = _s.asStateFlow()
    private var sourcePreview: Bitmap? = null
    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            val item = repo.items().firstOrNull { it.key == uri }
            if (item == null) { _s.update { it.copy(message = "This photo no longer exists.", deleted = true) }; return@launch }
            val after = runCatching { repo.decode(uri, SCREEN_SIDE) }.getOrNull()
            val src = repo.source(item.baseName)
            val before = when {
                src != null -> runCatching { repo.decode(src.first, SCREEN_SIDE) }.getOrNull()?.let { it to "source" }
                item.original != null -> runCatching { repo.decode(item.original, SCREEN_SIDE) }.getOrNull()?.let { it to "original" }
                else -> null
            }
            sourcePreview = before?.takeIf { it.second == "source" }?.first
            withContext(Dispatchers.IO) { recipes.ensureLoaded() }
            _s.update {
                it.copy(item = item, after = after, before = before?.first, beforeKind = before?.second, info = repo.info(uri),
                    source = src?.second, library = recipes.all())
            }
        }
    }

    fun startRerender() {
        if (_s.value.source == null) {
            _s.update { it.copy(message = "No source was kept for this photo, so it cannot be re-rendered. Sources are kept for new photos (Settings → Gallery).") }
            return
        }
        _s.update { it.copy(rerendering = true) }
    }

    fun cancelRerender() = _s.update { it.copy(rerendering = false, selected = null, preview = null) }

    fun select(recipe: Recipe) {
        val src = sourcePreview ?: return
        val info = _s.value.source ?: return
        _s.update { it.copy(selected = recipe, busy = true) }
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            val bmp = runCatching { repo.render(src, info, recipe) }.getOrNull()
            _s.update { it.copy(preview = bmp, busy = false, message = if (bmp == null) "Preview failed" else null) }
        }
    }

    fun saveRerender() {
        val item = _s.value.item ?: return
        val recipe = _s.value.selected ?: return
        _s.update { it.copy(busy = true, message = "Rendering full resolution…") }
        viewModelScope.launch {
            val q = settings.settings.first().jpegQuality
            val result = runCatching { repo.saveRerender(item, recipe, q) }
            _s.update {
                it.copy(
                    busy = false, rerendering = result.isFailure && it.rerendering,
                    message = result.fold({ "Saved as a new photo with “${recipe.name}”. The original is unchanged." }, { e -> "Could not save: ${e.message}" }),
                )
            }
        }
    }

    fun deleteIntent() = repo.deleteRequest(listOfNotNull(_s.value.item?.key))
    fun onDeleted() = _s.update { it.copy(deleted = true) }

    companion object { const val SCREEN_SIDE = 2048 }
}

@Composable
fun PhotoScreen(vm: PhotoViewModel, onBack: () -> Unit, onAll: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val deleter = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) { vm.onDeleted(); onBack() }
    }
    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Column(Modifier.weight(1f)) {
                Text(s.info?.look ?: s.item?.name ?: "", style = FcType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                s.info?.let { i ->
                    Text(listOfNotNull(i.focal35, i.aperture, i.shutter, i.iso?.let { "ISO $it" }, i.pipeline?.let { if (it == "RAW") "RAW-developed" else null }).joinToString("  ·  "), style = FcType.Caption)
                }
            }
            Text("ALL", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable(onClick = onAll).padding(8.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val after = s.preview ?: s.after
            if (after != null) BeforeAfter(before = s.before, after = after)
            else Text(s.message ?: "Loading…", style = FcType.Caption)
        }
        if (s.before != null && !s.rerendering) {
            Text(
                "Drag to compare · left: ${if (s.beforeKind == "source") "before the recipe" else "camera original"} · right: ${if (s.preview != null) "new look" else "photo"}",
                style = FcType.Caption, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        s.message?.let { if (s.after != null) Text(it, style = FcType.Caption.copy(color = FcColors.Amber), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (s.rerendering) {
            Text("Capture settings (white balance, exposure, dynamic range) stay as shot; the look changes.", style = FcType.Caption, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                s.library.forEach { r -> FcChip(r.name.uppercase(), s.selected?.id == r.id, { vm.select(r) }) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("CANCEL", style = FcType.Label, modifier = Modifier.clickable { vm.cancelRerender() }.padding(8.dp))
                Spacer(Modifier.weight(1f))
                Text(
                    if (s.busy) "WORKING…" else "SAVE AS NEW PHOTO",
                    style = FcType.Label.copy(color = if (s.selected != null && !s.busy) FcColors.Amber else FcColors.Faint),
                    modifier = Modifier.clickable(enabled = s.selected != null && !s.busy) { vm.saveRerender() }.padding(8.dp),
                )
            }
        } else if (s.item != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Action("RE-RENDER") { vm.startRerender() }
                Action("SHARE") {
                    s.item?.let { item ->
                        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, item.key).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(Intent.createChooser(i, "Share photo"))
                    }
                }
                Action("OPEN") {
                    s.item?.let { item ->
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(item.key, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    }
                }
                Action("DELETE", FcColors.Signal) { deleter.launch(IntentSenderRequest.Builder(vm.deleteIntent()).build()) }
            }
        }
    }
}

@Composable
private fun Action(label: String, color: Color = FcColors.Amber, onClick: () -> Unit) =
    Text(label, style = FcType.Label.copy(color = color), modifier = Modifier.border(1.dp, FcColors.Line, RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp))

/** Wipe comparison: [before] on the left of a draggable divider, [after] on the right. */
@Composable
private fun BeforeAfter(before: Bitmap?, after: Bitmap) {
    var split by remember(before) { mutableFloatStateOf(if (before != null) 0.5f else 0f) }
    val aspect = after.width.toFloat() / after.height
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val fitsWidth = maxWidth / aspect <= maxHeight
        val w = if (fitsWidth) maxWidth else maxHeight * aspect
        val h = if (fitsWidth) maxWidth / aspect else maxHeight
        Box(
            Modifier.size(w, h).clipToBounds().pointerInput(before) {
                if (before != null) detectHorizontalDragGestures { change, drag -> change.consume(); split = (split + drag / size.width).coerceIn(0f, 1f) }
            },
        ) {
            val afterImg = remember(after) { after.asImageBitmap() }
            Image(afterImg, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (before != null) {
                val beforeImg = remember(before) { before.asImageBitmap() }
                Image(
                    beforeImg, null,
                    Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * split) { this@drawWithContent.drawContent() } },
                    contentScale = ContentScale.Fit,
                )
                Canvas(Modifier.fillMaxSize()) {
                    val x = size.width * split
                    drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                    drawCircle(Color.White, 10.dp.toPx(), Offset(x, size.height / 2))
                }
            }
        }
    }
}
