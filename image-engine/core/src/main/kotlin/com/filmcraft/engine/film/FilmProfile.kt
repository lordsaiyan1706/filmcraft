package com.filmcraft.engine.film

import com.filmcraft.engine.math.Mat3

/** Hue anchors in Oklab LCh degrees, measured from sRGB primaries/secondaries and sky/skin samples. */
enum class HueAnchor(val degrees: Double) {
    RED(29.0),
    ORANGE(58.0),
    YELLOW(105.0),
    GREEN(142.0),
    CYAN(195.0),
    BLUE(255.0),
    PURPLE(295.0),
    MAGENTA(330.0),
}

/**
 * Adjustment at one hue anchor.
 * @property hueShift degrees to rotate the hue (positive = counter-clockwise, e.g. red -> orange).
 * @property saturation chroma multiplier.
 * @property lightness Oklab L offset applied proportionally to chroma (colours only, not greys).
 */
data class HueAdjust(val hueShift: Double = 0.0, val saturation: Double = 1.0, val lightness: Double = 0.0) {
    companion object { val NEUTRAL = HueAdjust() }
}

enum class FilmFamily { NATURAL, VIVID, SOFT, DOCUMENTARY, RETRO, NOSTALGIC, CINEMATIC, MONOCHROME }

/** Monochrome conversion: spectral weighting of linear Rec.2020 channels plus optional toning. */
data class MonochromeSpec(
    val redWeight: Double,
    val greenWeight: Double,
    val blueWeight: Double,
) {
    fun normalized(): DoubleArray {
        val s = redWeight + greenWeight + blueWeight
        return doubleArrayOf(redWeight / s, greenWeight / s, blueWeight / s)
    }
}

/** Oklab a/b offset used for split toning. */
data class Tint(val a: Double = 0.0, val b: Double = 0.0) {
    companion object { val NONE = Tint() }
}

/**
 * A film simulation profile: an original set of rendering parameters inspired by the general
 * character of a classic film stock. It does not reproduce any manufacturer's proprietary science.
 */
data class FilmProfile(
    val id: String,
    val displayName: String,
    val family: FilmFamily,
    val description: String,
    /** Channel crosstalk in linear Rec.2020 (rows are normalised to keep neutrals neutral). */
    val crosstalk: Mat3 = Mat3.IDENTITY,
    val hue: Map<HueAnchor, HueAdjust> = emptyMap(),
    /** Global chroma multiplier applied after tone. */
    val saturation: Double = 1.0,
    val contrast: Double = 1.0,
    val toe: Double = 0.5,
    val rolloff: Double = 0.5,
    val midOut: Double = com.filmcraft.engine.tone.NEUTRAL_MID_OUT,
    /** 0 = per-channel curve (film-like highlight desaturation), 1 = hue/saturation preserving. */
    val hueFidelity: Double = 0.6,
    val highlightTint: Tint = Tint.NONE,
    val shadowTint: Tint = Tint.NONE,
    val monochrome: MonochromeSpec? = null,
    /** Default skin-tone protection strength 0..1. */
    val skinProtection: Double = 0.5,
) {
    val isMonochrome: Boolean get() = monochrome != null
    fun hueAt(anchor: HueAnchor): HueAdjust = hue[anchor] ?: HueAdjust.NEUTRAL
}
