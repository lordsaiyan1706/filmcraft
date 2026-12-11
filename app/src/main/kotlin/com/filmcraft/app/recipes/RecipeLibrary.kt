package com.filmcraft.app.recipes

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.app.camera.CameraViewModel
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCategory
import com.filmcraft.recipe.RecipeCodec
import com.filmcraft.recipe.RecipeOps
import com.filmcraft.recipe.RecipeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Groups the library for display: favourites, user recipes (the user's own, then the sample user
 * recipes that ship with the app), then built-ins by category.
 */
object RecipeSections {
    const val USER = "User recipes"

    fun of(library: List<Recipe>): List<Pair<String, List<Recipe>>> {
        val out = ArrayList<Pair<String, List<Recipe>>>()
        library.filter { it.favorite }.takeIf { it.isNotEmpty() }?.let { out += "Favourites" to it }
        val mine = library.filter { it.source != RecipeSource.BUILT_IN }
        val samples = library.filter { it.source == RecipeSource.BUILT_IN && BuiltInRecipes.isSample(it.id) }
        (mine + samples).takeIf { it.isNotEmpty() }?.let { out += USER to it }
        val builtIns = library.filter { it.source == RecipeSource.BUILT_IN && !BuiltInRecipes.isSample(it.id) }.groupBy { it.category }
        RecipeCategory.entries.forEach { c -> builtIns[c]?.let { out += c.label to it } }
        return out
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecipeRow(
    r: Recipe,
    selected: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .background(if (selected) FcColors.Line else Color.Transparent)
            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.name, style = FcType.Body.copy(color = if (selected) FcColors.Amber else FcColors.Paper), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val profile = FilmProfiles.byId(r.film.profileId)?.displayName ?: r.film.profileId
            Text(
                (if (BuiltInRecipes.isSample(r.id)) "Sample · " else "") +
                    "$profile · ${r.dynamicRange.label}" + (if (r.source == RecipeSource.IMPORTED) " · imported" else "") +
                    (if (r.description.isNotBlank()) " — ${r.description}" else ""),
                style = FcType.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            if (r.favorite) "★" else "☆", style = FcType.Title.copy(color = if (r.favorite) FcColors.Amber else FcColors.Faint),
            modifier = Modifier.clickable(onClick = onFavorite).padding(horizontal = 10.dp, vertical = 4.dp),
        )
        trailing?.invoke()
    }
}

@Composable
fun RecipeLibraryScreen(vm: CameraViewModel, onBack: () -> Unit, onEdit: (String) -> Unit, onGuide: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<Recipe?>(null) }
    var deleting by remember { mutableStateOf<Recipe?>(null) }
    var sample by remember { mutableStateOf<Recipe?>(null) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) { readText(context, uri) }
            message = if (text == null) "Could not read the file (too large or unreadable)." else importMessage(vm, text)
        }
    }
    val qrImport = rememberQrImport(
        onRecipeText = { json -> scope.launch { message = importMessage(vm, json) } },
        onMessage = { message = it },
    )
    var importMenu by remember { mutableStateOf(false) }
    var sharingQr by remember { mutableStateOf<Recipe?>(null) }

    Column(Modifier.fillMaxSize().background(FcColors.Ink).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("‹", style = FcType.Title, modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp))
            Text("Recipes", style = FcType.Title, modifier = Modifier.weight(1f))
            Text("GUIDE", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable(onClick = onGuide).padding(8.dp))
            Box {
                Text("IMPORT", style = FcType.Label.copy(color = FcColors.Amber), modifier = Modifier.clickable { importMenu = true }.padding(8.dp))
                DropdownMenu(expanded = importMenu, onDismissRequest = { importMenu = false }) {
                    DropdownMenuItem(text = { Text("Scan QR code") }, onClick = { importMenu = false; qrImport.scan() })
                    DropdownMenuItem(text = { Text("QR code from a picture") }, onClick = { importMenu = false; qrImport.fromPhoto() })
                    DropdownMenuItem(text = { Text("Recipe file") }, onClick = {
                        importMenu = false; importer.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*"))
                    })
                }
            }
            val mine = ui.library.filter { RecipeOps.isEditable(it) }
            if (mine.isNotEmpty()) Text("EXPORT ALL", style = FcType.Label.copy(color = FcColors.Amber),
                modifier = Modifier.clickable { share(context, vm.exportRecipes(mine.map { it.id }), "filmcraft-recipes") }.padding(8.dp))
        }
        message?.let { Text(it, style = FcType.Caption.copy(color = FcColors.Amber), modifier = Modifier.padding(horizontal = 16.dp)) }
        val sections = remember(ui.library) { RecipeSections.of(ui.library) }
        LazyColumn(Modifier.fillMaxWidth()) {
            sections.forEach { (title, list) ->
                item(key = "h_$title") { Text(title.uppercase(), style = FcType.Label, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp)) }
                items(list, key = { "${title}_${it.id}" }) { r ->
                    var menu by remember { mutableStateOf(false) }
                    RecipeRow(
                        r, selected = r.id == ui.recipe?.id,
                        onClick = { vm.selectRecipe(r.id); if (BuiltInRecipes.isSample(r.id)) sample = r }, onFavorite = { vm.toggleFavorite(r.id) },
                        onLongClick = { menu = true },
                        trailing = {
                            Box {
                                Text("⋮", style = FcType.Title, modifier = Modifier.clickable { menu = true }.padding(horizontal = 10.dp))
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    val editable = RecipeOps.isEditable(r)
                                    DropdownMenuItem(text = { Text(if (editable) "Edit" else "Edit a copy") }, onClick = { menu = false; onEdit(r.id) })
                                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; vm.duplicateRecipe(r.id) })
                                    if (editable) DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = r })
                                    DropdownMenuItem(text = { Text("Share as QR code") }, onClick = { menu = false; sharingQr = r })
                                    DropdownMenuItem(text = { Text("Share as file") }, onClick = {
                                        menu = false; share(context, vm.exportRecipes(listOf(r.id)), r.name)
                                    })
                                    if (editable) DropdownMenuItem(text = { Text("Delete", color = FcColors.Signal) }, onClick = { menu = false; deleting = r })
                                }
                            }
                        },
                    )
                }
            }
            item { Spacer(Modifier.padding(24.dp)) }
        }
    }

    sharingQr?.let { r -> RecipeQrDialog(r, onDismiss = { sharingQr = null }) }
    sample?.let { r -> SampleRecipeDialog(r, onDismiss = { sample = null }, onEditCopy = { sample = null; onEdit(r.id) }) }
    renaming?.let { r ->
        var name by remember(r.id) { mutableStateOf(r.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename recipe") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.renameRecipe(r.id, name); renaming = null }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${r.name}”?") },
            text = { Text("Photos already taken keep their look. This cannot be undone unless you exported the recipe.") },
            confirmButton = { TextButton(onClick = { vm.deleteRecipe(r.id); deleting = null }) { Text("Delete", color = FcColors.Signal) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Imports recipe-file text and describes the result for the library's message line. */
suspend fun importMessage(vm: CameraViewModel, text: String): String {
    val r = vm.importRecipes(text)
    return when {
        r.error != null -> "Import failed: ${r.error}"
        else -> "Imported " + (r.imported.singleOrNull()?.let { "“${it.name}”" } ?: "${r.imported.size} recipes") +
            if (r.warnings.isNotEmpty()) " (${r.warnings.size} adjusted: ${r.warnings.first()})" else ""
    }
}

private const val MAX_IMPORT_BYTES = 1_000_000

private fun readText(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readBytesUpTo(MAX_IMPORT_BYTES + 1)
        if (bytes.size > MAX_IMPORT_BYTES) null else String(bytes, Charsets.UTF_8)
    }
}.getOrNull()

/** Reads at most [limit] bytes (InputStream.readNBytes needs Android 13). */
private fun java.io.InputStream.readBytesUpTo(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private fun share(context: Context, text: String, name: String) {
    val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "recipe" }
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val f = File(dir, "$safe.${RecipeCodec.FILE_EXTENSION}").apply { writeText(text) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    val i = Intent(Intent.ACTION_SEND).setType(RecipeCodec.MIME_TYPE).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(i, "Share recipe"))
}
