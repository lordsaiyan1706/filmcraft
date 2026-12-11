package com.filmcraft.app.guide

import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.ColorSettings
import com.filmcraft.recipe.DynamicRange
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.TextureSettings
import com.filmcraft.recipe.ToneSettings
import com.filmcraft.recipe.WhiteBalanceSettings

/**
 * The recipe guide: one page per group of recipe settings. Each example is a real recipe rendered
 * by the engine, so what the guide shows is what the setting does.
 */
object RecipeGuideContent {
    enum class Kind { PHOTO, ZOOM, RANGE, CREATE }

    data class Example(val label: String, val recipe: Recipe)

    data class Page(val label: String, val title: String, val text: String, val kind: Kind, val examples: List<Example> = emptyList())

    private val base: Recipe = BuiltInRecipes.DEFAULT
    private fun with(t: Recipe.() -> Recipe) = base.t()
    private fun builtIn(id: String, label: String? = null) = BuiltInRecipes.byId(id)?.let { Example(label ?: it.name, it) }

    val pages: List<Page> = listOf(
        Page(
            "RECIPES", "One look,\nevery photo.",
            "A recipe saves a film profile with tone, colour, white balance and grain. The viewfinder and every photo use it.",
            Kind.PHOTO, listOfNotNull(builtIn("builtin.kerbside"), builtIn("builtin.high_noon"), builtIn("builtin.daylight_neg"), builtIn("builtin.selenium")),
        ),
        Page(
            "FILM PROFILE", "Film profile",
            "The starting point: how colour and contrast are rendered before any other setting.",
            Kind.PHOTO, listOfNotNull(builtIn("builtin.standard"), builtIn("builtin.reportage"), builtIn("builtin.memory"), builtIn("builtin.mono")),
        ),
        Page(
            "DYNAMIC RANGE", "Dynamic range",
            "DR200 and DR400 expose one or two stops darker and brighten the mid-tones back, so bright areas keep detail. They need a higher ISO.",
            Kind.RANGE,
        ),
        Page(
            "TONE", "Highlights\n& shadows",
            "Positive values brighten highlights and deepen shadows. Negative values soften both.",
            Kind.PHOTO, listOf(
                Example("−2", with { copy(tone = ToneSettings(highlights = -2.0, shadows = -2.0)) }),
                Example("0", base),
                Example("+2", with { copy(tone = ToneSettings(highlights = 2.0, shadows = 2.0)) }),
            ),
        ),
        Page(
            "COLOUR", "Colour",
            "Overall saturation, from −4 to +4.",
            Kind.PHOTO, listOf(
                Example("−3", with { copy(color = ColorSettings(saturation = -3.0)) }),
                Example("0", base),
                Example("+3", with { copy(color = ColorSettings(saturation = 3.0)) }),
            ),
        ),
        Page(
            "COLOUR CHROME", "Colour chrome",
            "Adds depth to strongly saturated colours instead of making them brighter. Blue does the same for blues.",
            Kind.PHOTO, listOf(
                Example("OFF", base),
                Example("STRONG", with { copy(color = ColorSettings(colorChrome = 1.0)) }),
                Example("+ BLUE", with { copy(color = ColorSettings(colorChrome = 1.0, blueChrome = 1.0)) }),
            ),
        ),
        Page(
            "WHITE BALANCE", "White balance",
            "The mode sets the base. Red and blue shift, −9 to +9, warm or cool it from there.",
            Kind.PHOTO, listOf(
                Example("R−4 B+4", with { copy(whiteBalance = WhiteBalanceSettings(redShift = -4, blueShift = 4)) }),
                Example("0", base),
                Example("R+4 B−4", with { copy(whiteBalance = WhiteBalanceSettings(redShift = 4, blueShift = -4)) }),
            ),
        ),
        Page(
            "GRAIN", "Grain\n& sharpness",
            "Grain strength and size, rendered at full resolution. Sharpness sets how crisp edges are.",
            Kind.ZOOM, listOf(
                Example("OFF", base),
                Example("WEAK · SMALL", with { copy(texture = TextureSettings(grainStrength = 0.3, grainSize = 0.8)) }),
                Example("STRONG · LARGE", with { copy(texture = TextureSettings(grainStrength = 0.7, grainSize = 1.6)) }),
            ),
        ),
        Page(
            "YOUR TURN", "Make your own.",
            "Start from the current look and adjust it on the live viewfinder. Share it as a QR code; scan one to import it.",
            Kind.CREATE,
        ),
    )

    /** Dynamic-range steps for the drawn diagram: label and stops of extra highlight headroom. */
    val ranges: List<Pair<String, Int>> = DynamicRange.entries.map { it.label to it.stops }
}
