package com.filmcraft.app.onboarding

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filmcraft.design.FcColors
import kotlin.math.abs

/**
 * Introduction palette and type. Editorial and monochrome: warm off-white paper, ink black and
 * greys, with the app's single amber accent used sparingly. The last page turns to the camera's
 * ink so the hand-off to the viewfinder is seamless.
 */
object OnbColors {
    val Paper = Color(0xFFF1EEE8)
    val Ink = Color(0xFF0E0E0E)
    val Grey = Color(0xFF6F6B64)
    val Hair = Color(0xFFD5D0C7)
    val Accent = FcColors.Amber
    val Night = FcColors.Ink
}

object OnbType {
    val Display = TextStyle(fontFamily = FontFamily.Serif, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Normal)
    val DisplayCompact = Display.copy(fontSize = 32.sp, lineHeight = 36.sp)
    val Body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp)
    val Label = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium)
    val Small = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp)
    val Value = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, letterSpacing = 0.4.sp)
    val Button = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 15.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
}

/** Colours of the current moment of the flow (they cross-fade to dark on the last page). */
data class OnbTone(val bg: Color, val fg: Color, val grey: Color, val hair: Color) {
    companion object {
        fun at(darkness: Float) = OnbTone(
            bg = lerp(OnbColors.Paper, OnbColors.Night, darkness),
            fg = lerp(OnbColors.Ink, OnbColors.Paper, darkness),
            grey = lerp(OnbColors.Grey, FcColors.Muted, darkness),
            hair = lerp(OnbColors.Hair, FcColors.Line, darkness),
        )
    }
}

/** Gentle press feedback shared by the controls. */
@Composable
private fun pressScale(source: MutableInteractionSource): Float {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.96f else 1f, tween(120), label = "press")
    return s
}

/** Primary pill button. */
@Composable
fun OnbPill(text: String, onClick: () -> Unit, container: Color, content: Color, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .scale(pressScale(source))
            .height(56.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(container)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = OnbType.Button.copy(color = content)) }
}

/** Round arrow button (Next is filled, Back is outlined). */
@Composable
fun OnbArrowButton(forward: Boolean, onClick: () -> Unit, tone: OnbTone, description: String, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val fill = if (forward) tone.fg else Color.Transparent
    val ink = if (forward) tone.bg else tone.fg
    Box(
        modifier
            .scale(pressScale(source))
            .size(56.dp)
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, if (forward) tone.fg else tone.hair, CircleShape)
            .semantics { contentDescription = description }
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val y = size.height / 2
            val dir = if (forward) 1f else -1f
            val tip = if (forward) size.width else 0f
            val stroke = 1.6.dp.toPx()
            drawLine(ink, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Round)
            drawLine(ink, Offset(tip, y), Offset(tip - dir * size.width * 0.38f, y - size.height * 0.36f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(tip, y), Offset(tip - dir * size.width * 0.38f, y + size.height * 0.36f), stroke, StrokeCap.Round)
        }
    }
}

/**
 * Progress: one pill per page. It follows the pager continuously (including mid-swipe), so it
 * needs no separate animation; the active step is long and inked, the others are short and grey.
 */
@Composable
fun OnbProgress(count: Int, position: Float, tone: OnbTone, modifier: Modifier = Modifier) {
    Row(modifier.semantics { contentDescription = "Step ${(position + 0.5f).toInt() + 1} of $count" }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val t = (1f - abs(position - i)).coerceIn(0f, 1f)
            Box(
                Modifier
                    .height(4.dp)
                    .width(lerpDp(6.dp, 26.dp, t))
                    .clip(RoundedCornerShape(2.dp))
                    .background(lerp(tone.hair, tone.fg, t)),
            )
        }
    }
}

fun lerpDp(a: Dp, b: Dp, t: Float): Dp = a + (b - a) * t

/** A photograph presented as the subject: full bleed in its box, small radius, no chrome. */
@Composable
fun OnbPhoto(bitmap: Bitmap, description: String, modifier: Modifier = Modifier) {
    val img = remember(bitmap) { bitmap.asImageBitmap() }
    Image(img, description, modifier.clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
}

/** The 24 colour-checker patches as rendered by the engine (6 x 4), when no photograph exists. */
@Composable
fun OnbSwatches(swatches: List<IntArray>, description: String, modifier: Modifier = Modifier, gap: Dp = 3.dp) {
    Column(modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(gap)) {
        for (row in 0 until 4) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (col in 0 until 6) {
                    val c = swatches.getOrNull(row * 6 + col) ?: intArrayOf(0, 0, 0)
                    Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(2.dp)).background(Color(c[0], c[1], c[2])))
                }
            }
        }
    }
}
