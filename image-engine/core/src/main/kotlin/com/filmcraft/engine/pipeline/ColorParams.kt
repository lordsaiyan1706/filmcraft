package com.filmcraft.engine.pipeline

import com.filmcraft.engine.color.InputEncoding
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.film.FilmProfile
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.film.HueAdjust
import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.engine.film.Tint
import com.filmcraft.engine.tone.ToneParams

/**
 * White balance applied inside the engine (on top of whatever the camera HAL did).
 * @property kelvinCorrection when non-null, a Bradford correction from [ref][KelvinCorrection.referenceKelvin]
 *   (the HAL preset that was locked during capture) to the requested temperature/tint.
 * @property redShift / [blueShift] Fujifilm-style WB fine shift, -9..+9.
 */
data class WhiteBalanceParams(
    val kelvinCorrection: KelvinCorrection? = null,
    val redShift: Double = 0.0,
    val blueShift: Double = 0.0,
) {
    data class KelvinCorrection(val referenceKelvin: Double, val targetKelvin: Double, val tint: Double)
}

/**
 * Every point-wise parameter of the colour pipeline, fully resolved (film profile + recipe
 * adjustments + capture state). Spatial effects (grain, sharpening, clarity) are in [SpatialParams].
 */
data class ColorParams(
    val profile: FilmProfile = FilmProfiles.STANDARD,
    val inputEncoding: InputEncoding = InputEncoding.SRGB_DISPLAY,
    val inputSpace: RgbColorSpace = RgbColorSpace.SRGB,
    val outputSpace: RgbColorSpace = RgbColorSpace.SRGB,
    val whiteBalance: WhiteBalanceParams = WhiteBalanceParams(),
    /** Linear exposure gain in stops; includes dynamic-range compensation. */
    val exposureEv: Double = 0.0,
    val tone: ToneParams = ToneParams(),
    /** User saturation multiplier on top of the profile (1 = unchanged). */
    val saturation: Double = 1.0,
    /** Colour chrome strength 0..1. */
    val colorChrome: Double = 0.0,
    /** Blue colour chrome strength 0..1. */
    val blueChrome: Double = 0.0,
    /** Skin-tone protection 0..1. */
    val skinProtection: Double = 0.5,
    /** Selective hue adjustments layered on top of the profile's hue rendering. */
    val hueOverrides: Map<HueAnchor, HueAdjust> = emptyMap(),
    /** Monochrome toning (Oklab a/b at mid-tones); ignored for colour profiles. */
    val monoToning: Tint = Tint.NONE,
) {
    /** Profile hue rendering combined with user selective adjustments. */
    fun combinedHue(anchor: HueAnchor): HueAdjust {
        val p = profile.hueAt(anchor)
        val u = hueOverrides[anchor] ?: return p
        return HueAdjust(p.hueShift + u.hueShift, p.saturation * u.saturation, p.lightness + u.lightness)
    }
}

/** Spatial (neighbourhood) effects. Executed on the GPU after the colour transform. */
data class SpatialParams(
    val grain: GrainParams = GrainParams(),
    /** Sharpening, -1 (soften) .. +1. */
    val sharpness: Double = 0.0,
)

/**
 * Procedural film grain parameters. See [com.filmcraft.engine.grain.GrainModel].
 * @property strength 0..1 overall amplitude.
 * @property size grain cell size in 1/1000ths of the image height (0.5 fine .. 3 coarse).
 * @property roughness 0 = smooth/rounded clumps, 1 = crisp single-scale grain.
 * @property chroma 0..1 colour grain relative to luminance grain.
 * @property character profile of the response curve over luminance.
 */
data class GrainParams(
    val strength: Double = 0.0,
    val size: Double = 1.0,
    val roughness: Double = 0.5,
    val chroma: Double = 0.0,
    val character: GrainCharacter = GrainCharacter.CLASSIC,
)

/** How grain amplitude varies with image lightness. */
enum class GrainCharacter(val shadowWeight: Double, val midWeight: Double, val highlightWeight: Double) {
    /** Strongest in mid-tones, fading in deep shadows and highlights (colour negative). */
    CLASSIC(0.55, 1.0, 0.35),
    /** Even across tones (slide film / fine grain). */
    FINE(0.8, 1.0, 0.6),
    /** Pronounced in shadows (pushed black & white). */
    PUSHED(1.0, 0.9, 0.3),
}
