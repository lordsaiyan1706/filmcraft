package com.filmcraft.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Large shutter release: engraved outer ring, paper-white button that depresses on touch. */
@Composable
fun ShutterButton(
    enabled: Boolean, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 78.dp,
    /** Called when a finger lands on the button (half-press feel), before release. */
    onPress: (() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    androidx.compose.runtime.LaunchedEffect(pressed) { if (pressed && enabled) onPress?.invoke() }
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "shutter")
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = "Shutter" }
            .drawBehind {
                drawCircle(FcColors.Paper.copy(alpha = if (enabled) 0.9f else 0.3f), style = Stroke(width = 3.dp.toPx()))
            }
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size - 14.dp)
                .scale(scale)
                .clip(CircleShape)
                .background(if (busy) FcColors.Amber else if (enabled) FcColors.Paper else FcColors.Faint),
        )
    }
}

/** Text chip used for modes and toggles. Active state uses the amber accent. */
@Composable
fun FcChip(text: String, active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, if (active) FcColors.Amber else FcColors.Line, RoundedCornerShape(6.dp))
            .background(if (active) FcColors.Amber.copy(alpha = 0.12f) else FcColors.Body)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            style = FcType.Label.copy(color = when { !enabled -> FcColors.Faint; active -> FcColors.Amber; else -> FcColors.Paper }),
        )
    }
}

/**
 * Lens selector: a row of round buttons labelled with relative zoom, the active one engraved in
 * amber. Only lenses that were actually discovered are shown.
 */
@Composable
fun LensSelector(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(24.dp)).background(FcColors.Body).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { i, l ->
            val active = i == selected
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (active) FcColors.Panel else FcColors.Body)
                    .border(1.dp, if (active) FcColors.Amber else FcColors.Body, CircleShape)
                    .clickable(role = Role.Button) { onSelect(i) }
                    .semantics { contentDescription = "Lens ${l}x" },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (active) "$l×" else l, style = FcType.ReadoutSmall.copy(color = if (active) FcColors.Amber else FcColors.Paper))
            }
        }
    }
}

/**
 * Tactile ruler dial for discrete values (ISO, shutter, EV, focus). Drag horizontally to move
 * between values; every step gives a haptic tick. The current value is shown above the ruler.
 */
@Composable
fun <T> RulerDial(
    values: List<T>,
    selectedIndex: Int,
    label: (T) -> String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    majorEvery: Int = 3,
    title: String = "",
) {
    if (values.isEmpty()) return
    val haptics = LocalHapticFeedback.current
    val stepPx = with(LocalDensity.current) { 14.dp.toPx() }
    var accum by remember { mutableFloatStateOf(0f) }
    val index by rememberUpdatedState(selectedIndex.coerceIn(0, values.lastIndex))
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title.uppercase(), style = FcType.Label)
        Text(label(values[index]), style = FcType.Readout.copy(fontSize = FcType.Readout.fontSize * 1.4f, color = FcColors.Amber), textAlign = TextAlign.Center)
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(values.size) {
                    detectHorizontalDragGestures(onDragEnd = { accum = 0f }) { change, drag ->
                        change.consume()
                        accum -= drag
                        val steps = (accum / stepPx).toInt()
                        if (steps != 0) {
                            accum -= steps * stepPx
                            val next = (index + steps).coerceIn(0, values.lastIndex)
                            if (next != index) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(next)
                            }
                        }
                    }
                }
                .drawBehind {
                    val cx = size.width / 2
                    val visible = (size.width / stepPx).roundToInt() / 2 + 1
                    for (o in -visible..visible) {
                        val i = index + o
                        if (i < 0 || i > values.lastIndex) continue
                        val x = cx + o * stepPx - accum
                        val major = i % majorEvery == 0
                        val h = if (major) size.height * 0.55f else size.height * 0.3f
                        drawLine(
                            if (o == 0) FcColors.Amber else FcColors.Muted.copy(alpha = 1f - kotlin.math.abs(o) / (visible + 1f)),
                            Offset(x, size.height - h), Offset(x, size.height), strokeWidth = if (o == 0) 2.5.dp.toPx() else 1.dp.toPx(),
                        )
                    }
                },
        )
    }
}

/** Two-line readout: small engraved label over a monospaced value. */
@Composable
fun Readout(label: String, value: String, modifier: Modifier = Modifier, highlight: Boolean = false, onClick: (() -> Unit)? = null) {
    Column(
        modifier.then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label.uppercase(), style = FcType.Label.copy(fontSize = FcType.Label.fontSize * 0.82f))
        Text(value, style = FcType.ReadoutSmall.copy(color = if (highlight) FcColors.Amber else FcColors.Paper), maxLines = 1)
    }
}
