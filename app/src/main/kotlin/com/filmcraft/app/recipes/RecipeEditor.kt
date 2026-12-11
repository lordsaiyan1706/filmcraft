package com.filmcraft.app.recipes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.filmcraft.design.FcChip
import com.filmcraft.design.FcColors
import com.filmcraft.design.FcType
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.recipe.DynamicRange
import com.filmcraft.recipe.GrainCharacterSetting
import com.filmcraft.recipe.HueAdjustment
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCategory
import com.filmcraft.recipe.RecipeValidator
import com.filmcraft.recipe.WbMode
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class EditorTab(val label: String) { FILM("FILM"), TONE("TONE"), COLOUR("COLOUR"), HUES("HUES"), GRAIN("GRAIN"), WB("WB"), MONO("MONO") }

/**
 * Recipe editor shown under the live viewfinder. Every control maps to a recipe field that the
 * engine or the camera actually uses; changes render live.
 */
@Composable
fun RecipeEditorPanel(
    draft: Recipe,
    dirty: Boolean,
    warnings: List<String>,
    onChange: ((Recipe) -> Recipe) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onCompare: (Boolean) -> Unit,
    onTestShot: () -> Unit = {},
    testShotBusy: Boolean = false,
    hasTestShot: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val profile = FilmProfiles.byId(draft.film.profileId) ?: FilmProfiles.STANDARD
    var tab by rememberSaveable { mutableStateOf(EditorTab.FILM) }
    val tabs = EditorTab.entries.filter { it != EditorTab.MONO || profile.isMonochrome }
    if (tab !in tabs) tab = EditorTab.FILM

    Column(modifier.fillMaxWidth().background(FcColors.Body)) {
        // Header: name, compare, cancel, save.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = draft.name,
                onValueChange = { v -> onChange { it.copy(name = v.take(RecipeValidator.MAX_NAME)) } },
                singleLine = true,
                textStyle = FcType.Title.copy(fontSize = FcType.Title.fontSize * 0.85f),
                cursorBrush = SolidColor(FcColors.Amber),
                modifier = Modifier.weight(1f).border(1.dp, FcColors.Line, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.border(1.dp, FcColors.Line, RoundedCornerShape(6.dp))
                    .pointerInput(Unit) { detectTapGestures(onPress = { onCompare(true); tryAwaitRelease(); onCompare(false) }) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) { Text("HOLD: BEFORE", style = FcType.Label) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CANCEL", style = FcType.Label, modifier = Modifier.clickable(onClick = onCancel).padding(vertical = 6.dp))
            Spacer(Modifier.width(10.dp))
            // Takes a real photo and shows it with this recipe as you edit (nothing is saved).
            Text(
                when { testShotBusy -> "TEST SHOT …"; hasTestShot -> "◉ RETAKE"; else -> "◉ TEST SHOT" },
                style = FcType.Label.copy(color = FcColors.Amber),
                modifier = Modifier.clickable(enabled = !testShotBusy, onClick = onTestShot).padding(vertical = 6.dp),
            )
            Spacer(Modifier.weight(1f))
            if (warnings.isNotEmpty()) Text(warnings.first(), style = FcType.Caption.copy(color = FcColors.Amber), maxLines = 1, modifier = Modifier.weight(3f))
            Text(
                if (dirty) "SAVE" else "SAVED", style = FcType.Label.copy(color = if (dirty) FcColors.Amber else FcColors.Faint),
                modifier = Modifier.clickable(enabled = dirty, onClick = onSave).padding(vertical = 6.dp),
            )
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEach { t -> FcChip(t.label, tab == t, { tab = t }) }
        }
        Column(Modifier.fillMaxWidth().height(250.dp).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            when (tab) {
                EditorTab.FILM -> FilmTab(draft, onChange)
                EditorTab.TONE -> ToneTab(draft, profile.rolloff, onChange)
                EditorTab.COLOUR -> ColourTab(draft, profile.skinProtection, profile.isMonochrome, onChange)
                EditorTab.HUES -> HuesTab(draft, onChange)
                EditorTab.GRAIN -> GrainTab(draft, profile.isMonochrome, onChange)
                EditorTab.WB -> WbTab(draft, onChange)
                EditorTab.MONO -> MonoTab(draft, onChange)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun FilmTab(r: Recipe, onChange: ((Recipe) -> Recipe) -> Unit) {
    Section("FILM SIMULATION")
    ChipRow { FilmProfiles.ALL.forEach { p -> FcChip(p.displayName.uppercase(), r.film.profileId == p.id, { onChange { it.copy(film = it.film.copy(profileId = p.id)) } }) } }
    Text(FilmProfiles.byId(r.film.profileId)?.description ?: "", style = FcType.Caption, modifier = Modifier.padding(vertical = 4.dp))
    Section("DYNAMIC RANGE")
    ChipRow { DynamicRange.entries.forEach { d -> FcChip(d.label, r.dynamicRange == d, { onChange { it.copy(dynamicRange = d) } }) } }
    Text("DR200/400 expose 1/2 stops darker to keep highlights and lift mid-tones in processing.", style = FcType.Caption)
    ParamSlider("Exposure bias", r.exposureBias, -2.0..2.0, 1.0 / 3.0, 0.0, { "%+.1f EV".format(it) }) { v -> onChange { it.copy(exposureBias = v) } }
    Section("NOISE REDUCTION (CAMERA)")
    ChipRow {
        listOf("STANDARD" to 0.0, "LOW" to -2.0, "OFF" to -4.0).forEach { (label, v) ->
            val selected = when { r.texture.noiseReduction <= -3 -> v == -4.0; r.texture.noiseReduction <= -1 -> v == -2.0; else -> v == 0.0 }
            FcChip(label, selected, { onChange { it.copy(texture = it.texture.copy(noiseReduction = v)) } })
        }
    }
    Section("CATEGORY")
    ChipRow { RecipeCategory.entries.forEach { c -> FcChip(c.label.uppercase(), r.category == c, { onChange { it.copy(category = c) } }) } }
}

@Composable
private fun ToneTab(r: Recipe, profileRolloff: Double, onChange: ((Recipe) -> Recipe) -> Unit) {
    ParamSlider("Highlights", r.tone.highlights, -2.0..4.0, 0.5, 0.0, ::signed) { v -> onChange { it.copy(tone = it.tone.copy(highlights = v)) } }
    ParamSlider("Shadows", r.tone.shadows, -2.0..4.0, 0.5, 0.0, ::signed) { v -> onChange { it.copy(tone = it.tone.copy(shadows = v)) } }
    ParamSlider("Contrast", r.tone.contrast, -4.0..4.0, 0.5, 0.0, ::signed) { v -> onChange { it.copy(tone = it.tone.copy(contrast = v)) } }
    ParamSlider("Black point", r.tone.blackPoint, -4.0..4.0, 0.5, 0.0, { "%+.1f  ${if (it < 0) "faded" else if (it > 0) "crushed" else ""}".format(it) }) { v ->
        onChange { it.copy(tone = it.tone.copy(blackPoint = v)) }
    }
    ParamSlider(
        "Highlight roll-off", r.tone.rolloff ?: profileRolloff, 0.0..1.0, 0.05, profileRolloff,
        { "%.2f%s".format(it, if (r.tone.rolloff == null) " (film)" else "") },
        onReset = { onChange { it.copy(tone = it.tone.copy(rolloff = null)) } },
    ) { v -> onChange { it.copy(tone = it.tone.copy(rolloff = v)) } }
}

@Composable
private fun ColourTab(r: Recipe, profileSkin: Double, mono: Boolean, onChange: ((Recipe) -> Recipe) -> Unit) {
    if (mono) {
        Text("Colour controls have no effect on black & white film. Use MONO for toning.", style = FcType.Caption, modifier = Modifier.padding(vertical = 8.dp))
        return
    }
    ParamSlider("Saturation", r.color.saturation, -4.0..4.0, 0.5, 0.0, ::signed) { v -> onChange { it.copy(color = it.color.copy(saturation = v)) } }
    Section("COLOUR CHROME (deep saturated colours)")
    StrengthChips(r.color.colorChrome) { v -> onChange { it.copy(color = it.color.copy(colorChrome = v)) } }
    Section("BLUE CHROME (deep blues)")
    StrengthChips(r.color.blueChrome) { v -> onChange { it.copy(color = it.color.copy(blueChrome = v)) } }
    ParamSlider(
        "Skin protection", r.color.skinProtection ?: profileSkin, 0.0..1.0, 0.05, profileSkin,
        { "%.2f%s".format(it, if (r.color.skinProtection == null) " (film)" else "") },
        onReset = { onChange { it.copy(color = it.color.copy(skinProtection = null)) } },
    ) { v -> onChange { it.copy(color = it.color.copy(skinProtection = v)) } }
}

@Composable
private fun HuesTab(r: Recipe, onChange: ((Recipe) -> Recipe) -> Unit) {
    var anchor by rememberSaveable { mutableStateOf(HueAnchor.RED) }
    val key = anchor.name.lowercase()
    val adj = r.color.hueAdjustments.firstOrNull { it.hue == key } ?: HueAdjustment(key)
    fun set(transform: (HueAdjustment) -> HueAdjustment) = onChange { rec ->
        val next = transform(adj)
        val others = rec.color.hueAdjustments.filter { it.hue != key }
        val list = if (next.shift == 0.0 && next.saturation == 0.0 && next.lightness == 0.0) others else others + next
        rec.copy(color = rec.color.copy(hueAdjustments = list.sortedBy { h -> HueAnchor.entries.indexOfFirst { it.name.lowercase() == h.hue } }))
    }
    Text("Adjust one colour range. Neighbouring hues blend smoothly; skin is protected.", style = FcType.Caption, modifier = Modifier.padding(vertical = 6.dp))
    ChipRow {
        HueAnchor.entries.forEach { a ->
            val edited = r.color.hueAdjustments.any { it.hue == a.name.lowercase() }
            Row(
                Modifier.border(1.dp, if (a == anchor) FcColors.Amber else FcColors.Line, RoundedCornerShape(14.dp)).clickable { anchor = a }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).background(hueColor(a.degrees), CircleShape))
                Spacer(Modifier.width(4.dp))
                Text(a.name + if (edited) " •" else "", style = FcType.Label.copy(color = if (a == anchor) FcColors.Amber else FcColors.Paper))
            }
        }
    }
    ParamSlider("Hue shift", adj.shift, -30.0..30.0, 1.0, 0.0, { "%+.0f°".format(it) }) { v -> set { it.copy(shift = v) } }
    ParamSlider("Saturation", adj.saturation, -1.0..1.0, 0.05, 0.0, ::signed) { v -> set { it.copy(saturation = v) } }
    ParamSlider("Lightness", adj.lightness, -1.0..1.0, 0.05, 0.0, ::signed) { v -> set { it.copy(lightness = v) } }
}

@Composable
private fun GrainTab(r: Recipe, mono: Boolean, onChange: ((Recipe) -> Recipe) -> Unit) {
    ParamSlider("Grain strength", r.texture.grainStrength, 0.0..1.0, 0.05, 0.0, { "%.2f".format(it) }) { v -> onChange { it.copy(texture = it.texture.copy(grainStrength = v)) } }
    ParamSlider("Grain size", r.texture.grainSize, 0.5..3.0, 0.25, 1.0, { "%.2f".format(it) }) { v -> onChange { it.copy(texture = it.texture.copy(grainSize = v)) } }
    ParamSlider("Roughness", r.texture.grainRoughness, 0.0..1.0, 0.05, 0.5, { "%.2f".format(it) }) { v -> onChange { it.copy(texture = it.texture.copy(grainRoughness = v)) } }
    if (!mono) ParamSlider("Colour grain", r.texture.chromaGrain, 0.0..1.0, 0.05, 0.0, { "%.2f".format(it) }) { v -> onChange { it.copy(texture = it.texture.copy(chromaGrain = v)) } }
    Section("CHARACTER")
    ChipRow { GrainCharacterSetting.entries.forEach { g -> FcChip(g.name, r.texture.grainCharacter == g, { onChange { it.copy(texture = it.texture.copy(grainCharacter = g)) } }) } }
    ParamSlider("Sharpness", r.texture.sharpness, -4.0..4.0, 0.5, 0.0, ::signed) { v -> onChange { it.copy(texture = it.texture.copy(sharpness = v)) } }
    Text("Grain is sized to the photo, so it looks the same in the viewfinder and the saved image.", style = FcType.Caption, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun WbTab(r: Recipe, onChange: ((Recipe) -> Recipe) -> Unit) {
    Section("WHITE BALANCE")
    ChipRow { WbMode.entries.forEach { m -> FcChip(m.label.uppercase(), r.whiteBalance.mode == m, { onChange { it.copy(whiteBalance = it.whiteBalance.copy(mode = m)) } }) } }
    if (r.whiteBalance.mode == WbMode.KELVIN) {
        ParamSlider("Temperature", r.whiteBalance.kelvin.toDouble(), 2500.0..10000.0, 100.0, 5500.0, { "${it.roundToInt()} K" }) { v ->
            onChange { it.copy(whiteBalance = it.whiteBalance.copy(kelvin = v.roundToInt())) }
        }
        ParamSlider("Tint", r.whiteBalance.tint.toDouble(), -100.0..100.0, 5.0, 0.0, { "%+.0f ${if (it < 0) "green" else if (it > 0) "magenta" else ""}".format(it) }) { v ->
            onChange { it.copy(whiteBalance = it.whiteBalance.copy(tint = v.roundToInt())) }
        }
    }
    Section("FINE SHIFT")
    ParamSlider("Red", r.whiteBalance.redShift.toDouble(), -9.0..9.0, 1.0, 0.0, { "%+.0f".format(it) }) { v -> onChange { it.copy(whiteBalance = it.whiteBalance.copy(redShift = v.roundToInt())) } }
    ParamSlider("Blue", r.whiteBalance.blueShift.toDouble(), -9.0..9.0, 1.0, 0.0, { "%+.0f".format(it) }) { v -> onChange { it.copy(whiteBalance = it.whiteBalance.copy(blueShift = v.roundToInt())) } }
}

@Composable
private fun MonoTab(r: Recipe, onChange: ((Recipe) -> Recipe) -> Unit) {
    ParamSlider("Warm / cool", r.monochrome.warmCool, -4.0..4.0, 0.5, 0.0, { "%+.1f ${if (it < 0) "cool" else if (it > 0) "warm" else ""}".format(it) }) { v ->
        onChange { it.copy(monochrome = it.monochrome.copy(warmCool = v)) }
    }
    ParamSlider("Magenta / green", r.monochrome.magentaGreen, -4.0..4.0, 0.5, 0.0, { "%+.1f ${if (it < 0) "green" else if (it > 0) "magenta" else ""}".format(it) }) { v ->
        onChange { it.copy(monochrome = it.monochrome.copy(magentaGreen = v)) }
    }
}

@Composable
private fun StrengthChips(value: Double, onSet: (Double) -> Unit) = ChipRow {
    listOf("OFF" to 0.0, "WEAK" to 0.5, "STRONG" to 1.0).forEach { (l, v) -> FcChip(l, abs(value - v) < 0.01, { onSet(v) }) }
}

@Composable
private fun Section(title: String) = Text(title, style = FcType.Label, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))

@Composable
private fun ChipRow(content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }

/**
 * Stepped slider. Tapping the value resets it to [default] (or calls [onReset]).
 */
@Composable
fun ParamSlider(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    step: Double,
    default: Double,
    format: (Double) -> String,
    onReset: (() -> Unit)? = null,
    onChange: (Double) -> Unit,
) {
    val steps = ((range.endInclusive - range.start) / step).roundToInt()
    fun snap(v: Float): Double = (range.start + ((v - range.start) / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = FcType.Body, modifier = Modifier.weight(1f))
            val changed = abs(value - default) > step / 2
            Text(
                format(value), style = FcType.Readout.copy(color = if (changed) FcColors.Amber else FcColors.Muted),
                modifier = Modifier.clickable { onReset?.invoke() ?: onChange(default) }.padding(4.dp),
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { v -> val s = snap(v); if (abs(s - value) > 1e-9) onChange(s) },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            steps = (steps - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = FcColors.Paper, activeTrackColor = FcColors.Amber, inactiveTrackColor = FcColors.Line,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
            ),
            modifier = Modifier.height(28.dp),
        )
    }
}

private fun signed(v: Double) = "%+.1f".format(v)

/** Display colour for a hue anchor (OkLCh hue in degrees, approximate sRGB swatch). */
private fun hueColor(deg: Double): Color {
    val h = Math.toRadians(deg)
    val l = 0.7; val a = 0.13 * kotlin.math.cos(h); val b = 0.13 * kotlin.math.sin(h)
    val l_ = l + 0.3963377774 * a + 0.2158037573 * b
    val m_ = l - 0.1055613458 * a - 0.0638541728 * b
    val s_ = l - 0.0894841775 * a - 1.2914855480 * b
    val L = l_ * l_ * l_; val M = m_ * m_ * m_; val S = s_ * s_ * s_
    fun enc(x: Double): Float { val c = x.coerceIn(0.0, 1.0); return (if (c <= 0.0031308) 12.92 * c else 1.055 * Math.pow(c, 1 / 2.4) - 0.055).toFloat() }
    return Color(
        enc(4.0767416621 * L - 3.3077115913 * M + 0.2309699292 * S),
        enc(-1.2684380046 * L + 2.6097574011 * M - 0.3413193965 * S),
        enc(-0.0041960863 * L - 0.7034186147 * M + 1.7076147010 * S),
    )
}
