package com.filmcraft.engine.film

import com.filmcraft.engine.film.HueAnchor.BLUE
import com.filmcraft.engine.film.HueAnchor.CYAN
import com.filmcraft.engine.film.HueAnchor.GREEN
import com.filmcraft.engine.film.HueAnchor.MAGENTA
import com.filmcraft.engine.film.HueAnchor.ORANGE
import com.filmcraft.engine.film.HueAnchor.PURPLE
import com.filmcraft.engine.film.HueAnchor.RED
import com.filmcraft.engine.film.HueAnchor.YELLOW
import com.filmcraft.engine.math.Mat3

/**
 * Built-in film simulation profiles. Parameter values are an initial, original design derived
 * from the published character of each film family (contrast, saturation, hue tendencies).
 * They are expected to be refined against real S25 Ultra captures and reference charts
 * (see docs/KNOWN_LIMITATIONS.md: "Profile tuning").
 */
object FilmProfiles {

    val STANDARD = FilmProfile(
        id = "standard",
        displayName = "Standard",
        family = FilmFamily.NATURAL,
        description = "Balanced all-rounder with clean neutrals and gently lifted colour. Inspired by Provia-type slide film.",
        crosstalk = Mat3.of(1.03, -0.02, -0.01, -0.01, 1.02, -0.01, -0.005, -0.02, 1.025).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(saturation = 1.05),
            ORANGE to HueAdjust(hueShift = -1.0, saturation = 1.02),
            GREEN to HueAdjust(hueShift = -3.0, saturation = 1.04),
            BLUE to HueAdjust(saturation = 1.06, lightness = -0.01),
        ),
        saturation = 1.04,
        contrast = 1.05,
        toe = 0.55,
        rolloff = 0.5,
        hueFidelity = 0.6,
    )

    val TRUE = FilmProfile(
        id = "true",
        displayName = "True",
        family = FilmFamily.NATURAL,
        description = "Faithful colour with slightly firmer tone and accurate skin. Inspired by Reala Ace-type negative film.",
        crosstalk = Mat3.IDENTITY,
        hue = mapOf(
            ORANGE to HueAdjust(saturation = 0.98),
            GREEN to HueAdjust(hueShift = 2.0, saturation = 0.98),
            CYAN to HueAdjust(saturation = 1.02),
        ),
        saturation = 1.0,
        contrast = 1.1,
        toe = 0.55,
        rolloff = 0.55,
        hueFidelity = 0.8,
        skinProtection = 0.7,
    )

    val VIVID = FilmProfile(
        id = "vivid",
        displayName = "Vivid",
        family = FilmFamily.VIVID,
        description = "Dense, saturated colour and deep shadows for landscapes. Inspired by Velvia-type slide film.",
        crosstalk = Mat3.of(1.08, -0.05, -0.03, -0.03, 1.07, -0.04, -0.01, -0.06, 1.07).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(hueShift = -3.0, saturation = 1.15, lightness = -0.02),
            ORANGE to HueAdjust(saturation = 1.06),
            YELLOW to HueAdjust(hueShift = -2.0, saturation = 1.12),
            GREEN to HueAdjust(hueShift = 3.0, saturation = 1.2, lightness = -0.02),
            CYAN to HueAdjust(saturation = 1.12),
            BLUE to HueAdjust(hueShift = 3.0, saturation = 1.18, lightness = -0.04),
            PURPLE to HueAdjust(saturation = 1.1),
            MAGENTA to HueAdjust(saturation = 1.08),
        ),
        saturation = 1.18,
        contrast = 1.2,
        toe = 0.72,
        rolloff = 0.4,
        hueFidelity = 0.5,
        skinProtection = 0.6,
    )

    val SOFT = FilmProfile(
        id = "soft",
        displayName = "Soft",
        family = FilmFamily.SOFT,
        description = "Gentle tonality with luminous skin and soft, clear colour. Inspired by Astia-type slide film.",
        crosstalk = Mat3.of(1.03, -0.02, -0.01, -0.01, 1.03, -0.02, 0.0, -0.03, 1.03).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(saturation = 1.04),
            ORANGE to HueAdjust(hueShift = -2.0, saturation = 0.98, lightness = 0.015),
            YELLOW to HueAdjust(saturation = 1.04),
            GREEN to HueAdjust(saturation = 1.04),
            BLUE to HueAdjust(saturation = 1.08),
        ),
        saturation = 1.06,
        contrast = 0.92,
        toe = 0.4,
        rolloff = 0.72,
        hueFidelity = 0.7,
        highlightTint = Tint(a = 0.002, b = 0.002),
        skinProtection = 0.8,
    )

    val REPORTAGE = FilmProfile(
        id = "reportage",
        displayName = "Reportage",
        family = FilmFamily.DOCUMENTARY,
        description = "Muted, dry colour with firm shadows for documentary work. Inspired by Classic Chrome-type rendering.",
        crosstalk = Mat3.of(1.0, 0.03, -0.03, 0.03, 0.95, 0.02, 0.0, 0.05, 0.95).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(hueShift = 4.0, saturation = 0.86, lightness = -0.01),
            ORANGE to HueAdjust(hueShift = 1.0, saturation = 0.9),
            YELLOW to HueAdjust(hueShift = -4.0, saturation = 0.8),
            GREEN to HueAdjust(hueShift = -10.0, saturation = 0.72, lightness = -0.01),
            CYAN to HueAdjust(hueShift = 4.0, saturation = 0.82),
            BLUE to HueAdjust(hueShift = -8.0, saturation = 0.8, lightness = -0.02),
            PURPLE to HueAdjust(saturation = 0.85),
            MAGENTA to HueAdjust(saturation = 0.85),
        ),
        saturation = 0.86,
        contrast = 1.06,
        toe = 0.68,
        rolloff = 0.5,
        hueFidelity = 0.45,
        shadowTint = Tint(a = -0.003, b = -0.004),
        skinProtection = 0.6,
    )

    val NEGATIVE = FilmProfile(
        id = "negative",
        displayName = "Negative",
        family = FilmFamily.RETRO,
        description = "Hard-edged colour negative look with teal greens, warm highlights and cyan shadows. Inspired by Classic Neg-type rendering.",
        crosstalk = Mat3.of(1.08, -0.05, -0.03, -0.04, 1.06, -0.02, 0.0, -0.08, 1.08).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(hueShift = -4.0, saturation = 1.02, lightness = -0.02),
            ORANGE to HueAdjust(hueShift = 3.0, saturation = 0.92),
            YELLOW to HueAdjust(hueShift = 6.0, saturation = 0.85),
            GREEN to HueAdjust(hueShift = 14.0, saturation = 0.82, lightness = -0.02),
            CYAN to HueAdjust(hueShift = 4.0, saturation = 0.9),
            BLUE to HueAdjust(hueShift = -6.0, saturation = 0.88, lightness = -0.01),
            MAGENTA to HueAdjust(hueShift = -4.0, saturation = 0.95),
        ),
        saturation = 0.92,
        contrast = 1.15,
        toe = 0.7,
        rolloff = 0.38,
        hueFidelity = 0.35,
        highlightTint = Tint(a = 0.002, b = 0.010),
        shadowTint = Tint(a = -0.006, b = -0.006),
        skinProtection = 0.5,
    )

    val MEMORY = FilmProfile(
        id = "memory",
        displayName = "Memory",
        family = FilmFamily.NOSTALGIC,
        description = "Amber-tinted highlights, soft shadows and warm, gentle colour. Inspired by Nostalgic Neg-type rendering.",
        crosstalk = Mat3.of(1.04, -0.02, -0.02, -0.01, 1.03, -0.02, 0.0, -0.03, 1.03).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(hueShift = 3.0, saturation = 1.06),
            ORANGE to HueAdjust(hueShift = 2.0, saturation = 1.04, lightness = 0.01),
            YELLOW to HueAdjust(hueShift = -3.0, saturation = 1.0),
            GREEN to HueAdjust(hueShift = -6.0, saturation = 0.88),
            CYAN to HueAdjust(saturation = 0.88),
            BLUE to HueAdjust(hueShift = -4.0, saturation = 0.9),
        ),
        saturation = 0.98,
        contrast = 0.95,
        toe = 0.38,
        rolloff = 0.75,
        hueFidelity = 0.5,
        highlightTint = Tint(a = 0.006, b = 0.016),
        shadowTint = Tint(a = 0.002, b = -0.002),
        skinProtection = 0.6,
    )

    val CINE = FilmProfile(
        id = "cine",
        displayName = "Cine",
        family = FilmFamily.CINEMATIC,
        description = "Low contrast, restrained saturation and teal-leaning shadows for a motion-picture feel. Inspired by Eterna-type cinema film.",
        crosstalk = Mat3.of(1.0, 0.02, -0.02, 0.02, 0.97, 0.01, 0.0, 0.03, 0.97).normalizedRows(),
        hue = mapOf(
            RED to HueAdjust(saturation = 0.86),
            ORANGE to HueAdjust(saturation = 0.92),
            YELLOW to HueAdjust(hueShift = -3.0, saturation = 0.78),
            GREEN to HueAdjust(hueShift = 10.0, saturation = 0.7),
            CYAN to HueAdjust(saturation = 0.9),
            BLUE to HueAdjust(hueShift = -5.0, saturation = 0.82),
        ),
        saturation = 0.8,
        contrast = 0.84,
        toe = 0.35,
        rolloff = 0.85,
        hueFidelity = 0.6,
        shadowTint = Tint(a = -0.006, b = -0.004),
        highlightTint = Tint(a = 0.002, b = 0.004),
        skinProtection = 0.6,
    )

    val MONO_FINE = FilmProfile(
        id = "mono_fine",
        displayName = "Mono Fine",
        family = FilmFamily.MONOCHROME,
        description = "Fine, smooth monochrome with rich blacks and slight red sensitivity. Inspired by Acros-type black & white film.",
        contrast = 1.1,
        toe = 0.7,
        rolloff = 0.62,
        hueFidelity = 1.0,
        monochrome = MonochromeSpec(0.34, 0.58, 0.08),
    )

    val MONO = FilmProfile(
        id = "mono",
        displayName = "Mono",
        family = FilmFamily.MONOCHROME,
        description = "Neutral black & white with a standard luminance response.",
        contrast = 1.0,
        toe = 0.5,
        rolloff = 0.5,
        hueFidelity = 1.0,
        monochrome = MonochromeSpec(0.2627, 0.6780, 0.0593),
    )

    val MONO_HARD = FilmProfile(
        id = "mono_hard",
        displayName = "Mono Hard",
        family = FilmFamily.MONOCHROME,
        description = "High-contrast black & white with a red-filter response that darkens skies.",
        contrast = 1.38,
        toe = 0.82,
        rolloff = 0.3,
        hueFidelity = 1.0,
        monochrome = MonochromeSpec(0.46, 0.50, 0.04),
    )

    val ALL: List<FilmProfile> = listOf(STANDARD, TRUE, VIVID, SOFT, REPORTAGE, NEGATIVE, MEMORY, CINE, MONO_FINE, MONO, MONO_HARD)

    fun byId(id: String): FilmProfile? = ALL.firstOrNull { it.id == id }
}
