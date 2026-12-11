package com.filmcraft.app.recipes

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcSectionHeader
import com.filmcraft.design.FcType
import com.filmcraft.recipe.Recipe

/**
 * "How it was made": shown when a sample user recipe is chosen. The sample photograph in the
 * recipe (hold to see the original), the community recipe it started from, and each setting with
 * its value and the reason for it.
 */
@Composable
fun SampleRecipeDialog(recipe: Recipe, onDismiss: () -> Unit, onEditCopy: () -> Unit) {
    val vm: SampleRecipeViewModel = hiltViewModel()
    val preview by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(recipe.id) { vm.prepare(recipe) }
    val note = SampleNotes.of(recipe.id) ?: return
    val steps = remember(recipe) { SampleNotes.steps(recipe) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 32.dp).widthIn(max = 520.dp).fillMaxWidth()
                .clip(RoundedCornerShape(26.dp)).background(FcColors.Ink).border(1.dp, FcColors.Line, RoundedCornerShape(26.dp)),
        ) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("SAMPLE RECIPE", style = FcType.Mono.copy(color = FcColors.Muted))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(5.dp).background(FcColors.Amber, CircleShape))
                    Spacer(Modifier.weight(1f))
                    Text("✕", style = FcType.Mono.copy(color = FcColors.Muted), modifier = Modifier.clickable(onClick = onDismiss).padding(6.dp)
                        .semantics { contentDescription = "Close" })
                }
                Spacer(Modifier.height(10.dp))
                Text(recipe.name, style = FcType.Title)
                Spacer(Modifier.height(4.dp))
                Text(recipe.description, style = FcType.Caption)
                Spacer(Modifier.height(16.dp))
                Compare(preview, recipe)
                FcSectionHeader("HOW IT WAS MADE")
                Text(
                    "Started from “${note.original}”, a film recipe published on ${SampleNotes.SOURCE}, and rebuilt with Noira's own controls.",
                    style = FcType.Body,
                )
                Spacer(Modifier.height(8.dp))
                steps.forEachIndexed { i, s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text("%02d".format(i + 1), style = FcType.Mono.copy(color = FcColors.Faint), modifier = Modifier.width(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.label.uppercase(), style = FcType.Mono.copy(color = FcColors.Muted))
                            Spacer(Modifier.height(3.dp))
                            Text(s.value, style = FcType.Readout)
                            Spacer(Modifier.height(3.dp))
                            Text(s.why, style = FcType.Caption)
                        }
                    }
                    if (i < steps.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 34.dp).height(1.dp).background(FcColors.Line))
                }
                note.leftOut?.let {
                    FcSectionHeader("NOT INCLUDED")
                    Text(it, style = FcType.Caption)
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PillButton("Edit a copy", filled = false, onClick = onEditCopy, modifier = Modifier.weight(1f))
                PillButton("Shoot with it", filled = true, onClick = onDismiss, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The sample photograph in the recipe; press and hold to see the unprocessed original. */
@Composable
private fun Compare(preview: SamplePreview, recipe: Recipe) {
    var holding by remember { mutableStateOf(false) }
    val shown = if (holding) preview.original[recipe.id] else preview.rendered[recipe.id]
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(photoAspect(preview, recipe)).heightIn(max = 320.dp).clip(RoundedCornerShape(14.dp)).background(FcColors.Panel)
                .pointerInput(Unit) { detectTapGestures(onPress = { holding = true; tryAwaitRelease(); holding = false }) }
                .semantics { contentDescription = "Sample photograph in ${recipe.name}. Press and hold to see the original." },
        ) {
            Crossfade(shown, animationSpec = tween(220), label = "compare") { bmp ->
                if (bmp != null) Image(remember(bmp) { bmp.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Text(
                if (holding) "ORIGINAL" else recipe.name.uppercase(),
                style = FcType.Mono.copy(color = Color.White),
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text("HOLD TO COMPARE", style = FcType.Mono.copy(color = FcColors.Faint))
    }
}

@Composable
private fun PillButton(text: String, filled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(50))
            .background(if (filled) FcColors.Paper else Color.Transparent)
            .border(1.dp, if (filled) FcColors.Paper else FcColors.Line, RoundedCornerShape(50))
            .clickable(onClick = onClick).semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = FcType.Body.copy(color = if (filled) FcColors.Ink else FcColors.Paper)) }
}

/** The photograph's own shape (portraits stay upright), clamped so the sheet stays usable. */
private fun photoAspect(preview: SamplePreview, recipe: Recipe): Float =
    (preview.original[recipe.id] ?: preview.rendered[recipe.id])?.let { it.width.toFloat() / it.height }?.coerceIn(0.8f, 1.6f) ?: (4f / 3f)
