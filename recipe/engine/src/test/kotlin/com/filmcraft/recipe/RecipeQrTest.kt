package com.filmcraft.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeQrTest {
    @Test fun roundTripsEveryBuiltIn() {
        for (r in BuiltInRecipes.ALL) {
            val payload = RecipeQr.encode(r)
            assertTrue("${r.name}: ${payload.length}", RecipeQr.fits(payload))
            val back = (RecipeCodec.decode(RecipeQr.decode(payload)!!) as DecodeResult.Success).recipes.single()
            assertEquals(r.copy(favorite = false), back)
        }
    }

    @Test fun aRecipeWithManyHueAdjustmentsStillFits() {
        val hues = listOf("red", "orange", "yellow", "green", "cyan", "blue", "purple", "magenta")
            .map { HueAdjustment(it, shift = 12.5, saturation = -0.35, lightness = 0.2) }
        val r = RecipeOps.create("A long recipe name for testing the size", BuiltInRecipes.DEFAULT, 1_700_000_000_000)
            .copy(description = "x".repeat(200), color = ColorSettings(hueAdjustments = hues))
        assertTrue(RecipeQr.fits(RecipeQr.encode(r)))
    }

    @Test fun rejectsOtherCodes() {
        assertNull(RecipeQr.decode("https://example.com"))
        assertNull(RecipeQr.decode(RecipeQr.PREFIX + "not-base64!!"))
        assertNull(RecipeQr.decode(RecipeQr.PREFIX + "AAAA"))
        assertEquals("{\"a\":1}", RecipeQr.decode(" {\"a\":1} "))
    }
}
