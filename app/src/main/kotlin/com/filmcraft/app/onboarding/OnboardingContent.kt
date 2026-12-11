package com.filmcraft.app.onboarding

import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.pipeline.ColorPipeline
import com.filmcraft.engine.reference.ReferencePatches
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.recipe.WbMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the introduction shows. Everything is derived from the app's real recipes and engine:
 * no invented features, values or screenshots.
 */
object OnboardingContent {
    /** Looks showcased on the film page: street, warm, vintage, cinematic, black & white. */
    val SHOWCASE_IDS = listOf("builtin.kerbside", "builtin.golden_hours", "builtin.summer_1987", "builtin.anamorphic", "builtin.silver_street")

    val showcase: List<Recipe> get() = SHOWCASE_IDS.mapNotNull { BuiltInRecipes.byId(it) }

    /** The recipe the "Make it yours" page dissects, and the "after" of the comparison. */
    val featured: Recipe get() = showcase.first()

    fun profileName(r: Recipe): String = FilmProfiles.byId(r.film.profileId)?.displayName ?: r.film.profileId

    /**
     * One row of the recipe page. [bar] is the value on its slider range as -1..1 (bipolar) or
     * 0..1 (unipolar), for a small proportional track; null for text-only rows.
     */
    data class ParamRow(val label: String, val value: String, val bar: Float?, val bipolar: Boolean)

    fun rows(r: Recipe): List<ParamRow> {
        fun signed(v: Double) = if (v == 0.0) "0" else "%+.1f".format(v).removeSuffix(".0")
        val wb = r.whiteBalance
        val wbText = buildString {
            append(if (wb.mode == WbMode.KELVIN) "${wb.kelvin}K" else wb.mode.label)
            if (wb.redShift != 0 || wb.blueShift != 0) append("  R${if (wb.redShift >= 0) "+" else ""}${wb.redShift}  B${if (wb.blueShift >= 0) "+" else ""}${wb.blueShift}")
        }
        fun strength(v: Double) = when { v <= 0.0 -> "Off"; v < 0.75 -> "Weak"; else -> "Strong" }
        return listOf(
            ParamRow("Film simulation", profileName(r), null, false),
            ParamRow("Dynamic range", r.dynamicRange.label, null, false),
            ParamRow("Highlights", signed(r.tone.highlights), (r.tone.highlights / 4).toFloat().coerceIn(-1f, 1f), true),
            ParamRow("Shadows", signed(r.tone.shadows), (r.tone.shadows / 4).toFloat().coerceIn(-1f, 1f), true),
            ParamRow("Colour", signed(r.color.saturation), (r.color.saturation / 4).toFloat(), true),
            ParamRow("Colour chrome", strength(r.color.colorChrome), r.color.colorChrome.toFloat(), false),
            ParamRow(
                "Grain", if (r.texture.grainStrength <= 0) "Off" else "${(r.texture.grainStrength * 100).roundToInt()} · ${if (r.texture.grainSize < 1) "small" else "large"}",
                r.texture.grainStrength.toFloat(), false,
            ),
            ParamRow("White balance", wbText, null, false),
        )
    }

    /** sRGB 0..255 triples of the colour-checker patches. */
    val checkerInput: List<IntArray> get() = ReferencePatches.CHECKER.map { intArrayOf(it.r, it.g, it.b) }

    /**
     * The colour-checker patches rendered by the real engine with [r]'s colour (DR100 context):
     * an honest picture of the look when no photograph is available.
     */
    fun swatches(r: Recipe): List<IntArray> {
        val pipe = ColorPipeline(RecipeCompiler.compile(r).color)
        return ReferencePatches.CHECKER.map { p ->
            val o = pipe.run(p.encoded())
            IntArray(3) { (o[it] * 255).roundToInt().coerceIn(0, 255) }
        }
    }

    /** True when two swatch sets visibly differ (sanity for the comparison page). */
    fun differs(a: List<IntArray>, b: List<IntArray>): Boolean = a.indices.any { i -> (0..2).any { c -> abs(a[i][c] - b[i][c]) > 6 } }
}
