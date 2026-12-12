package com.filmcraft.app.onboarding

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filmcraft.app.R
import kotlinx.coroutines.launch

/** Stage colour: the black of the artwork, so images and background are one surface. */
private val Stage = Color(0xFF030303)

/** Timeline (ms). */
private object T {
    const val ICON_IN = 700f
    const val SWEEP_START = 700f; const val SWEEP_END = 1700f
    const val OPEN_START = 1750f; const val OPEN_END = 2600f
    const val CAMERA_HOLD_END = 3700f
    const val CAMERA_OUT_END = 4300f
    const val WORD_START = 4100f
    const val CAPTION_START = 4900f
    const val FADE_START = 6000f
    const val END = 6600f
}

/** Whether the system allows animations (Settings › Accessibility › Remove animations turns them off). */
@Composable
fun bootIntroEnabled(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
}

/**
 * First-launch title sequence: the app icon lights up, opens into the camera it stands for, and
 * gives way to the wordmark; then it fades out over the introduction. Tap to skip.
 */
@Composable
fun BootIntro(onDone: () -> Unit) {
    val t = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        t.animateTo(T.END, tween(T.END.toInt(), easing = LinearEasing))
        done()
    }
    val ms = t.value
    fun seg(a: Float, b: Float) = FastOutSlowInEasing.transform(((ms - a) / (b - a)).coerceIn(0f, 1f))
    val fadeAll = 1f - seg(T.FADE_START, T.END)

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = fadeAll }
            .background(Stage)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // Skip: jump to the fade-out.
                if (t.value < T.FADE_START) scope.launch {
                    t.snapTo(T.FADE_START)
                    t.animateTo(T.END, tween((T.END - T.FADE_START).toInt(), easing = LinearEasing))
                }
            }
            .semantics { contentDescription = "NOIRA. Film camera experience for Android. Tap to skip." },
        contentAlignment = Alignment.Center,
    ) {
        val w = maxWidth
        // Spotlight from above, as in a product shot.
        val light = seg(0f, T.ICON_IN) * (1f - 0.7f * seg(T.CAMERA_HOLD_END, T.CAMERA_OUT_END))
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(Color(0xFF3A3632).copy(alpha = 0.55f * light), Color.Transparent),
                        center = Offset(size.width / 2, size.height * 0.42f), radius = size.width * 0.75f,
                    ),
                )
            },
        )

        // 1. The icon fades in, a light sweeps over it, then it grows and dissolves into the camera.
        val iconAlpha = seg(0f, T.ICON_IN) * (1f - seg(T.OPEN_START, T.OPEN_START + 600f))
        if (iconAlpha > 0f) {
            val sweep = seg(T.SWEEP_START, T.SWEEP_END)
            val scale = 0.9f + 0.1f * seg(0f, T.ICON_IN) + 0.35f * seg(T.OPEN_START, T.OPEN_END)
            Image(
                painterResource(R.drawable.boot_icon), null,
                Modifier.width(w * 0.5f).graphicsLayer { alpha = iconAlpha; scaleX = scale; scaleY = scale }
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(18))
                    .drawWithContent {
                        drawContent()
                        if (sweep in 0.001f..0.999f) {
                            val x = -size.width * 0.6f + sweep * size.width * 2.2f
                            drawRect(
                                Brush.linearGradient(
                                    listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                                    start = Offset(x - size.width * 0.25f, 0f), end = Offset(x + size.width * 0.25f, size.height),
                                ),
                            )
                        }
                    },
            )
        }

        // 2. The camera: rises out of the icon, holds under the light, then dims away.
        val camAlpha = seg(T.OPEN_START + 150f, T.OPEN_END) * (1f - seg(T.CAMERA_HOLD_END, T.CAMERA_OUT_END))
        if (camAlpha > 0f) {
            val scale = 0.72f + 0.28f * seg(T.OPEN_START, T.OPEN_END) + 0.04f * seg(T.OPEN_END, T.CAMERA_HOLD_END)
            Image(
                painterResource(R.drawable.boot_camera), null,
                Modifier.width(w * 0.92f).graphicsLayer { alpha = camAlpha; scaleX = scale; scaleY = scale },
            )
        }

        // 3. Wordmark, letter by letter, then the caption.
        if (ms >= T.WORD_START) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    "NOIRA".forEachIndexed { i, ch ->
                        val a = seg(T.WORD_START + i * 110f, T.WORD_START + 500f + i * 110f)
                        Text(
                            ch.toString(),
                            style = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, fontSize = 34.sp, color = Color(0xFFEDEAE4)),
                            modifier = Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 10.dp.toPx() },
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                val c = seg(T.CAPTION_START, T.CAPTION_START + 600f)
                val caption = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 3.sp, color = Color(0xFF9C978F))
                Column(Modifier.graphicsLayer { alpha = c }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("FILM CAMERA EXPERIENCE", style = caption)
                    Spacer(Modifier.height(6.dp))
                    Text("FOR ANDROID", style = caption)
                }
            }
        }
    }
}
