package com.filmcraft.app.onboarding

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * First-launch title sequence: the app icon comes apart and is assembled into the rangefinder camera
 * it stands for, the wordmark appears, and the welcome screen takes over.
 *
 * Every part is its own layer (see [IntroLayers]): the icon's housing, trim, body and plate, and the
 * camera's top plate, chassis, bottom trim and lens. The lens mount, sensor, lens-ring highlights,
 * glass reflection, red indicator glow, light and shadows are drawn here. One clock drives all of
 * it: each property is a pure function of time ([IntroTimeline]), so frames are exact at any refresh
 * rate and the sequence can be shown at any moment (tests capture it frame by frame).
 */
object IntroTimeline {
    // Keyframes (ms), as specified.
    const val K1 = 0f; const val K2 = 500f; const val K3 = 1000f; const val K4 = 1600f
    const val K5 = 2300f; const val K6 = 3000f; const val K7 = 3800f; const val K8 = 4400f
    const val K9 = 5000f; const val END = 6000f

    /** Welcome content is fully in from here; the sequence is then complete. */
    const val WELCOME_IN = 5600f

    val Out: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)           // decelerate, cinematic
    val InOut: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
    /** Mechanical settle: a small overshoot (~3%) and back, no bounce. */
    val Settle: Easing = CubicBezierEasing(0.34f, 1.25f, 0.64f, 1f)

    fun p(t: Float, a: Float, b: Float, e: Easing = FastOutSlowInEasing) = e.transform(((t - a) / (b - a)).coerceIn(0f, 1f))
    fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
}

/** Whether the system allows animations (Accessibility › Remove animations turns them off). */
@Composable
fun bootIntroEnabled(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
}

private val Stage = Color(0xFF000000)
private val OffWhite = Color(0xFFEDEAE4)
private val Muted = Color(0xFF8E8A83)
private val Signal = Color(0xFFE3352B)

/**
 * The sequence and the welcome screen. [onGetStarted] continues to the introduction pages,
 * [onSkip] goes straight to the camera; [onWelcomeShown] fires once the welcome screen is up (the
 * caller persists that the sequence was seen). With [animate] false the welcome screen shows at once.
 * [timeMs], when given, fixes the clock (previews and tests).
 */
@Composable
fun BootIntro(
    onGetStarted: () -> Unit,
    onSkip: () -> Unit,
    onWelcomeShown: () -> Unit = {},
    /** The lens has locked and the camera is complete (the shutter click plays here). */
    onCameraComplete: () -> Unit = {},
    animate: Boolean = true,
    timeMs: Float? = null,
) {
    val clock = remember { Animatable(if (animate) 0f else IntroTimeline.END) }
    val shown by rememberUpdatedState(onWelcomeShown)
    val complete by rememberUpdatedState(onCameraComplete)
    val getStarted by rememberUpdatedState(onGetStarted)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Dark-to-light exit after Get Started: 0..1, a growing circle of the next page. */
    val exit = remember { Animatable(0f) }
    var exitOrigin by remember { androidx.compose.runtime.mutableStateOf<Offset?>(null) }
    var skipped by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(timeMs) {
        if (timeMs != null) return@LaunchedEffect
        if (clock.value < IntroTimeline.END) clock.animateTo(IntroTimeline.END, tween((IntroTimeline.END - clock.value).toInt(), easing = LinearEasing))
    }
    val t = timeMs ?: clock.value
    LaunchedEffect(t >= IntroTimeline.K9) { if (t >= IntroTimeline.K9) shown() }
    // The click, timed to the lens locking (not when the sequence was skipped past it).
    val locked = t >= IntroTimeline.K6 - 40f
    LaunchedEffect(locked) { if (locked && timeMs == null && !skipped) complete() }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            // Offscreen so the exit circle can cut through to the page underneath.
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val e = exit.value
                if (e > 0f) {
                    val o = exitOrigin ?: Offset(size.width / 2, size.height * 0.85f)
                    val far = maxOf(o.getDistance(), (o - Offset(size.width, 0f)).getDistance(), (o - Offset(0f, size.height)).getDistance(), (o - Offset(size.width, size.height)).getDistance())
                    val r = far * 1.15f * e
                    // Soft edge, like light spilling in rather than a hard wipe.
                    drawCircle(
                        Brush.radialGradient(0f to Color.Black, 0.85f to Color.Black, 1f to Color.Transparent, center = o, radius = r.coerceAtLeast(1f)),
                        r.coerceAtLeast(1f), o, blendMode = androidx.compose.ui.graphics.BlendMode.DstOut,
                    )
                }
            }
            .background(Stage),
    ) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        Spotlight(t)
        if (t < IntroTimeline.K8) Assembly(t, wPx, hPx)
        Brand(t)
        if (t >= IntroTimeline.K9) Welcome(
            t, exit.value,
            onGetStarted = {
                if (exit.value == 0f) scope.launch {
                    exit.animateTo(1f, tween(750, easing = IntroTimeline.InOut))
                    getStarted()
                }
            },
            onSkip = onSkip,
            onButtonCentre = { exitOrigin = it },
        )
        // During the sequence a tap skips to the welcome screen.
        if (t < IntroTimeline.K9 && timeMs == null) Box(
            Modifier.fillMaxSize().clickable(onClickLabel = "Skip animation") {
                scope.launch {
                    if (clock.value < IntroTimeline.K6 - 40f) skipped = true
                    clock.snapTo(IntroTimeline.K9)
                    clock.animateTo(IntroTimeline.END, tween((IntroTimeline.END - IntroTimeline.K9).toInt(), easing = LinearEasing))
                }
            }.semantics { contentDescription = "NOIRA introduction. Tap to skip." },
        )
    }
}

/** Warm studio light from above: rises with the icon, strongest on the assembled camera, then dims. */
@Composable
private fun Spotlight(t: Float) {
    val a = with(IntroTimeline) { 0.55f * p(t, K1, K3) + 0.25f * p(t, K5, K6) - 0.6f * p(t, K7, K8) + 0.25f * p(t, K8, K9) }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.radialGradient(
                listOf(Color(0xFF2E2A25).copy(alpha = a.coerceIn(0f, 1f)), Color.Transparent),
                center = Offset(size.width / 2, size.height * 0.40f), radius = size.width * 0.85f,
            ),
        )
    }
}

/** Draws [layer] of a group whose top-left is ([gx], [gy]) and size [gw] x [gh] (px). */
@Composable
private fun Layer(
    layer: IntroLayers.Layer, gx: Float, gy: Float, gw: Float, gh: Float,
    dx: Float = 0f, dy: Float = 0f, alpha: Float = 1f, scale: Float = 1f, rotation: Float = 0f,
) {
    if (alpha <= 0.001f) return
    val density = LocalDensity.current
    val x = gx + layer.x * gw + dx; val y = gy + layer.y * gh + dy
    val w = layer.w * gw; val h = layer.h * gh
    Image(
        painterResource(layer.res), null,
        Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
            .graphicsLayer { this.alpha = alpha.coerceIn(0f, 1f); scaleX = scale; scaleY = scale; rotationZ = rotation },
    )
}

@Composable
private fun Assembly(t: Float, wPx: Float, hPx: Float) = with(IntroTimeline) {
    val cx = wPx / 2; val cy = hPx * 0.46f

    // ---------------------------------------------------------------- icon (K1–K4)
    val iw0 = minOf(wPx * 0.56f, hPx * 0.32f)
    val iconScale = lerp(0.75f, 1f, p(t, K1, K2, Out)) * lerp(1f, 1.08f, p(t, K3, K4, InOut))
    val iw = iw0 * iconScale; val ih = iw / IntroLayers.ICON_ASPECT
    val igx = cx - iw / 2; val igy = cy - ih / 2
    val iconIn = p(t, K1, K2 - 150f)
    // Separation: housing up, plate down (K2), then fully exploded with the trim apart (K3).
    val up = ih * (0.10f * p(t, K2, K3, Settle) + 0.16f * p(t, K3, K4, Out))
    val down = ih * (0.08f * p(t, K2, K3, Settle) + 0.14f * p(t, K3, K4, Out))
    val trimUp = ih * 0.07f * p(t, K3, K4, Out)
    val iconOut = 1f - p(t, K4, K4 + 450f)
    val housingToTop = p(t, K4, K5, InOut)   // housing rises into the camera's top plate
    val plateToTrim = p(t, K4, K5, InOut)    // plate sinks into the camera's bottom trim

    // ---------------------------------------------------------------- camera (K4–K7)
    val cw0 = minOf(wPx * 0.9f, hPx * 0.42f * IntroLayers.CAMERA_ASPECT)
    val settle = lerp(1.025f, 1f, p(t, K6, K6 + 450f, Settle))
    val outScale = lerp(1f, 0.86f, p(t, K7, K8, InOut))
    val camScale = (if (t >= K6) settle else 1f) * outScale * lerp(0.94f, 1f, p(t, K4, K5, Out))
    val cw = cw0 * camScale; val ch = cw / IntroLayers.CAMERA_ASPECT
    val cgx = cx - cw / 2; val cgy = cy - ch / 2
    val camFade = 1f - p(t, K7, K8, InOut)
    val chassisIn = p(t, K4, K4 + 500f) * camFade
    val topIn = p(t, K4 + 200f, K5, Out)
    val trimIn = p(t, K4 + 200f, K5, Out)

    // Shadows under separated icon parts (depth), and a soft contact shadow under the camera.
    Canvas(Modifier.fillMaxSize()) {
        val sep = p(t, K2, K4)
        if (iconIn * iconOut > 0f && sep > 0f) {
            val a = 0.55f * sep * iconIn * iconOut
            shadowBand(igx, igy + ih * 0.265f, iw, ih * 0.06f, a)
            shadowBand(igx, igy + ih * 0.721f + down * 0.4f, iw, ih * 0.05f, a)
        }
        if (chassisIn > 0f) {
            drawOval(
                Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.7f * chassisIn), Color.Transparent), center = Offset(cx, cgy + ch * 0.98f), radius = cw * 0.5f),
                topLeft = Offset(cgx, cgy + ch * 0.9f), size = Size(cw, ch * 0.18f),
            )
        }
    }

    // Icon layers.
    val ia = iconIn * iconOut
    val camTopY = cgy + IntroLayers.CAM_TOP.y * ch
    val iconTopY = igy - up
    Layer(IntroLayers.ICON_BODY, igx, igy, iw, ih, alpha = ia)
    Layer(IntroLayers.ICON_TRIM, igx, igy, iw, ih, dy = -trimUp, alpha = ia * (1f - p(t, K4, K4 + 300f)))
    Layer(IntroLayers.ICON_TOP, igx, igy, iw, ih, dy = -up + (camTopY - iconTopY) * housingToTop * 0.5f, alpha = ia)
    Layer(IntroLayers.ICON_PLATE, igx, igy, iw, ih, dy = down - (down * 0.6f) * plateToTrim, alpha = ia)

    // Red indicator on the icon: lit gently in K1, out as the icon comes apart.
    if (ia > 0f) Canvas(Modifier.fillMaxSize()) {
        val g = p(t, 200f, K2) * (1f - p(t, K3, K4)) * ia
        glow(Offset(igx + iw * 0.832f, igy + ih * 0.396f), iw * 0.16f, g)
    }

    // Camera: chassis with its open mount and sensor, top plate lowered in, trim raised in.
    if (chassisIn > 0f) {
        MountAndSensor(cgx, cgy, cw, ch, chassisIn)
        Layer(IntroLayers.CAM_BODY, cgx, cgy, cw, ch, alpha = chassisIn)
        Layer(IntroLayers.CAM_TOP, cgx, cgy, cw, ch, dy = -ch * 0.22f * (1f - topIn), alpha = topIn * camFade)
        Layer(IntroLayers.CAM_TRIM, cgx, cgy, cw, ch, dy = ch * 0.16f * (1f - trimIn), alpha = trimIn * camFade)
        Lens(t, cgx, cgy, cw, ch, camFade)
        // Red indicator lights once the camera is complete.
        Canvas(Modifier.fillMaxSize()) {
            val g = p(t, K6 + 100f, K6 + 500f) * camFade
            glow(Offset(cgx + cw * 0.220f, cgy + ch * 0.403f), cw * 0.07f, g)
        }
    }
}

/** A soft dark band below a separated part. */
private fun DrawScope.shadowBand(x: Float, y: Float, w: Float, h: Float, a: Float) {
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = a), Color.Transparent), startY = y, endY = y + h), Offset(x + w * 0.04f, y), Size(w * 0.92f, h))
}

/** Red indicator glow, [g] 0..1. */
private fun DrawScope.glow(c: Offset, r: Float, g: Float) {
    if (g <= 0f) return
    drawCircle(Brush.radialGradient(listOf(Signal.copy(alpha = 0.55f * g), Color.Transparent), center = c, radius = r), r, c)
}

/** The open lens mount (bayonet ring, throat) and the sensor behind it, revealed before the lens is fitted. */
@Composable
private fun MountAndSensor(gx: Float, gy: Float, gw: Float, gh: Float, alpha: Float) {
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        val c = Offset(gx + IntroLayers.MOUNT_X * gw, gy + IntroLayers.MOUNT_Y * gh)
        val r = IntroLayers.MOUNT_R * gw
        drawCircle(Brush.radialGradient(listOf(Color(0xFF151413), Color(0xFF050505)), center = c, radius = r), r, c)
        // Sensor: a dark plum glass rectangle with a faint sheen.
        val sw = r * 0.95f; val sh = sw * 0.72f
        val tl = Offset(c.x - sw / 2, c.y - sh / 2)
        drawRect(Brush.linearGradient(listOf(Color(0xFF3B1E26), Color(0xFF1A0E12), Color(0xFF4A2A30)), start = tl, end = tl + Offset(sw, sh)), tl, Size(sw, sh))
        drawRect(Color.White.copy(alpha = 0.06f), tl, Size(sw, sh * 0.35f))
        // Bayonet ring with three lugs.
        drawCircle(Brush.sweepGradient(listOf(Color(0xFF9A968F), Color(0xFF4A4844), Color(0xFFCFCAC2), Color(0xFF55524D), Color(0xFF9A968F)), c), r * 0.86f, c, style = Stroke(r * 0.09f))
        for (k in 0 until 3) rotate(k * 120f + 20f, c) {
            drawRect(Color(0xFF7F7B75), Offset(c.x - r * 0.12f, c.y - r * 0.80f), Size(r * 0.24f, r * 0.07f))
        }
        drawCircle(Color.Black.copy(alpha = 0.5f), r, c, style = Stroke(r * 0.05f))
    }
}

/**
 * The lens: comes from in front of the camera (larger, transparent), turns into place on the
 * bayonet and locks with a small settle. Ring highlights turn with it; a reflection crosses the glass.
 */
@Composable
private fun Lens(t: Float, gx: Float, gy: Float, gw: Float, gh: Float, camFade: Float) = with(IntroTimeline) {
    val come = p(t, K5, K6 - 100f, Out)
    val alpha = p(t, K5, K5 + 300f) * camFade
    if (alpha <= 0f) return
    val scale = lerp(1.55f, 1f, come)
    val turn = lerp(-110f, 0f, come) + 4f * (p(t, K6 - 100f, K6 + 60f) - p(t, K6 + 60f, K6 + 260f, InOut))
    Layer(IntroLayers.CAM_LENS, gx, gy, gw, gh, alpha = alpha, scale = scale, rotation = turn)
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        val c = Offset(gx + IntroLayers.MOUNT_X * gw, gy + IntroLayers.MOUNT_Y * gh)
        val r = IntroLayers.MOUNT_R * gw * scale
        // Metallic ring highlights that turn with the focus and aperture rings.
        rotate(turn * 1.6f, c) {
            drawArc(Color.White.copy(alpha = 0.22f), -70f, 50f, false, c - Offset(r * 0.97f, r * 0.97f), Size(r * 1.94f, r * 1.94f), style = Stroke(r * 0.025f))
        }
        rotate(-turn * 0.8f, c) {
            drawArc(Color.White.copy(alpha = 0.16f), 110f, 40f, false, c - Offset(r * 0.78f, r * 0.78f), Size(r * 1.56f, r * 1.56f), style = Stroke(r * 0.02f))
        }
        // Reflection sliding across the front element.
        val sweep = p(t, K5 + 350f, K6 + 300f, InOut)
        if (sweep in 0.01f..0.99f) {
            val x = c.x + r * lerp(-0.6f, 0.6f, sweep)
            drawOval(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), center = Offset(x, c.y - r * 0.2f), radius = r * 0.35f),
                topLeft = Offset(x - r * 0.35f, c.y - r * 0.45f), size = Size(r * 0.7f, r * 0.5f),
            )
        }
    }
}

/** NOIRA, letter by letter, and the caption; in K9 the wordmark rises to become the welcome header. */
@Composable
private fun Brand(t: Float) = with(IntroTimeline) {
    if (t < K8) return
    val rise = p(t, K9, K9 + 700f, InOut)
    val captionOut = 1f - p(t, K9, K9 + 300f)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val travel = with(LocalDensity.current) { (maxHeight * 0.40f).toPx() }
        Column(
            Modifier.align(Alignment.Center).graphicsLayer {
                translationY = -travel * rise
                val s = lerp(1f, 0.55f, rise); scaleX = s; scaleY = s
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                "NOIRA".forEachIndexed { i, ch ->
                    val a = p(t, K8 + i * 70f, K8 + 380f + i * 70f)
                    Text(
                        ch.toString(),
                        style = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, fontSize = 34.sp, color = OffWhite),
                        modifier = Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 8.dp.toPx() },
                    )
                }
                // The red accent dot arrives with the welcome screen.
                val d = p(t, K9 + 300f, K9 + 700f)
                if (d > 0f) Box(Modifier.size(7.dp).graphicsLayer { alpha = d }.background(Signal, CircleShape))
            }
            Spacer(Modifier.height(18.dp))
            val c = p(t, K8 + 250f, K9 - 50f) * captionOut
            val caption = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 3.sp, color = Muted, textAlign = TextAlign.Center)
            Column(Modifier.graphicsLayer { alpha = c }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("FILM CAMERA EXPERIENCE", style = caption)
                Spacer(Modifier.height(6.dp))
                Text("FOR ANDROID", style = caption)
            }
        }
    }
}

/** Welcome: headline, supporting line, Get Started, Skip. */
@Composable
private fun Welcome(
    t: Float, exit: Float, onGetStarted: () -> Unit, onSkip: () -> Unit, onButtonCentre: (Offset) -> Unit,
) = with(IntroTimeline) {
    // Text leaves quickly as the light comes in.
    val leave = 1f - (exit * 3f).coerceIn(0f, 1f)
    val a = p(t, K9 + 300f, WELCOME_IN + 200f) * leave
    val b = p(t, K9 + 500f, END) * leave
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Column(Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 16.dp.toPx() }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "A film camera\nfor your phone.",
                // The introduction's serif display face.
                style = OnbType.Display.copy(color = OffWhite, textAlign = TextAlign.Center),
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Film simulations, custom recipes,\nand a classic shooting experience.",
                style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 22.sp, color = Muted, textAlign = TextAlign.Center),
            )
        }
        Spacer(Modifier.weight(1f))
        Column(Modifier.graphicsLayer { alpha = b; translationY = (1f - b) * 12.dp.toPx() }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.fillMaxWidth().height(56.dp)
                    .onGloballyPositioned { c -> onButtonCentre(c.boundsInRoot().center) }
                    .clip(RoundedCornerShape(28.dp)).background(OffWhite)
                    .clickable(enabled = b > 0.5f, onClick = onGetStarted).semantics { role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Get Started", style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color(0xFF111111)))
                    Spacer(Modifier.width(10.dp))
                    Text("→", style = TextStyle(fontSize = 18.sp, color = Signal))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Skip", style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, color = Muted),
                modifier = Modifier.clickable(enabled = b > 0.5f, onClick = onSkip).padding(14.dp)
                    .semantics { role = Role.Button; contentDescription = "Skip introduction and open the camera" },
            )
        }
    }
}
