package com.filmcraft.recipe

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A film recipe: a named, versioned set of rendering and capture parameters.
 *
 * Compatibility rules (see docs/RECIPE_FORMAT.md):
 *  - Every field has a default, so files written by older versions (missing fields) load.
 *  - Unknown fields are ignored, so files written by newer versions load with what we understand.
 *  - Breaking changes bump [schemaVersion] and add a migration in [RecipeCodec].
 */
@Serializable
data class Recipe(
    val schemaVersion: Int = RecipeCodec.CURRENT_SCHEMA,
    val id: String,
    val name: String,
    val description: String = "",
    val author: String = "",
    val category: RecipeCategory = RecipeCategory.EVERYDAY,
    val tags: List<String> = emptyList(),
    val source: RecipeSource = RecipeSource.USER,
    /** Recipe this one was duplicated/derived from, if any. */
    val parentId: String? = null,
    val favorite: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val film: FilmSettings = FilmSettings(),
    val dynamicRange: DynamicRange = DynamicRange.DR100,
    val whiteBalance: WhiteBalanceSettings = WhiteBalanceSettings(),
    val tone: ToneSettings = ToneSettings(),
    val color: ColorSettings = ColorSettings(),
    val texture: TextureSettings = TextureSettings(),
    val monochrome: MonochromeSettings = MonochromeSettings(),
    /** Exposure bias in EV applied through the camera's AE compensation. */
    val exposureBias: Double = 0.0,
)

@Serializable
enum class RecipeCategory(val label: String) {
    @SerialName("street") STREET("Street"),
    @SerialName("portrait") PORTRAIT("Portraits"),
    @SerialName("landscape") LANDSCAPE("Landscape"),
    @SerialName("architecture") ARCHITECTURE("Architecture"),
    @SerialName("night") NIGHT("Night"),
    @SerialName("vintage") VINTAGE("Vintage"),
    @SerialName("cinematic") CINEMATIC("Cinematic"),
    @SerialName("black_and_white") BLACK_AND_WHITE("Black & White"),
    @SerialName("everyday") EVERYDAY("Everyday"),
}

@Serializable
enum class RecipeSource { @SerialName("built_in") BUILT_IN, @SerialName("user") USER, @SerialName("imported") IMPORTED }

@Serializable
data class FilmSettings(val profileId: String = "standard")

@Serializable
enum class DynamicRange(val stops: Int, val label: String) {
    @SerialName("dr100") DR100(0, "DR100"),
    @SerialName("dr200") DR200(1, "DR200"),
    @SerialName("dr400") DR400(2, "DR400"),
}

@Serializable
enum class WbMode(val label: String, val nominalKelvin: Double?) {
    @SerialName("auto") AUTO("Auto", null),
    @SerialName("daylight") DAYLIGHT("Daylight", 5500.0),
    @SerialName("cloudy") CLOUDY("Cloudy", 6500.0),
    @SerialName("shade") SHADE("Shade", 7500.0),
    @SerialName("tungsten") TUNGSTEN("Tungsten", 3200.0),
    @SerialName("fluorescent") FLUORESCENT("Fluorescent", 4000.0),
    @SerialName("warm_fluorescent") WARM_FLUORESCENT("Warm Fluorescent", 3000.0),
    @SerialName("kelvin") KELVIN("Kelvin", null),
}

@Serializable
data class WhiteBalanceSettings(
    val mode: WbMode = WbMode.AUTO,
    /** Used when [mode] is KELVIN. 2000..12000. */
    val kelvin: Int = 5500,
    /** -100 (green) .. +100 (magenta). Applied in KELVIN mode. */
    val tint: Int = 0,
    /** Fine shift, -9..+9, applied in every mode. */
    val redShift: Int = 0,
    val blueShift: Int = 0,
)

@Serializable
data class ToneSettings(
    /** -2 .. +4 */
    val highlights: Double = 0.0,
    /** -2 .. +4 */
    val shadows: Double = 0.0,
    /** -4 .. +4 */
    val contrast: Double = 0.0,
    /** -4 (faded) .. +4 (crushed) */
    val blackPoint: Double = 0.0,
    /** 0 .. 1; null uses the film profile's roll-off. */
    val rolloff: Double? = null,
)

@Serializable
data class HueAdjustment(
    /** One of [com.filmcraft.engine.film.HueAnchor] names, lower case. */
    val hue: String,
    /** -30 .. +30 degrees */
    val shift: Double = 0.0,
    /** -1 .. +1 (relative chroma change) */
    val saturation: Double = 0.0,
    /** -1 .. +1 */
    val lightness: Double = 0.0,
)

@Serializable
data class ColorSettings(
    /** -4 .. +4 */
    val saturation: Double = 0.0,
    /** 0 .. 1 (0 = off, 0.5 = weak, 1 = strong) */
    val colorChrome: Double = 0.0,
    /** 0 .. 1 */
    val blueChrome: Double = 0.0,
    /** 0 .. 1; null uses the profile default. */
    val skinProtection: Double? = null,
    val hueAdjustments: List<HueAdjustment> = emptyList(),
)

@Serializable
enum class GrainCharacterSetting { @SerialName("classic") CLASSIC, @SerialName("fine") FINE, @SerialName("pushed") PUSHED }

@Serializable
data class TextureSettings(
    /** 0 .. 1 */
    val grainStrength: Double = 0.0,
    /** 0.5 .. 3 (grain cell, 1/1000ths of image height) */
    val grainSize: Double = 1.0,
    /** 0 .. 1 */
    val grainRoughness: Double = 0.5,
    /** 0 .. 1 */
    val chromaGrain: Double = 0.0,
    val grainCharacter: GrainCharacterSetting = GrainCharacterSetting.CLASSIC,
    /** -4 .. +4 */
    val sharpness: Double = 0.0,
    /** -4 .. +4, mapped to the camera's noise-reduction mode. */
    val noiseReduction: Double = 0.0,
)

@Serializable
data class MonochromeSettings(
    /** -4 (cool) .. +4 (warm) */
    val warmCool: Double = 0.0,
    /** -4 (green) .. +4 (magenta) */
    val magentaGreen: Double = 0.0,
)
