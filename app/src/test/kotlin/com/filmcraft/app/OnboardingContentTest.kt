package com.filmcraft.app

import com.filmcraft.app.onboarding.OnboardingContent
import com.filmcraft.recipe.BuiltInRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingContentTest {
    @Test fun showcaseUsesExistingRecipes() {
        assertEquals(OnboardingContent.SHOWCASE_IDS.size, OnboardingContent.showcase.size)
        assertTrue(OnboardingContent.showcase.all { BuiltInRecipes.byId(it.id) != null })
        assertTrue("includes a black & white look", OnboardingContent.showcase.any { OnboardingContent.profileName(it).startsWith("Mono") })
    }

    @Test fun recipeRowsReflectRealValues() {
        val r = OnboardingContent.featured // Kerbside
        val rows = OnboardingContent.rows(r).associateBy { it.label }
        assertEquals(r.dynamicRange.label, rows["Dynamic range"]!!.value)
        assertEquals("-1", rows["Highlights"]!!.value)
        assertEquals("+1.5", rows["Shadows"]!!.value)
        assertEquals("Strong", rows["Colour chrome"]!!.value)
        assertTrue(rows["Grain"]!!.value.startsWith("45"))
        rows.values.mapNotNull { it.bar }.forEach { assertTrue(it in -1f..1f) }
    }

    @Test fun swatchesAreEngineOutputAndLooksDiffer() {
        val standard = OnboardingContent.swatches(BuiltInRecipes.DEFAULT)
        assertEquals(24, standard.size)
        OnboardingContent.showcase.forEach { r ->
            val s = OnboardingContent.swatches(r)
            assertTrue(s.all { px -> px.all { it in 0..255 } })
            assertTrue("${r.name} should look different from Standard", OnboardingContent.differs(standard, s))
        }
        // The mono look renders neutral patches.
        val mono = OnboardingContent.swatches(OnboardingContent.showcase.last())
        assertTrue(mono.all { px -> kotlin.math.abs(px[0] - px[1]) <= 3 && kotlin.math.abs(px[1] - px[2]) <= 3 })
    }
}
