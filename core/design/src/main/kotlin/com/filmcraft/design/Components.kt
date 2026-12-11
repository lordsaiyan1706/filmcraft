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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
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

/**
 * Pill chip for modes and toggles: hairline outline when off, filled paper with ink text when on
 * (no colour needed to read the state). Monospaced caps, like the rest of the instrument labels.
 */
@Composable
fun FcChip(text: String, active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .border(1.dp, if (active && enabled) FcColors.Paper else FcColors.Line, shape)
            .background(if (active && enabled) FcColors.Paper else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { stateDescription = if (active) "On" else "Off" }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text.uppercase(),
            style = FcType.Mono.copy(color = when { !enabled -> FcColors.Faint; active -> FcColors.Ink; else -> FcColors.Paper }),
        )
    }
}

/** Two-option segmented pill (e.g. AUTO | MANUAL). */
@Composable
fun FcSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: List<Boolean> = options.map { true }) {
    val shape = RoundedCornerShape(50)
    Row(modifier.clip(shape).border(1.dp, FcColors.Line, shape).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.clip(shape).background(if (on) FcColors.Paper else Color.Transparent)
                    .clickable(enabled = enabled[i] && !on, role = Role.Button) { onSelect(i) }
                    .semantics { stateDescription = if (on) "Selected" else "Not selected" }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(o.uppercase(), style = FcType.Mono.copy(color = when { on -> FcColors.Ink; !enabled[i] -> FcColors.Faint; else -> FcColors.Paper }))
            }
        }
    }
}

/**
 * Quick-settings tile: label over value; filled when active. A small accent dot marks "on" for
 * readers who look at the corner rather than the fill.
 */
@Composable
fun FcTile(label: String, value: String, active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shape = RoundedCornerShape(18.dp)
    val fg = when { !enabled -> FcColors.Faint; active -> FcColors.Ink; else -> FcColors.Paper }
    Box(
        modifier
            .clip(shape)
            .border(1.dp, if (active && enabled) FcColors.Paper else FcColors.Line, shape)
            .background(if (active && enabled) FcColors.Paper else FcColors.Body)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { stateDescription = value }
            .padding(14.dp),
    ) {
        Column {
            Text(label.uppercase(), style = FcType.Mono.copy(color = if (active && enabled) FcColors.Ink.copy(alpha = 0.6f) else FcColors.Muted, fontSize = FcType.Mono.fontSize * 0.9f))
            Spacer(Modifier.height(10.dp))
            Text(value, style = FcType.Body.copy(color = fg))
        }
        if (active && enabled) Box(Modifier.align(Alignment.TopEnd).size(6.dp).clip(CircleShape).background(FcColors.Amber))
    }
}

/** Pill switch: hairline track with a dot; filled paper with an ink dot when on. */
@Composable
fun FcSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val x by animateFloatAsState(if (checked) 1f else 0f, androidx.compose.animation.core.tween(180), label = "switch")
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .size(width = 46.dp, height = 26.dp)
            .clip(shape)
            .border(1.dp, if (checked && enabled) FcColors.Paper else FcColors.Line, shape)
            .background(if (checked && enabled) FcColors.Paper else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .semantics { stateDescription = if (checked) "On" else "Off" }
            .padding(4.dp),
    ) {
        Box(
            Modifier.offset(x = 20.dp * x).size(18.dp).clip(CircleShape)
                .background(when { !enabled -> FcColors.Faint; checked -> FcColors.Ink; else -> FcColors.Muted }),
        )
    }
}

/** Section header: hairline rule, then a small monospaced caption. */
@Composable
fun FcSectionHeader(title: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(top = 28.dp, bottom = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(FcColors.Line))
        Spacer(Modifier.height(12.dp))
        Text(title.uppercase(), style = FcType.Mono.copy(color = FcColors.Muted))
    }
}

/**
 * Lens selector: round buttons labelled with relative zoom; the active one is filled paper.
 * Only lenses that were actually discovered are shown.
 */
@Composable
fun LensSelector(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50)).border(1.dp, FcColors.Line, RoundedCornerShape(50)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { i, l ->
            val active = i == selected
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (active) FcColors.Paper else Color.Transparent)
                    .clickable(role = Role.Button) { onSelect(i) }
                    .semantics { contentDescription = "Lens ${l}x"; stateDescription = if (active) "Selected" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (active) "$l×" else l, style = FcType.Mono.copy(color = if (active) FcColors.Ink else FcColors.Paper))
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
        Text(label.uppercase(), style = FcType.Mono.copy(color = FcColors.Muted, fontSize = FcType.Mono.fontSize * 0.85f))
        Spacer(Modifier.height(2.dp))
        Text(value, style = FcType.Readout.copy(color = if (highlight) FcColors.Amber else FcColors.Paper), maxLines = 1)
    }
}
