package com.filmcraft.app

import com.filmcraft.app.recipes.SampleNotes
import com.filmcraft.recipe.BuiltInRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleNotesTest {
    @Test fun everySampleHasANoteAndNothingElseDoes() {
        assertEquals(BuiltInRecipes.SAMPLES.map { it.id }.toSet(), SampleNotes.ids)
    }

    @Test fun stepsAreReadFromTheRecipe() {
        val r = BuiltInRecipes.byId("builtin.summer_reel")!!
        val steps = SampleNotes.steps(r).associateBy { it.label }
        assertEquals("6500 K · R−6 B+2", steps["White balance"]!!.value)
        assertEquals("DR200", steps["Dynamic range"]!!.value)
        assertEquals("+⅔ EV", steps["Exposure"]!!.value)
        assertTrue(steps["Grain & sharpness"]!!.value.startsWith("Grain strong"))
    }

    @Test fun everyStepHasAReason() {
        BuiltInRecipes.SAMPLES.forEach { r ->
            val steps = SampleNotes.steps(r)
            assertTrue(r.name, steps.size >= 5)
            assertTrue(r.name, steps.all { it.why.isNotBlank() && it.value.isNotBlank() })
        }
    }

    @Test fun everySamplePhotoIsBundled() {
        val assets = java.io.File("src/main/assets")
        BuiltInRecipes.SAMPLES.forEach { r ->
            val photo = SampleNotes.of(r.id)!!.photo
            assertTrue("${r.name}: $photo", java.io.File(assets, photo).isFile)
        }
    }
}
