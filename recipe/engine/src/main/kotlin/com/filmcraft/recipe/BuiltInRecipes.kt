package com.filmcraft.recipe

/**
 * Built-in recipes. Each film profile is available as a plain recipe, plus curated recipes that
 * combine profiles with tone, colour and texture settings. All are original.
 */
object BuiltInRecipes {
    private const val AUTHOR = "Noira"

    private fun builtIn(
        id: String, name: String, description: String, category: RecipeCategory, tags: List<String>,
        profile: String, block: Recipe.() -> Recipe = { this },
    ) = Recipe(
        id = "builtin.$id", name = name, description = description, author = AUTHOR,
        category = category, tags = tags, source = RecipeSource.BUILT_IN, film = FilmSettings(profile),
    ).block()

    val DEFAULT = builtIn("standard", "Standard", "The Standard profile with neutral settings.", RecipeCategory.EVERYDAY, listOf("natural"), "standard")

    private val profileRecipes = listOf(
        DEFAULT,
        builtIn("true", "True", "The True profile with neutral settings.", RecipeCategory.EVERYDAY, listOf("natural", "accurate"), "true"),
        builtIn("vivid", "Vivid", "The Vivid profile with neutral settings.", RecipeCategory.LANDSCAPE, listOf("saturated"), "vivid"),
        builtIn("soft", "Soft", "The Soft profile with neutral settings.", RecipeCategory.PORTRAIT, listOf("skin"), "soft"),
        builtIn("reportage", "Reportage", "The Reportage profile with neutral settings.", RecipeCategory.STREET, listOf("muted"), "reportage"),
        builtIn("negative", "Negative", "The Negative profile with neutral settings.", RecipeCategory.VINTAGE, listOf("film"), "negative"),
        builtIn("memory", "Memory", "The Memory profile with neutral settings.", RecipeCategory.VINTAGE, listOf("warm"), "memory"),
        builtIn("cine", "Cine", "The Cine profile with neutral settings.", RecipeCategory.CINEMATIC, listOf("flat"), "cine"),
        builtIn("mono_fine", "Mono Fine", "The Mono Fine profile with neutral settings.", RecipeCategory.BLACK_AND_WHITE, listOf("monochrome"), "mono_fine"),
        builtIn("mono", "Mono", "The Mono profile with neutral settings.", RecipeCategory.BLACK_AND_WHITE, listOf("monochrome"), "mono"),
        builtIn("mono_hard", "Mono Hard", "The Mono Hard profile with neutral settings.", RecipeCategory.BLACK_AND_WHITE, listOf("monochrome", "contrast"), "mono_hard"),
    )

    private val curated = listOf(
        builtIn("kerbside", "Kerbside", "Dry, contrasty street colour with tight grain and deep shadows.", RecipeCategory.STREET, listOf("street", "gritty"), "reportage") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -1.0, shadows = 1.5),
                color = ColorSettings(saturation = -1.0, colorChrome = 1.0, blueChrome = 0.5),
                texture = TextureSettings(grainStrength = 0.45, grainSize = 0.8, grainRoughness = 0.7, sharpness = 1.0),
                whiteBalance = WhiteBalanceSettings(redShift = 2, blueShift = -3))
        },
        builtIn("golden_hours", "Golden Hours", "Warm, glowing highlights and soft shadows for late light.", RecipeCategory.EVERYDAY, listOf("warm", "sunset"), "memory") {
            copy(dynamicRange = DynamicRange.DR400, tone = ToneSettings(highlights = -1.0, shadows = -0.5, rolloff = 0.8),
                color = ColorSettings(saturation = 1.0, colorChrome = 0.5),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.DAYLIGHT, redShift = 3, blueShift = -4),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 1.2))
        },
        builtIn("portrait_light", "Portrait Light", "Clean, luminous skin with gentle contrast and protected tones.", RecipeCategory.PORTRAIT, listOf("skin", "soft"), "soft") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -1.0, shadows = -1.0, contrast = -1.0),
                color = ColorSettings(saturation = 0.0, skinProtection = 0.95),
                texture = TextureSettings(sharpness = -1.0, grainStrength = 0.15, grainSize = 0.7, grainCharacter = GrainCharacterSetting.FINE))
        },
        builtIn("alpine", "Alpine", "Dense blues and greens with crisp detail for mountains and coasts.", RecipeCategory.LANDSCAPE, listOf("landscape", "sky"), "vivid") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -0.5, shadows = 0.5),
                color = ColorSettings(saturation = 0.0, colorChrome = 0.5, blueChrome = 1.0),
                texture = TextureSettings(sharpness = 1.0, grainCharacter = GrainCharacterSetting.FINE))
        },
        builtIn("concrete", "Concrete", "Neutral, graphic rendering for lines and surfaces.", RecipeCategory.ARCHITECTURE, listOf("architecture", "neutral"), "true") {
            copy(tone = ToneSettings(highlights = 0.5, shadows = 1.0, contrast = 1.0),
                color = ColorSettings(saturation = -2.0, blueChrome = 0.5),
                texture = TextureSettings(sharpness = 2.0))
        },
        builtIn("sodium", "Sodium", "Night colour with controlled highlights, cyan shadows and visible grain.", RecipeCategory.NIGHT, listOf("night", "city"), "negative") {
            copy(dynamicRange = DynamicRange.DR400, tone = ToneSettings(highlights = -2.0, shadows = 0.5, blackPoint = 1.0),
                color = ColorSettings(saturation = -1.0),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.KELVIN, kelvin = 4300, tint = 2, blueShift = 1),
                texture = TextureSettings(grainStrength = 0.6, grainSize = 1.4, grainCharacter = GrainCharacterSetting.PUSHED, chromaGrain = 0.2))
        },
        builtIn("summer_1987", "Summer '87", "Faded blacks, warm cast and soft colour like an old print.", RecipeCategory.VINTAGE, listOf("faded", "retro"), "negative") {
            copy(tone = ToneSettings(highlights = -1.0, shadows = -1.0, blackPoint = -3.0, rolloff = 0.8),
                color = ColorSettings(saturation = -1.0, colorChrome = 0.5),
                whiteBalance = WhiteBalanceSettings(redShift = 3, blueShift = -5),
                texture = TextureSettings(grainStrength = 0.55, grainSize = 1.6, chromaGrain = 0.35, sharpness = -2.0))
        },
        builtIn("anamorphic", "Anamorphic", "Flat, wide-latitude cinema look with teal shadows.", RecipeCategory.CINEMATIC, listOf("cinema", "teal"), "cine") {
            copy(dynamicRange = DynamicRange.DR400, tone = ToneSettings(highlights = -1.0, shadows = 1.0, blackPoint = -1.0),
                color = ColorSettings(saturation = -0.5, hueAdjustments = listOf(HueAdjustment("orange", saturation = 0.2), HueAdjustment("cyan", shift = -5.0, saturation = 0.2))),
                texture = TextureSettings(grainStrength = 0.25, grainSize = 1.0, sharpness = -1.0))
        },
        builtIn("silver_street", "Silver Street", "Punchy black & white with a red-filter sky and coarse grain.", RecipeCategory.BLACK_AND_WHITE, listOf("monochrome", "street"), "mono_hard") {
            copy(tone = ToneSettings(highlights = 1.0, shadows = 2.0),
                texture = TextureSettings(grainStrength = 0.7, grainSize = 1.5, grainRoughness = 0.8, grainCharacter = GrainCharacterSetting.PUSHED, sharpness = 1.0))
        },
        builtIn("selenium", "Selenium", "Smooth monochrome with a cool, slightly purple tone.", RecipeCategory.BLACK_AND_WHITE, listOf("monochrome", "toned"), "mono_fine") {
            copy(tone = ToneSettings(shadows = 1.0), monochrome = MonochromeSettings(warmCool = -2.0, magentaGreen = 1.0),
                texture = TextureSettings(grainStrength = 0.35, grainSize = 0.8, grainCharacter = GrainCharacterSetting.FINE))
        },
        builtIn("everyday_carry", "Everyday Carry", "A dependable, slightly warm colour recipe for anything.", RecipeCategory.EVERYDAY, listOf("versatile"), "standard") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -0.5, shadows = 0.5),
                color = ColorSettings(saturation = 0.5, colorChrome = 0.5, blueChrome = 0.5),
                whiteBalance = WhiteBalanceSettings(redShift = 1, blueShift = -2),
                texture = TextureSettings(grainStrength = 0.2, grainSize = 0.8))
        },
    )

    /**
     * Sample user recipes, shown with the user's own recipes as examples of what can be made.
     * Looks in the spirit of popular in-camera film recipes (bold chrome colour, warm motion-picture
     * stock, soft portrait negative, a very warm desert palette, night colour). Names and values are
     * Noira's own: each setting is translated to this engine's controls, so the results are
     * reinterpretations, not equivalents of any camera's output.
     */
    val SAMPLES: List<Recipe> = listOf(
        builtIn("high_noon", "High Noon", "Bold, dense colour with strong chrome and crisp detail for bright scenes.", RecipeCategory.LANDSCAPE, listOf("saturated", "bold"), "vivid") {
            copy(dynamicRange = DynamicRange.DR400, tone = ToneSettings(highlights = -1.0, shadows = -1.0),
                color = ColorSettings(saturation = 2.0, colorChrome = 1.0),
                whiteBalance = WhiteBalanceSettings(redShift = -2, blueShift = 2),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 0.8, sharpness = 1.0), exposureBias = 0.33)
        },
        builtIn("daily_bright", "Daily Bright", "A gentler bold-colour look for everyday scenes: warm in sun, cooler in shade.", RecipeCategory.EVERYDAY, listOf("versatile", "colourful"), "vivid") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -0.5, shadows = -0.5),
                color = ColorSettings(saturation = 1.0, colorChrome = 0.5),
                whiteBalance = WhiteBalanceSettings(redShift = -1),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 0.8, sharpness = -1.0))
        },
        builtIn("summer_reel", "Summer Reel", "Soft, warm and nostalgic, like motion-picture film through a warming filter.", RecipeCategory.CINEMATIC, listOf("warm", "nostalgic"), "vivid") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(contrast = -1.0, rolloff = 0.8),
                color = ColorSettings(saturation = -2.0),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.KELVIN, kelvin = 6500, redShift = -6, blueShift = 2),
                texture = TextureSettings(grainStrength = 0.65, grainSize = 0.8, sharpness = -2.0), exposureBias = 0.67)
        },
        builtIn("daylight_neg", "Daylight Neg", "Soft, warm colour-negative palette for portraits in daylight.", RecipeCategory.PORTRAIT, listOf("negative", "skin", "warm"), "reportage") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(contrast = -1.0),
                color = ColorSettings(saturation = 0.0, colorChrome = 0.5, blueChrome = 0.5, skinProtection = 0.9),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.DAYLIGHT, redShift = 4, blueShift = -5),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 0.8, sharpness = -1.0), exposureBias = 0.33)
        },
        builtIn("desert_motel", "Desert Motel", "Very warm, saturated, storybook palette. Strong: use it selectively.", RecipeCategory.VINTAGE, listOf("warm", "saturated"), "reportage") {
            copy(dynamicRange = DynamicRange.DR400, tone = ToneSettings(contrast = -1.0),
                color = ColorSettings(saturation = 4.0, blueChrome = 0.5),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.KELVIN, kelvin = 4350, redShift = 6, blueShift = -8),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 0.8, sharpness = -2.0), exposureBias = 0.67)
        },
        builtIn("neon_hours", "Neon Hours", "Vibrant night colour under artificial light, with deep chrome and larger grain.", RecipeCategory.NIGHT, listOf("night", "city", "colourful"), "vivid") {
            copy(dynamicRange = DynamicRange.DR200, tone = ToneSettings(highlights = -1.0, shadows = 0.5),
                color = ColorSettings(saturation = 2.0, colorChrome = 1.0, blueChrome = 1.0),
                whiteBalance = WhiteBalanceSettings(mode = WbMode.KELVIN, kelvin = 3200, redShift = -3, blueShift = 2),
                texture = TextureSettings(grainStrength = 0.3, grainSize = 1.4, sharpness = -2.0))
        },
    )

    val ALL: List<Recipe> = profileRecipes + curated + SAMPLES

    private val sampleIds = SAMPLES.map { it.id }.toSet()

    /** A sample user recipe (shipped with the app, shown in the user-recipes section). */
    fun isSample(id: String): Boolean = id in sampleIds

    fun byId(id: String): Recipe? = ALL.firstOrNull { it.id == id }
}
