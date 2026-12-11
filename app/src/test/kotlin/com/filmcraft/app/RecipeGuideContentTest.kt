package com.filmcraft.app

import com.filmcraft.app.guide.RecipeGuideContent
import com.filmcraft.app.guide.RecipeGuideContent.Kind
import com.filmcraft.app.onboarding.OnboardingContent
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.RecipeValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeGuideContentTest {
    private val pages = RecipeGuideContent.pages

    @Test
    fun photoPagesHaveExamplesAndTheLastPageCreates() {
        pages.filter { it.kind == Kind.PHOTO || it.kind == Kind.ZOOM }.forEach { assertTrue(it.title, it.examples.size in 2..4) }
        assertEquals(Kind.CREATE, pages.last().kind)
        // The last page shows the first page's looks as a 2 x 2 grid.
        assertEquals(4, pages.first().examples.size)
    }

    @Test
    fun examplesAreValidRecipes() {
        pages.flatMap { it.examples }.forEach { ex ->
            assertTrue("${ex.label}: ${RecipeValidator.validate(ex.recipe).issues}", RecipeValidator.validate(ex.recipe).isClean)
        }
    }

    /** Each example on a page must look different from the others, or the page shows nothing. */
    @Test
    fun examplesOnAPageVisiblyDiffer() {
        pages.filter { it.kind == Kind.PHOTO }.forEach { page ->
            val sw = page.examples.map { OnboardingContent.swatches(it.recipe) }
            for (i in sw.indices) for (j in i + 1 until sw.size) assertTrue("${page.label} ${page.examples[i].label} vs ${page.examples[j].label}", OnboardingContent.differs(sw[i], sw[j]))
        }
    }

    @Test
    fun newBuiltInsExist() {
        listOf("high_noon", "daily_bright", "summer_reel", "daylight_neg", "desert_motel", "neon_hours").forEach {
            assertTrue(it, BuiltInRecipes.byId("builtin.$it") != null)
        }
    }
}
