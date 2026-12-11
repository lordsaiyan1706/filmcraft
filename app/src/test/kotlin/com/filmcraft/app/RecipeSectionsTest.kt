package com.filmcraft.app

import com.filmcraft.app.recipes.RecipeSections
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.RecipeOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeSectionsTest {
    @Test fun favouritesThenMineThenBuiltInsByCategory() {
        val mine = RecipeOps.create("Mine", now = 1)
        val fav = BuiltInRecipes.ALL[3].copy(favorite = true)
        val lib = BuiltInRecipes.ALL.map { if (it.id == fav.id) fav else it } + mine
        val sections = RecipeSections.of(lib)
        assertEquals("Favourites", sections[0].first)
        assertEquals(listOf(fav.id), sections[0].second.map { it.id })
        // User recipes: the user's own first, then the samples.
        assertEquals(RecipeSections.USER, sections[1].first)
        assertEquals(listOf(mine.id) + BuiltInRecipes.SAMPLES.map { it.id }, sections[1].second.map { it.id })
        // Every other built-in appears exactly once in the category sections.
        val builtInIds = sections.drop(2).flatMap { it.second }.map { it.id }
        assertEquals(BuiltInRecipes.ALL.filterNot { BuiltInRecipes.isSample(it.id) }.map { it.id }.sorted(), builtInIds.sorted())
    }

    @Test fun emptySectionsAreOmitted() {
        val sections = RecipeSections.of(BuiltInRecipes.ALL)
        assertTrue(sections.none { it.first == "Favourites" })
        // The samples alone still make a user-recipes section.
        assertEquals(BuiltInRecipes.SAMPLES.map { it.id }, sections.first { it.first == RecipeSections.USER }.second.map { it.id })
    }
}
