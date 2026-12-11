package com.filmcraft.app.recipes

import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.WbMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * "How it was made" for the sample user recipes. Values are read from the recipe itself, so the
 * explanation can never disagree with what the recipe does; only the reasons are written here.
 */
object SampleNotes {
    enum class Part(val label: String) {
        PROFILE("Film profile"), RANGE("Dynamic range"), TONE("Tone"), COLOUR("Colour"),
        WHITE_BALANCE("White balance"), TEXTURE("Grain & sharpness"), EXPOSURE("Exposure"),
    }

    data class Note(
        /** Title of the published community recipe it started from. */
        val original: String,
        val why: Map<Part, String>,
        /** Parts of the original with no equivalent in Noira, or null. */
        val leftOut: String?,
        /** Photograph that shows this look best, as a path under assets/. */
        val photo: String,
    )

    data class Step(val label: String, val value: String, val why: String)

    const val SOURCE = "fujixweekly.com"

    private val notes = mapOf(
        "builtin.high_noon" to Note(
            "Fortia Chrome",
            mapOf(
                Part.PROFILE to "The Noira profile closest to the original's bold chrome colour.",
                Part.RANGE to "Holds bright skies in sunny, high-contrast scenes.",
                Part.TONE to "Softens highlights and shadows to balance the strong colour.",
                Part.COLOUR to "Dense, saturated colour; chrome keeps it deep instead of bright.",
                Part.WHITE_BALANCE to "A slightly cooler, cleaner balance than auto.",
                Part.TEXTURE to "Fine grain and crisp detail.",
                Part.EXPOSURE to "A little brighter, as the original suggests.",
            ),
            "Clarity (no equivalent in Noira).",
            "samples/cliff_beach.jpg",
        ),
        "builtin.daily_bright" to Note(
            "Everyday Forte",
            mapOf(
                Part.PROFILE to "The same base as High Noon, used more gently.",
                Part.RANGE to "Moderate highlight protection for everyday light.",
                Part.TONE to "Slightly softer contrast.",
                Part.COLOUR to "Colourful without being loud.",
                Part.WHITE_BALANCE to "Auto, nudged away from red: warm in sun, cooler in shade.",
                Part.TEXTURE to "Fine grain and a touch of softness.",
            ),
            null,
            "samples/coast_view.jpg",
        ),
        "builtin.summer_reel" to Note(
            "Kodak Vision3 500T Warm",
            mapOf(
                Part.PROFILE to "A colourful base that the white balance then warms.",
                Part.RANGE to "Moderate highlight protection.",
                Part.TONE to "Lower contrast and a gentle highlight roll-off, in place of the original's area-based tone setting.",
                Part.COLOUR to "Muted colour for a nostalgic feel.",
                Part.WHITE_BALANCE to "The original warms daylight with a fluorescent setting; 6500 K with the same shift does the same here.",
                Part.TEXTURE to "Strong, fine grain and soft detail, like motion-picture film.",
                Part.EXPOSURE to "Brighter, as the original suggests.",
            ),
            "Clarity, and the area-based dynamic-range setting (approximated with contrast and roll-off).",
            "samples/river_valley.jpg",
        ),
        "builtin.daylight_neg" to Note(
            "Kodak Portra 160 v2",
            mapOf(
                Part.PROFILE to "Noira's muted chrome-style profile, the closest to the original's base.",
                Part.RANGE to "Moderate highlight protection.",
                Part.TONE to "Lower contrast, in place of the original's area-based tone setting.",
                Part.COLOUR to "Natural colour with light chrome; skin protection keeps faces true.",
                Part.WHITE_BALANCE to "Daylight shifted warm, for a colour-negative cast.",
                Part.TEXTURE to "Fine grain and slightly soft detail, kind to skin.",
                Part.EXPOSURE to "A little brighter, as the original suggests.",
            ),
            "Clarity, and the area-based dynamic-range setting (approximated with contrast).",
            "samples/lake_couple.jpg",
        ),
        "builtin.desert_motel" to Note(
            "Vibrant Arizona",
            mapOf(
                Part.PROFILE to "Muted chrome-style base, so the strong warmth doesn't turn garish.",
                Part.RANGE to "Holds bright desert-like light.",
                Part.TONE to "Lower contrast, in place of the original's area-based tone setting.",
                Part.COLOUR to "Maximum colour for a storybook palette.",
                Part.WHITE_BALANCE to "A cool setting with a very strong red and yellow shift: intensely warm.",
                Part.TEXTURE to "Fine grain and soft detail.",
                Part.EXPOSURE to "Brighter, as the original suggests.",
            ),
            "Clarity, and the area-based dynamic-range setting (approximated with contrast).",
            "onboarding/01.jpg",
        ),
        "builtin.neon_hours" to Note(
            "Fortia Nights",
            mapOf(
                Part.PROFILE to "A colourful base for signs and lights.",
                Part.RANGE to "Fixed DR200 in place of the original's automatic dynamic range.",
                Part.TONE to "Tames bright lamps and keeps shadows dense, in place of the original's night tone mode.",
                Part.COLOUR to "Vivid colour with strong chrome on reds, oranges and blues.",
                Part.WHITE_BALANCE to "Neutralises warm street lighting without making it cold.",
                Part.TEXTURE to "Larger grain and soft detail.",
            ),
            "Automatic dynamic range and the night area-based tone mode (approximated with DR200 and the tone curve).",
            "onboarding/02.jpg",
        ),
    )

    fun of(id: String): Note? = notes[id]

    val ids: Set<String> get() = notes.keys

    /** One step per part, in order, with the value taken from [r]. */
    fun steps(r: Recipe): List<Step> {
        val note = notes[r.id] ?: return emptyList()
        return Part.entries.mapNotNull { part -> note.why[part]?.let { Step(part.label, value(r, part), it) } }
    }

    fun value(r: Recipe, part: Part): String = when (part) {
        Part.PROFILE -> FilmProfiles.byId(r.film.profileId)?.displayName ?: r.film.profileId
        Part.RANGE -> r.dynamicRange.label
        Part.TONE -> buildList {
            if (r.tone.highlights != 0.0) add("Highlights ${signed(r.tone.highlights)}")
            if (r.tone.shadows != 0.0) add("Shadows ${signed(r.tone.shadows)}")
            if (r.tone.contrast != 0.0) add("Contrast ${signed(r.tone.contrast)}")
            r.tone.rolloff?.let { add("Roll-off ${"%.1f".format(it)}") }
        }.ifEmpty { listOf("Neutral") }.joinToString(" · ")
        Part.COLOUR -> buildList {
            add("Colour ${signed(r.color.saturation)}")
            if (r.color.colorChrome > 0) add("Chrome ${strength(r.color.colorChrome)}")
            if (r.color.blueChrome > 0) add("Blue ${strength(r.color.blueChrome)}")
            r.color.skinProtection?.let { add("Skin ${(it * 100).roundToInt()}%") }
        }.joinToString(" · ")
        Part.WHITE_BALANCE -> buildString {
            val wb = r.whiteBalance
            append(if (wb.mode == WbMode.KELVIN) "${wb.kelvin} K" else wb.mode.label)
            if (wb.redShift != 0 || wb.blueShift != 0) append(" · R${shift(wb.redShift)} B${shift(wb.blueShift)}")
        }
        Part.TEXTURE -> buildList {
            add(if (r.texture.grainStrength <= 0) "No grain" else "Grain ${strength(r.texture.grainStrength / 0.65)} · ${if (r.texture.grainSize < 1.1) "small" else "large"}")
            add("Sharpness ${signed(r.texture.sharpness)}")
        }.joinToString(" · ")
        Part.EXPOSURE -> ev(r.exposureBias)
    }

    private fun signed(v: Double) = if (v == 0.0) "0" else "%+.1f".format(v).removeSuffix(".0").replace('-', '−')
    private fun shift(v: Int) = if (v > 0) "+$v" else if (v < 0) "−${-v}" else "0"
    private fun strength(v: Double) = if (v < 0.75) "weak" else "strong"
    private fun ev(v: Double): String {
        if (v == 0.0) return "0 EV"
        val thirds = (abs(v) * 3).roundToInt()
        val whole = thirds / 3
        val frac = when (thirds % 3) { 1 -> "⅓"; 2 -> "⅔"; else -> "" }
        return (if (v > 0) "+" else "−") + (if (whole > 0) "$whole" else "") + frac + " EV"
    }
}
