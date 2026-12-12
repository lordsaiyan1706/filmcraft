package com.filmcraft.app.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private data class PageCopy(val label: String, val headline: String, val body: String)

private val PAGES = listOf(
    PageCopy("01", "Photography,\nyour way.", ""),
    PageCopy("02", "Every frame has\na character.", ""),
    PageCopy("03", "Make it yours.\nShare it.", ""),
    PageCopy("04", "More than\na filter.", ""),
    PageCopy("05", "Your perspective.\nYour camera.", ""),
)

private const val PAGE_COUNT = 5
private val PAGE_SPEC = tween<Float>(durationMillis = 520, easing = FastOutSlowInEasing)

/**
 * First-launch introduction. Five pages in a horizontal pager with swipe, Back/Next, Skip and a
 * progress indicator that tracks the finger. Pages 1–4 are paper-white editorial spreads; the
 * background deepens to the camera's ink on the last page so "Open Camera" hands over to the
 * viewfinder without a flash of colour.
 */
@Composable
fun OnboardingScreen(vm: OnboardingViewModel, onFinished: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState { PAGE_COUNT }
    val scope = rememberCoroutineScope()
    val position = pager.currentPage + pager.currentPageOffsetFraction
    val tone = OnbTone.at(((position - (PAGE_COUNT - 2)).coerceIn(0f, 1f)))
    var finishing by remember { mutableStateOf(false) }

    fun go(page: Int) = scope.launch { pager.animateScrollToPage(page, animationSpec = PAGE_SPEC) }
    fun finish() {
        if (finishing) return
        finishing = true
        scope.launch { vm.complete(); onFinished() }
    }
    BackHandler(enabled = pager.currentPage > 0) { go(pager.currentPage - 1) }

    // First-launch title sequence over the introduction; it fades out to reveal page 1.
    val animate = bootIntroEnabled()
    val seen by vm.introSeen.collectAsStateWithLifecycle()
    // Until settings load, show the stage's black (never a flash of page 1).
    val loaded = seen ?: run { Box(Modifier.fillMaxSize().background(Color.Black)); return }
    var introDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(loaded) }
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().background(tone.bg)) {
            val compact = maxHeight < 720.dp
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TopBar(tone, showSkip = position < PAGE_COUNT - 1.5f, onSkip = ::finish)
                HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
                    val offset = position - page
                    Page(page, offset, pager, state, tone, compact)
                }
                BottomBar(
                    tone, position, page = pager.currentPage,
                    onBack = { go(pager.currentPage - 1) }, onNext = { go(pager.currentPage + 1) }, onFinish = ::finish,
                )
            }
        }
        if (!introDone) BootIntro(
            onGetStarted = { vm.markIntroSeen(); introDone = true },
            onSkip = { finish() },
            onWelcomeShown = vm::markIntroSeen,
            onCameraComplete = vm::cameraComplete,
            animate = animate,
        )
    }
}

@Composable
private fun TopBar(tone: OnbTone, showSkip: Boolean, onSkip: () -> Unit) {
    val skipAlpha by animateFloatAsState(if (showSkip) 1f else 0f, tween(250), label = "skip")
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("NOIRA", style = OnbType.Label.copy(color = tone.fg, letterSpacing = OnbType.Label.letterSpacing * 1.6f))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(5.dp).background(OnbColors.Accent, RoundedCornerShape(50)))
        Spacer(Modifier.weight(1f))
        Text(
            "Skip", style = OnbType.Small.copy(color = tone.grey),
            modifier = Modifier.graphicsLayer { alpha = skipAlpha }
                .then(if (showSkip) Modifier.clickable(onClick = onSkip) else Modifier)
                .padding(8.dp)
                .semantics { contentDescription = "Skip introduction" },
        )
    }
}

@Composable
private fun BottomBar(tone: OnbTone, position: Float, page: Int, onBack: () -> Unit, onNext: () -> Unit, onFinish: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 12.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column {
            OnbProgress(PAGE_COUNT, position, tone)
            Spacer(Modifier.height(10.dp))
            Text("%02d / %02d".format(page + 1, PAGE_COUNT), style = OnbType.Label.copy(color = tone.grey))
        }
        Spacer(Modifier.weight(1f))
        val mode = when (page) { 0 -> 0; PAGE_COUNT - 1 -> 2; else -> 1 }
        Crossfade(mode, animationSpec = tween(260), label = "controls") { m ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                when (m) {
                    // Get Started lives on the title sequence's welcome screen; page 1 just moves on.
                    0 -> OnbArrowButton(true, onNext, tone, "Next")
                    1 -> {
                        OnbArrowButton(false, onBack, tone, "Back")
                        OnbArrowButton(true, onNext, tone, "Next")
                    }
                    else -> {
                        OnbArrowButton(false, onBack, tone, "Back")
                        OnbPill("Open Camera", onFinish, container = tone.fg, content = tone.bg)
                    }
                }
            }
        }
    }
}

/** One page: visual on top, text below; both drift and fade with the swipe at different rates. */
@Composable
private fun Page(page: Int, offset: Float, pager: PagerState, state: OnboardingState, tone: OnbTone, compact: Boolean) {
    val copy = PAGES[page]
    val px = with(LocalDensity.current) { 1.dp.toPx() }
    val settled = pager.settledPage == page
    // Clip each page so its drifting visual never shows on a neighbouring page.
    Column(Modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 4.dp)
                .graphicsLayer {
                    // The visual lags the swipe a little (parallax): it moves away from the screen edge it
                    // is leaving or arriving from, never into the neighbouring page.
                    translationX = offset * size.width * 0.18f * PARALLAX_SIGN
                    val s = 1f - 0.04f * abs(offset).coerceAtMost(1f)
                    scaleX = s; scaleY = s
                    alpha = 1f - 0.5f * abs(offset).coerceAtMost(1f)
                },
            contentAlignment = Alignment.Center,
        ) {
            when (page) {
                0 -> WelcomeVisual(state, offset, tone)
                1 -> FilmVisual(state, settled, tone)
                2 -> RecipeVisual(settled, tone)
                3 -> CompareVisual(state, settled, tone)
                else -> ReadyVisual(settled, tone)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = if (compact) 20.dp else 32.dp, bottom = 8.dp)
                .graphicsLayer {
                    translationX = offset * 56f * px
                    alpha = (1f - 1.6f * abs(offset)).coerceIn(0f, 1f)
                },
        ) {
            Text(copy.label, style = OnbType.Label.copy(color = tone.grey))
            Spacer(Modifier.height(14.dp))
            Text(
                copy.headline, style = (if (compact) OnbType.DisplayCompact else OnbType.Display).copy(color = tone.fg),
                modifier = Modifier.semantics { heading() },
            )
            if (copy.body.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(copy.body, style = OnbType.Body.copy(color = tone.grey), maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ------------------------------------------------------------------------------------- page 1

@Composable
private fun WelcomeVisual(state: OnboardingState, offset: Float, tone: OnbTone) {
    // Several bundled photographs rotate, each in its own look; otherwise the one photo in the first look.
    val heroes = state.heroes
    var index by remember { mutableStateOf(0) }
    LaunchedEffect(heroes.size) {
        if (heroes.size < 2) return@LaunchedEffect
        while (true) { kotlinx.coroutines.delay(HERO_INTERVAL_MS); index = (index + 1) % heroes.size }
    }
    val hero = heroes.getOrNull(index % maxOf(1, heroes.size))
    val photo = hero?.image ?: state.looks.firstOrNull()?.image ?: state.source
    val lookName = hero?.lookName ?: state.looks.first().recipe.name
    if (photo != null) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                // The unprocessed photo appears first and dissolves into the rendered look; then the
                // rotation cross-fades between photographs.
                Crossfade(photo, animationSpec = tween(900), label = "hero") { bmp ->
                    OnbPhoto(
                        bmp,
                        if (state.sourceIsUsersPhoto) "Your photograph in the $lookName recipe" else "Photograph in the $lookName recipe",
                        Modifier.fillMaxSize().graphicsLayer {
                            // Inner parallax: the photo slides inside its frame.
                            translationX = offset * size.width * 0.08f
                            scaleX = 1.06f; scaleY = 1.06f
                        },
                    )
                }
                FrameMarks(Modifier.fillMaxSize().padding(14.dp))
            }
            Spacer(Modifier.height(10.dp))
            Crossfade(lookName, animationSpec = tween(600), label = "heroName") { n ->
                Text(n.uppercase(), style = OnbType.Label.copy(color = tone.grey))
            }
        }
    } else {
        LensComposition(offset, tone, Modifier.fillMaxSize())
    }
}

private const val HERO_INTERVAL_MS = 3600L

/** Viewfinder corner marks over a photograph. */
@Composable
private fun FrameMarks(modifier: Modifier) {
    Canvas(modifier) {
        val l = 18.dp.toPx(); val sw = 1.2.dp.toPx(); val c = Color.White.copy(alpha = 0.75f)
        val w = size.width; val h = size.height
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(c, Offset(x, y), Offset(x + dx * l, y), sw); drawLine(c, Offset(x, y), Offset(x, y + dy * l), sw)
        }
        corner(0f, 0f, 1f, 1f); corner(w, 0f, -1f, 1f); corner(0f, h, 1f, -1f); corner(w, h, -1f, -1f)
    }
}

/** Drawn camera composition (no photograph available): lens rings, iris and focus scale. */
@Composable
private fun LensComposition(offset: Float, tone: OnbTone, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "Drawing of a lens with an aperture iris" }) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = minOf(size.width, size.height) * 0.42f
        val hair = 1.dp.toPx()
        drawCircle(tone.fg, r, c, style = Stroke(hair * 1.4f))
        drawCircle(tone.hair, r * 0.86f, c, style = Stroke(hair))
        // Focus scale ticks on the outer ring, rotating with the swipe.
        rotate(offset * -40f, c) {
            for (i in 0 until 72) {
                val a = i * PI / 36
                val long = i % 6 == 0
                val r0 = r * (if (long) 0.90f else 0.93f)
                drawLine(if (long) tone.fg else tone.grey, Offset(c.x + cos(a).toFloat() * r0, c.y + sin(a).toFloat() * r0),
                    Offset(c.x + cos(a).toFloat() * r * 0.97f, c.y + sin(a).toFloat() * r * 0.97f), hair)
            }
        }
        // Six-blade iris, slightly turning.
        val ir = r * 0.62f
        val turn = 0.35 + offset * 0.6
        for (i in 0 until 6) {
            val a0 = i * PI / 3 + turn
            val p = Path().apply {
                moveTo(c.x + cos(a0).toFloat() * ir, c.y + sin(a0).toFloat() * ir)
                lineTo(c.x + cos(a0 + PI / 3).toFloat() * ir, c.y + sin(a0 + PI / 3).toFloat() * ir)
                lineTo(c.x + cos(a0 + PI / 3 + 0.9).toFloat() * ir * 0.42f, c.y + sin(a0 + PI / 3 + 0.9).toFloat() * ir * 0.42f)
            }
            drawPath(p, tone.fg, style = Stroke(hair))
        }
        drawCircle(OnbColors.Accent, 3.dp.toPx(), Offset(c.x, c.y - r - 10.dp.toPx()))
    }
}

// ------------------------------------------------------------------------------------- page 2

@Composable
private fun FilmVisual(state: OnboardingState, active: Boolean, tone: OnbTone) {
    var selected by remember { mutableIntStateOf(0) }
    var userPicked by remember { mutableStateOf(false) }
    LaunchedEffect(active, userPicked) {
        while (active && !userPicked) { delay(2600); selected = (selected + 1) % state.looks.size }
    }
    val hasPhoto = state.source != null
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Crossfade(selected, animationSpec = tween(700), label = "look") { i ->
                val look = state.looks[i]
                val img = look.image
                if (img != null) OnbPhoto(img, "Photograph in the ${look.recipe.name} recipe (${OnboardingContent.profileName(look.recipe)})", Modifier.fillMaxSize())
                else if (hasPhoto) Box(Modifier.fillMaxSize().background(tone.hair)) // rendering
                else OnbSwatches(look.swatches, "Colour chart rendered with the ${look.recipe.name} recipe", Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.looks.forEachIndexed { i, look ->
                val on = i == selected
                Column(Modifier.weight(1f).clickable { selected = i; userPicked = true }.semantics { contentDescription = "Show ${look.recipe.name}" }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.8f)) {
                        val img = look.image
                        if (img != null) OnbPhoto(img, look.recipe.name, Modifier.fillMaxSize())
                        else OnbSwatches(look.swatches, look.recipe.name, Modifier.fillMaxSize(), gap = 1.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) OnbColors.Accent else Color.Transparent))
                    Spacer(Modifier.height(4.dp))
                    androidx.compose.foundation.text.BasicText(
                        look.recipe.name.uppercase(),
                        style = OnbType.Label.copy(color = if (on) tone.fg else tone.grey, letterSpacing = OnbType.Label.letterSpacing * 0.4f),
                        maxLines = 1,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = OnbType.Label.fontSize * 0.8f),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------- page 3

@Composable
private fun RecipeVisual(active: Boolean, tone: OnbTone) {
    val recipe = OnboardingContent.featured
    val rows = remember { OnboardingContent.rows(recipe) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalArrangement = Arrangement.Center) {
        Text(recipe.name, style = OnbType.Display.copy(color = tone.fg, fontSize = OnbType.Display.fontSize * 0.75f, lineHeight = OnbType.Display.lineHeight * 0.75f))
        Spacer(Modifier.height(18.dp))
        rows.forEachIndexed { i, row ->
            val target = if (active) 1f else 0f
            val progress by animateFloatAsState(target, tween(durationMillis = 800, delayMillis = 120 + i * 70, easing = FastOutSlowInEasing), label = "row$i")
            Column(Modifier.fillMaxWidth().padding(vertical = 7.dp).semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, style = OnbType.Small.copy(color = tone.grey))
                    Spacer(Modifier.weight(1f))
                    Text(row.value, style = OnbType.Value.copy(color = tone.fg))
                }
                if (row.bar != null) {
                    Spacer(Modifier.height(6.dp))
                    Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                        val y = size.height / 2
                        drawLine(tone.hair, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        val v = row.bar * progress
                        if (row.bipolar) {
                            val mid = size.width / 2
                            drawLine(tone.grey, Offset(mid, 0f), Offset(mid, size.height), 1.dp.toPx())
                            drawLine(tone.fg, Offset(mid, y), Offset(mid + v * mid, y), 2.dp.toPx())
                        } else {
                            drawLine(tone.fg, Offset(0f, y), Offset(v * size.width, y), 2.dp.toPx())
                        }
                    }
                }
            }
        }
        // This recipe's real QR code: scanning it in Noira adds the recipe.
        Spacer(Modifier.height(16.dp))
        val qr = remember { com.filmcraft.app.recipes.QrCodes.render(com.filmcraft.recipe.RecipeQr.encode(recipe), 360) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                remember(qr) { qr.asImageBitmap() }, "QR code of the ${recipe.name} recipe",
                Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text("SHARE BY QR CODE", style = OnbType.Label.copy(color = tone.fg))
                Spacer(Modifier.height(4.dp))
                Text("SCAN ONE TO IMPORT", style = OnbType.Label.copy(color = tone.grey))
            }
        }
    }
}

// ------------------------------------------------------------------------------------- page 4

@Composable
private fun CompareVisual(state: OnboardingState, active: Boolean, tone: OnbTone) {
    val split = remember { Animatable(0.5f) }
    var dragged by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active && !dragged) {
            split.snapTo(0.92f)
            split.animateTo(0.18f, tween(1300, easing = FastOutSlowInEasing))
            split.animateTo(0.5f, tween(900, easing = FastOutSlowInEasing))
        }
    }
    val scope = rememberCoroutineScope()
    val after = state.looks.firstOrNull()
    val photoBefore = state.source
    val photoAfter = after?.image
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dx ->
                        change.consume(); dragged = true
                        scope.launch { split.snapTo((split.value + dx / size.width).coerceIn(0f, 1f)) }
                    }
                }
                .semantics { contentDescription = "Before and after comparison. Drag to compare." },
        ) {
            val afterContent: @Composable (Modifier) -> Unit = { m ->
                if (photoBefore != null && photoAfter != null) OnbPhoto(photoAfter, "After: ${after.recipe.name}", m)
                else if (after != null) OnbSwatches(after.swatches, "After: colour chart in ${after.recipe.name}", m)
            }
            val beforeContent: @Composable (Modifier) -> Unit = { m ->
                if (photoBefore != null && photoAfter != null) OnbPhoto(photoBefore, "Before: the camera image", m)
                else OnbSwatches(state.standardSwatches, "Before: colour chart, neutral rendering", m)
            }
            afterContent(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * split.value) { this@drawWithContent.drawContent() } }) {
                beforeContent(Modifier.fillMaxSize())
            }
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width * split.value
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                drawCircle(Color.White, 5.dp.toPx(), Offset(x, size.height / 2))
            }
            Text("BEFORE", style = OnbType.Label.copy(color = Color.White), modifier = Modifier.align(Alignment.TopStart).padding(12.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            Text("AFTER", style = OnbType.Label.copy(color = Color.White), modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(2.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

// ------------------------------------------------------------------------------------- page 5

@Composable
private fun ReadyVisual(active: Boolean, tone: OnbTone) {
    val open by animateFloatAsState(if (active) 1f else 0f, tween(1400, easing = FastOutSlowInEasing), label = "iris")
    Canvas(Modifier.fillMaxSize(0.7f).aspectRatio(1f).semantics { contentDescription = "An aperture opening" }) {
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2
        val hair = 1.dp.toPx()
        drawCircle(tone.fg, r, c, style = Stroke(hair * 1.4f))
        drawCircle(tone.hair, r * 0.9f, c, style = Stroke(hair))
        // Iris opens as the page arrives: blade tips move outwards.
        val inner = r * (0.12f + 0.5f * open)
        for (i in 0 until 6) {
            val a0 = i * PI / 3 + 0.4 + open * 0.5
            val p = Path().apply {
                moveTo(c.x + cos(a0).toFloat() * r * 0.9f, c.y + sin(a0).toFloat() * r * 0.9f)
                lineTo(c.x + cos(a0 + 1.3).toFloat() * inner, c.y + sin(a0 + 1.3).toFloat() * inner)
            }
            drawPath(p, tone.fg, style = Stroke(hair))
        }
        drawCircle(OnbColors.Accent, 3.dp.toPx(), Offset(c.x, c.y - r - 12.dp.toPx()))
    }
}

/**
 * In the pager, the page to the right of the current one has offset -1 (position - page). A negative
 * translation would slide its visual left, into view; the visual has to move the other way.
 */
private const val PARALLAX_SIGN = -1f
