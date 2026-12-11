package com.filmcraft.app.guide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.filmcraft.app.onboarding.OnbArrowButton
import com.filmcraft.app.onboarding.OnbColors
import com.filmcraft.app.onboarding.OnbPhoto
import com.filmcraft.app.onboarding.OnbPill
import com.filmcraft.app.onboarding.OnbProgress
import com.filmcraft.app.onboarding.OnbSwatches
import com.filmcraft.app.onboarding.OnbTone
import com.filmcraft.app.onboarding.OnbType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private val PAGE_SPEC = tween<Float>(durationMillis = 520, easing = FastOutSlowInEasing)
private const val CYCLE_MS = 2400L

/**
 * Recipe guide, in the introduction's design: one page per group of settings, each showing the
 * bundled photograph rendered by the engine at a few values of that setting. Ends by creating a
 * recipe on the live viewfinder.
 */
@Composable
fun RecipeGuideScreen(vm: RecipeGuideViewModel, onClose: () -> Unit, onCreate: () -> Unit, onBrowse: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pages = RecipeGuideContent.pages
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val position = pager.currentPage + pager.currentPageOffsetFraction
    val tone = OnbTone.at(0f)

    LaunchedEffect(Unit) { vm.markSeen() }
    LaunchedEffect(pager.currentPage) { vm.onPage(pager.currentPage) }
    fun go(page: Int) = scope.launch { pager.animateScrollToPage(page, animationSpec = PAGE_SPEC) }
    BackHandler(enabled = pager.currentPage > 0) { go(pager.currentPage - 1) }

    BoxWithConstraints(Modifier.fillMaxSize().background(tone.bg)) {
        val compact = maxHeight < 720.dp
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("RECIPE GUIDE", style = OnbType.Label.copy(color = tone.fg, letterSpacing = OnbType.Label.letterSpacing * 1.4f))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(5.dp).background(OnbColors.Accent, RoundedCornerShape(50)))
                Spacer(Modifier.weight(1f))
                Text("Close", style = OnbType.Small.copy(color = tone.grey), modifier = Modifier.clickable(onClick = onClose).padding(8.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { p ->
                GuidePage(p, position - p, pager.settledPage == p, state, vm, tone, compact, onBrowse)
            }
            Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 12.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    OnbProgress(pages.size, position, tone)
                    Spacer(Modifier.height(10.dp))
                    Text("%02d / %02d".format(pager.currentPage + 1, pages.size), style = OnbType.Label.copy(color = tone.grey))
                }
                Spacer(Modifier.weight(1f))
                val last = pager.currentPage == pages.size - 1
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (pager.currentPage > 0) OnbArrowButton(false, { go(pager.currentPage - 1) }, tone, "Back")
                    Crossfade(last, animationSpec = tween(260), label = "cta") { l ->
                        if (l) OnbPill("Create a recipe", onCreate, container = tone.fg, content = tone.bg)
                        else OnbArrowButton(true, { go(pager.currentPage + 1) }, tone, "Next")
                    }
                }
            }
        }
    }
}

@Composable
private fun GuidePage(
    p: Int, offset: Float, settled: Boolean, state: RecipeGuideState, vm: RecipeGuideViewModel,
    tone: OnbTone, compact: Boolean, onBrowse: () -> Unit,
) {
    val page = RecipeGuideContent.pages[p]
    Column(Modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 4.dp)
                .graphicsLayer {
                    translationX = -offset * size.width * 0.18f
                    alpha = 1f - 0.5f * abs(offset).coerceAtMost(1f)
                },
        ) {
            when (page.kind) {
                RecipeGuideContent.Kind.PHOTO, RecipeGuideContent.Kind.ZOOM -> Examples(p, page, settled, state, vm, tone)
                RecipeGuideContent.Kind.RANGE -> RangeDiagram(tone, Modifier.fillMaxSize())
                RecipeGuideContent.Kind.CREATE -> CreateVisual(state, vm, tone, onBrowse)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = if (compact) 16.dp else 24.dp, bottom = 4.dp)
                .graphicsLayer { translationX = offset * 56.dp.toPx(); alpha = (1f - 1.6f * abs(offset)).coerceIn(0f, 1f) },
        ) {
            Text(page.label, style = OnbType.Label.copy(color = tone.grey))
            Spacer(Modifier.height(10.dp))
            Text(
                page.title, style = (if (compact) OnbType.DisplayCompact else OnbType.Display).copy(color = tone.fg),
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(10.dp))
            Text(page.text, style = OnbType.Body.copy(color = tone.grey), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The photograph at each example value; cycles on its own until the user picks one. */
@Composable
private fun Examples(p: Int, page: RecipeGuideContent.Page, settled: Boolean, state: RecipeGuideState, vm: RecipeGuideViewModel, tone: OnbTone) {
    var selected by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(false) }
    LaunchedEffect(settled, picked) {
        if (!settled || picked) return@LaunchedEffect
        while (true) { delay(CYCLE_MS); selected = (selected + 1) % page.examples.size }
    }
    val zoom = page.kind == RecipeGuideContent.Kind.ZOOM
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(tone.hair)) {
            Crossfade(selected, animationSpec = tween(500), label = "example") { i ->
                val img = state.images[RecipeGuideViewModel.key(p, i)]
                val name = page.examples[i].label
                when {
                    img != null -> OnbPhoto(
                        img, "Example: ${page.title.replace('\n', ' ')} $name",
                        // Grain is a fine texture: show a close crop so it reads at phone size.
                        Modifier.fillMaxSize().graphicsLayer { if (zoom) { scaleX = 2.6f; scaleY = 2.6f } },
                    )
                    state.noPhoto -> OnbSwatches(remember(p, i) { vm.swatches(p, i) }, "Colour chart: $name", Modifier.fillMaxSize().padding(8.dp))
                    else -> Box(Modifier.fillMaxSize())
                }
            }
            if (zoom) Text("CROP", style = OnbType.Label.copy(color = Color.White.copy(alpha = 0.8f)), modifier = Modifier.align(Alignment.TopStart).padding(12.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            page.examples.forEachIndexed { i, ex ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clickable { selected = i; picked = true }
                        .semantics { contentDescription = "Show ${ex.label}" },
                ) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) OnbColors.Accent else tone.hair))
                    Spacer(Modifier.height(6.dp))
                    androidx.compose.foundation.text.BasicText(
                        ex.label.uppercase(),
                        style = OnbType.Label.copy(color = if (on) tone.fg else tone.grey, letterSpacing = OnbType.Label.letterSpacing * 0.4f),
                        maxLines = 1,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                            minFontSize = androidx.compose.ui.unit.TextUnit(7f, androidx.compose.ui.unit.TextUnitType.Sp),
                            maxFontSize = OnbType.Label.fontSize,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Dynamic range as a drawing: the same bright scene, from shadow to sun, and where each setting
 * starts to clip (one more stop of headroom per step).
 */
@Composable
private fun RangeDiagram(tone: OnbTone, modifier: Modifier) {
    val ranges = RecipeGuideContent.ranges
    Column(modifier.semantics { contentDescription = "DR100, DR200 and DR400: each step keeps one more stop of highlights before they turn white" }, verticalArrangement = Arrangement.Center) {
        Text("SHADOW", style = OnbType.Label.copy(color = tone.grey))
        Spacer(Modifier.height(6.dp))
        ranges.forEach { (label, stops) ->
            Column(Modifier.padding(vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = OnbType.Value.copy(color = tone.fg), modifier = Modifier.weight(1f))
                    Text(if (stops == 0) "BASE" else "+$stops STOP${if (stops > 1) "S" else ""}", style = OnbType.Label.copy(color = tone.grey))
                }
                Spacer(Modifier.height(8.dp))
                Canvas(Modifier.fillMaxWidth().height(34.dp)) {
                    // The scene spans 0..1 of the width; the sensor clips at `clip`, beyond which all is white.
                    val clip = (0.62f + 0.13f * stops).coerceAtMost(0.98f)
                    val r = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                    drawRoundRect(Color.White, size = size, cornerRadius = r)
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(Color(0xFF151515), Color(0xFF8A847A), Color(0xFFF4F1EA)), endX = size.width * clip),
                        size = Size(size.width * clip, size.height), cornerRadius = r,
                    )
                    val x = size.width * clip
                    drawLine(OnbColors.Accent, Offset(x, -4f), Offset(x, size.height + 4f), 2.dp.toPx())
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row {
            Spacer(Modifier.weight(1f))
            Text("SUN", style = OnbType.Label.copy(color = tone.grey))
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 14.dp, height = 2.dp).background(OnbColors.Accent))
            Spacer(Modifier.width(8.dp))
            Text("WHERE HIGHLIGHTS TURN WHITE", style = OnbType.Label.copy(color = tone.grey))
        }
    }
}

/** Last page: the four looks from the first page as a grid, and a way into the library. */
@Composable
private fun CreateVisual(state: RecipeGuideState, vm: RecipeGuideViewModel, tone: OnbTone, onBrowse: () -> Unit) {
    val first = RecipeGuideContent.pages.first()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in 0 until 2) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (col in 0 until 2) {
                        val i = row * 2 + col
                        Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(4.dp)).background(tone.hair)) {
                            val ex = first.examples.getOrNull(i)
                            val img = state.images[RecipeGuideViewModel.key(0, i)]
                            when {
                                ex == null -> Unit
                                img != null -> OnbPhoto(img, ex.label, Modifier.fillMaxSize())
                                state.noPhoto -> OnbSwatches(remember(i) { vm.swatches(0, i) }, ex.label, Modifier.fillMaxSize().padding(6.dp), gap = 1.dp)
                            }
                            if (ex != null) Text(
                                ex.label.uppercase(), style = OnbType.Label.copy(color = Color.White),
                                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onBrowse).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Browse all recipes", style = OnbType.Body.copy(color = tone.fg), modifier = Modifier.weight(1f))
            Text("→", style = OnbType.Value.copy(color = tone.grey))
        }
    }
}
