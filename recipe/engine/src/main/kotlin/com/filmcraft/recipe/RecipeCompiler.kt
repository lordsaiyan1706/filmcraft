package com.filmcraft.recipe

import com.filmcraft.engine.color.InputEncoding
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.film.HueAdjust
import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.engine.film.Tint
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.pipeline.GrainCharacter
import com.filmcraft.engine.pipeline.GrainParams
import com.filmcraft.engine.pipeline.SpatialParams
import com.filmcraft.engine.pipeline.WhiteBalanceParams
import com.filmcraft.engine.tone.ToneParams

/**
 * Facts about the capture that the compiled parameters must reflect, so the preview and the final
 * photograph are rendered from exactly the same numbers.
 */
data class RenderContext(
    val inputEncoding: InputEncoding = InputEncoding.SRGB_DISPLAY,
    val inputSpace: RgbColorSpace = RgbColorSpace.SRGB,
    val outputSpace: RgbColorSpace = RgbColorSpace.SRGB,
    /** DR stops actually applied at capture (may be lower than requested; see ExposurePlanner). */
    val appliedDrStops: Int = 0,
    /** Temperature correction that the engine must apply (from [WbPlan.engineCorrection]). */
    val engineWb: WhiteBalanceParams.KelvinCorrection? = null,
    /** Additional underexposure of a merged HDR burst (EV), lifted back like DR stops. */
    val extraLiftEv: Double = 0.0,
)

data class CompiledRecipe(val color: ColorParams, val spatial: SpatialParams)

object RecipeCompiler {
    fun compile(recipe: Recipe, ctx: RenderContext = RenderContext()): CompiledRecipe {
        val r = RecipeValidator.validate(recipe).recipe
        val profile = FilmProfiles.byId(r.film.profileId) ?: FilmProfiles.STANDARD
        val tone = ToneParams(
            baseContrast = profile.contrast,
            contrast = r.tone.contrast / 4.0,
            highlights = r.tone.highlights,
            shadows = r.tone.shadows,
            blackPoint = r.tone.blackPoint / 4.0,
            rolloff = r.tone.rolloff ?: profile.rolloff,
            drStops = ctx.appliedDrStops + ctx.extraLiftEv,
            toe = profile.toe,
            midOut = profile.midOut,
        )
        val hue = r.color.hueAdjustments.mapNotNull { h ->
            val anchor = HueAnchor.entries.firstOrNull { it.name.equals(h.hue, ignoreCase = true) } ?: return@mapNotNull null
            anchor to HueAdjust(hueShift = h.shift, saturation = 1.0 + 0.5 * h.saturation, lightness = 0.06 * h.lightness)
        }.toMap()
        val color = ColorParams(
            profile = profile,
            inputEncoding = ctx.inputEncoding,
            inputSpace = ctx.inputSpace,
            outputSpace = ctx.outputSpace,
            whiteBalance = WhiteBalanceParams(
                kelvinCorrection = ctx.engineWb,
                redShift = r.whiteBalance.redShift.toDouble(),
                blueShift = r.whiteBalance.blueShift.toDouble(),
            ),
            // DR: the capture was made darker by appliedDrStops; restore mid-tones here.
            exposureEv = ctx.appliedDrStops + ctx.extraLiftEv,
            tone = tone,
            saturation = 1.0 + 0.08 * r.color.saturation,
            colorChrome = r.color.colorChrome,
            blueChrome = r.color.blueChrome,
            skinProtection = r.color.skinProtection ?: profile.skinProtection,
            hueOverrides = hue,
            monoToning = Tint(a = 0.0015 * r.monochrome.magentaGreen + 0.0008 * r.monochrome.warmCool, b = 0.004 * r.monochrome.warmCool),
        )
        val spatial = SpatialParams(
            grain = GrainParams(
                strength = r.texture.grainStrength,
                size = r.texture.grainSize,
                roughness = r.texture.grainRoughness,
                chroma = if (profile.isMonochrome) 0.0 else r.texture.chromaGrain,
                character = when (r.texture.grainCharacter) {
                    GrainCharacterSetting.CLASSIC -> GrainCharacter.CLASSIC
                    GrainCharacterSetting.FINE -> GrainCharacter.FINE
                    GrainCharacterSetting.PUSHED -> GrainCharacter.PUSHED
                },
            ),
            sharpness = r.texture.sharpness / 4.0,
        )
        return CompiledRecipe(color, spatial)
    }
}
