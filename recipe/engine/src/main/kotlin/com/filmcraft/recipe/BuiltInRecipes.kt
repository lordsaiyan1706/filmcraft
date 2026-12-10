package com.filmcraft.recipe

/**
 * Built-in recipes. Each film profile is available as a plain recipe, plus curated recipes that
 * combine profiles with tone, colour and texture settings. All are original.
 */
object BuiltInRecipes {
    private const val AUTHOR = "FilmCraft"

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

    val ALL: List<Recipe> = profileRecipes + curated

    fun byId(id: String): Recipe? = ALL.firstOrNull { it.id == id }
}
