package com.filmcraft.recipe

import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.ColorPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTest {
    private val sample = BuiltInRecipes.byId("builtin.kerbside")!!

    private fun decodeOk(text: String): DecodeResult.Success {
        val r = RecipeCodec.decode(text)
        assertTrue("expected success, got $r", r is DecodeResult.Success)
        return r as DecodeResult.Success
    }

    @Test fun roundTripPreservesEveryField() {
        val text = RecipeCodec.encode(sample)
        val back = decodeOk(text).recipes.single()
        assertEquals(sample, back)
        assertTrue(text.contains("\"format\": \"filmcraft.recipe\""))
    }

    @Test fun allBuiltInsRoundTripAndAreValid() {
        val back = decodeOk(RecipeCodec.encode(BuiltInRecipes.ALL)).recipes
        assertEquals(BuiltInRecipes.ALL, back)
        for (r in BuiltInRecipes.ALL) assertTrue("${r.id}: ${RecipeValidator.validate(r).issues}", RecipeValidator.validate(r).isClean)
        assertEquals(BuiltInRecipes.ALL.size, BuiltInRecipes.ALL.map { it.id }.toSet().size)
    }

    @Test fun missingFieldsUseDefaults() {
        val r = decodeOk("""{"id":"x","name":"Minimal"}""").recipes.single()
        assertEquals("standard", r.film.profileId)
        assertEquals(DynamicRange.DR100, r.dynamicRange)
        assertEquals(RecipeCodec.CURRENT_SCHEMA, r.schemaVersion)
    }

    @Test fun newerSchemaWithUnknownFieldsStillLoads() {
        val text = """
            {"format":"filmcraft.recipe","schemaVersion":7,"recipes":[
              {"schemaVersion":7,"id":"future","name":"From the future","film":{"profileId":"vivid","newKnob":3},
               "halation":{"strength":0.4},"tone":{"highlights":1.0,"curvePoints":[1,2,3]}}
            ]}
        """.trimIndent()
        val res = decodeOk(text)
        val r = res.recipes.single()
        assertEquals("vivid", r.film.profileId)
        assertEquals(1.0, r.tone.highlights, 0.0)
        assertTrue(res.warnings.any { it.contains("newer") })
    }

    @Test fun unknownEnumValueFallsBackToDefault() {
        val r = decodeOk("""{"id":"x","name":"n","dynamicRange":"dr800","category":"astro"}""").recipes.single()
        assertEquals(DynamicRange.DR100, r.dynamicRange)
        assertEquals(RecipeCategory.EVERYDAY, r.category)
    }

    @Test fun invalidInputsFailGracefully() {
        assertTrue(RecipeCodec.decode("not json") is DecodeResult.Failure)
        assertTrue(RecipeCodec.decode("""{"format":"other.app","recipes":[]}""") is DecodeResult.Failure)
        assertTrue(RecipeCodec.decode("""{"hello":1}""") is DecodeResult.Failure)
        // One bad entry does not reject the others.
        val res = decodeOk("""[{"id":"a","name":"ok"}, 42, {"name":"missing id"}]""")
        assertEquals(1, res.recipes.size)
        assertEquals(2, res.warnings.size)
    }

    @Test fun validatorClampsAndRepairs() {
        val bad = sample.copy(
            name = "  ", film = FilmSettings("does_not_exist"),
            tone = ToneSettings(highlights = 9.0, shadows = -5.0, contrast = Double.NaN),
            whiteBalance = WhiteBalanceSettings(kelvin = 50000, redShift = 20),
            color = ColorSettings(hueAdjustments = listOf(HueAdjustment("ultraviolet", 1.0), HueAdjustment("BLUE", shift = 90.0))),
        )
        val v = RecipeValidator.validate(bad)
        assertEquals("standard", v.recipe.film.profileId)
        assertEquals(4.0, v.recipe.tone.highlights, 0.0)
        assertEquals(-2.0, v.recipe.tone.shadows, 0.0)
        assertEquals(0.0, v.recipe.tone.contrast, 0.0)
        assertEquals(12000, v.recipe.whiteBalance.kelvin)
        assertEquals(9, v.recipe.whiteBalance.redShift)
        assertEquals(listOf("blue"), v.recipe.color.hueAdjustments.map { it.hue })
        assertEquals(30.0, v.recipe.color.hueAdjustments.single().shift, 0.0)
        assertEquals("Untitled", v.recipe.name)
        assertTrue(v.issues.size >= 7)
    }

    @Test fun editingABuiltInCreatesACopy() {
        val copy = RecipeOps.duplicate(BuiltInRecipes.DEFAULT, now = 10)
        assertNotEquals(BuiltInRecipes.DEFAULT.id, copy.id)
        assertEquals(BuiltInRecipes.DEFAULT.id, copy.parentId)
        assertEquals(RecipeSource.USER, copy.source)
        assertFalse(RecipeOps.isEditable(BuiltInRecipes.DEFAULT))
        assertTrue(RecipeOps.isEditable(copy))
    }

    @Test fun importAssignsFreshIdsOnCollision() {
        val incoming = listOf(sample, sample.copy(id = "unique"))
        val prepared = RecipeOps.prepareImport(incoming, existingIds = setOf(sample.id), now = 5)
        assertNotEquals(sample.id, prepared[0].id)
        assertEquals("unique", prepared[1].id)
        assertTrue(prepared.all { it.source == RecipeSource.IMPORTED })
    }

    @Test fun compilerAppliesDynamicRangeAndMapping() {
        val c = RecipeCompiler.compile(sample, RenderContext(appliedDrStops = 1))
        assertEquals(1.0, c.color.exposureEv, 0.0)
        assertEquals(1.0, c.color.tone.drStops, 0.0)
        assertEquals(1.0 - 0.08, c.color.saturation, 1e-9)
        assertEquals(0.45, c.spatial.grain.strength, 0.0)
        assertEquals(0.25, c.spatial.sharpness, 1e-9)
        assertEquals("reportage", c.color.profile.id)
    }

    @Test fun monochromeRecipesDropChromaGrain() {
        val r = BuiltInRecipes.byId("builtin.silver_street")!!.copy(texture = TextureSettings(chromaGrain = 1.0))
        assertEquals(0.0, RecipeCompiler.compile(r).spatial.grain.chroma, 0.0)
    }

    @Test fun everyBuiltInCompilesAndRenders() {
        for (r in BuiltInRecipes.ALL) {
            val c = RecipeCompiler.compile(r, RenderContext(appliedDrStops = r.dynamicRange.stops))
            val out = ColorPipeline(c.color).process(0.5, 0.4, 0.3)
            assertTrue(r.id, out.all { it in 0.0..1.0 })
            LutBaker.bake(c.color, size = 9)
        }
    }

    @Test fun whiteBalancePlanning() {
        val full = WbHalSupport(HalAwb.entries.toSet() - HalAwb.CCT, cctRange = 2000.0..10000.0)
        val minimal = WbHalSupport(setOf(HalAwb.AUTO, HalAwb.DAYLIGHT))
        val none = WbHalSupport(setOf(HalAwb.AUTO))

        assertEquals(WbPlan(HalAwb.AUTO), WhiteBalancePlanner.plan(WhiteBalanceSettings(), full))
        assertEquals(WbPlan(HalAwb.SHADE), WhiteBalancePlanner.plan(WhiteBalanceSettings(WbMode.SHADE), full))
        val k = WhiteBalancePlanner.plan(WhiteBalanceSettings(WbMode.KELVIN, kelvin = 4300, tint = 5), full)
        assertEquals(HalAwb.CCT, k.halAwb); assertEquals(4300.0, k.halKelvin!!, 0.0); assertNull(k.engineCorrection)

        val viaEngine = WhiteBalancePlanner.plan(WhiteBalanceSettings(WbMode.SHADE), minimal)
        assertEquals(HalAwb.DAYLIGHT, viaEngine.halAwb)
        assertEquals(7500.0, viaEngine.engineCorrection!!.targetKelvin, 0.0)
        assertTrue(viaEngine.approximate)

        val kOutOfRange = WhiteBalancePlanner.plan(WhiteBalanceSettings(WbMode.KELVIN, kelvin = 11000), full)
        assertEquals(HalAwb.DAYLIGHT, kOutOfRange.halAwb)

        val impossible = WhiteBalancePlanner.plan(WhiteBalanceSettings(WbMode.KELVIN, kelvin = 3000), none)
        assertEquals(HalAwb.AUTO, impossible.halAwb); assertTrue(impossible.approximate)
    }
}
