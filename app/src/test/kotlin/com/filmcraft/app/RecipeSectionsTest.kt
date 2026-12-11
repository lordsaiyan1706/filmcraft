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
        assertEquals("My recipes", sections[1].first)
        assertEquals(listOf(mine.id), sections[1].second.map { it.id })
        // Every built-in appears exactly once in the category sections.
        val builtInIds = sections.drop(2).flatMap { it.second }.map { it.id }
        assertEquals(BuiltInRecipes.ALL.map { it.id }.sorted(), builtInIds.sorted())
    }

    @Test fun emptySectionsAreOmitted() {
        val sections = RecipeSections.of(BuiltInRecipes.ALL)
        assertTrue(sections.none { it.first == "Favourites" || it.first == "My recipes" })
    }
}
