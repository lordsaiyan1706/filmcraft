package com.filmcraft.recipe

import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.film.HueAnchor

data class ValidationIssue(val field: String, val message: String)

data class ValidationResult(val recipe: Recipe, val issues: List<ValidationIssue>) {
    val isClean: Boolean get() = issues.isEmpty()
}

/**
 * Clamps every parameter into its documented range and repairs invalid references. Imported or
 * hand-edited recipes always pass through here before use.
 */
object RecipeValidator {
    fun validate(r: Recipe): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        fun c(field: String, v: Double, lo: Double, hi: Double): Double {
            if (v.isNaN()) { issues += ValidationIssue(field, "not a number, reset to 0"); return 0.0.coerceIn(lo, hi) }
            if (v < lo || v > hi) issues += ValidationIssue(field, "$v outside [$lo, $hi], clamped")
            return v.coerceIn(lo, hi)
        }
        fun ci(field: String, v: Int, lo: Int, hi: Int): Int {
            if (v < lo || v > hi) issues += ValidationIssue(field, "$v outside [$lo, $hi], clamped")
            return v.coerceIn(lo, hi)
        }
        val profileId = if (FilmProfiles.byId(r.film.profileId) == null) {
            issues += ValidationIssue("film.profileId", "unknown profile '${r.film.profileId}', using standard")
            FilmProfiles.STANDARD.id
        } else r.film.profileId
        val name = r.name.trim().ifEmpty { issues += ValidationIssue("name", "empty name"); "Untitled" }.take(MAX_NAME)
        val validHues = HueAnchor.entries.map { it.name.lowercase() }.toSet()
        val hueAdj = r.color.hueAdjustments.filter {
            val ok = it.hue.lowercase() in validHues
            if (!ok) issues += ValidationIssue("color.hueAdjustments", "unknown hue '${it.hue}' removed")
            ok
        }.distinctBy { it.hue.lowercase() }.map {
            it.copy(
                hue = it.hue.lowercase(),
                shift = c("color.hue.${it.hue}.shift", it.shift, -30.0, 30.0),
                saturation = c("color.hue.${it.hue}.saturation", it.saturation, -1.0, 1.0),
                lightness = c("color.hue.${it.hue}.lightness", it.lightness, -1.0, 1.0),
            )
        }
        val fixed = r.copy(
            name = name,
            description = r.description.take(MAX_DESCRIPTION),
            tags = r.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().take(MAX_TAGS),
            film = FilmSettings(profileId),
            whiteBalance = r.whiteBalance.copy(
                kelvin = ci("whiteBalance.kelvin", r.whiteBalance.kelvin, 2000, 12000),
                tint = ci("whiteBalance.tint", r.whiteBalance.tint, -100, 100),
                redShift = ci("whiteBalance.redShift", r.whiteBalance.redShift, -9, 9),
                blueShift = ci("whiteBalance.blueShift", r.whiteBalance.blueShift, -9, 9),
            ),
            tone = ToneSettings(
                highlights = c("tone.highlights", r.tone.highlights, -2.0, 4.0),
                shadows = c("tone.shadows", r.tone.shadows, -2.0, 4.0),
                contrast = c("tone.contrast", r.tone.contrast, -4.0, 4.0),
                blackPoint = c("tone.blackPoint", r.tone.blackPoint, -4.0, 4.0),
                rolloff = r.tone.rolloff?.let { c("tone.rolloff", it, 0.0, 1.0) },
            ),
            color = ColorSettings(
                saturation = c("color.saturation", r.color.saturation, -4.0, 4.0),
                colorChrome = c("color.colorChrome", r.color.colorChrome, 0.0, 1.0),
                blueChrome = c("color.blueChrome", r.color.blueChrome, 0.0, 1.0),
                skinProtection = r.color.skinProtection?.let { c("color.skinProtection", it, 0.0, 1.0) },
                hueAdjustments = hueAdj,
            ),
            texture = r.texture.copy(
                grainStrength = c("texture.grainStrength", r.texture.grainStrength, 0.0, 1.0),
                grainSize = c("texture.grainSize", r.texture.grainSize, 0.5, 3.0),
                grainRoughness = c("texture.grainRoughness", r.texture.grainRoughness, 0.0, 1.0),
                chromaGrain = c("texture.chromaGrain", r.texture.chromaGrain, 0.0, 1.0),
                sharpness = c("texture.sharpness", r.texture.sharpness, -4.0, 4.0),
                noiseReduction = c("texture.noiseReduction", r.texture.noiseReduction, -4.0, 4.0),
            ),
            monochrome = MonochromeSettings(
                warmCool = c("monochrome.warmCool", r.monochrome.warmCool, -4.0, 4.0),
                magentaGreen = c("monochrome.magentaGreen", r.monochrome.magentaGreen, -4.0, 4.0),
            ),
            exposureBias = c("exposureBias", r.exposureBias, -3.0, 3.0),
        )
        return ValidationResult(fixed, issues)
    }

    const val MAX_NAME = 60
    const val MAX_DESCRIPTION = 500
    const val MAX_TAGS = 12
}
