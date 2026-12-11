package com.filmcraft.storage

import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.RecipeCodec
import com.filmcraft.recipe.RecipeOps
import com.filmcraft.recipe.RecipeSource
import com.filmcraft.recipe.ToneSettings
import com.filmcraft.storage.recipes.LutCache
import com.filmcraft.storage.recipes.RecipeStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RecipeStoreTest {
    private fun tmp(): File = Files.createTempDirectory("fc").toFile()
    private var now = 1_000L
    private fun store(dir: File) = RecipeStore(dir) { now++ }

    @Test fun saveReloadAndOrder() {
        val dir = tmp()
        val s = store(dir).apply { load() }
        val a = s.save(RecipeOps.create("A", now = 1))
        val b = s.save(RecipeOps.duplicate(BuiltInRecipes.DEFAULT, now = 2, name = "B").copy(tone = ToneSettings(highlights = 9.0)))
        assertEquals(listOf("B", "A"), s.user.value.map { it.name })
        assertEquals(4.0, s.byId(b.id)!!.tone.highlights, 0.0) // validated on save
        val reloaded = store(dir).apply { load() }
        assertEquals(s.user.value, reloaded.user.value)
        assertEquals(a, reloaded.byId(a.id))
    }

    @Test fun builtInsAreReadOnlyButFavouritable() {
        val dir = tmp()
        val s = store(dir).apply { load() }
        try { s.save(BuiltInRecipes.DEFAULT); throw AssertionError("expected refusal") } catch (_: IllegalArgumentException) {}
        s.toggleFavorite(BuiltInRecipes.DEFAULT.id)
        assertTrue(s.byId(BuiltInRecipes.DEFAULT.id)!!.favorite)
        assertTrue(store(dir).apply { load() }.byId(BuiltInRecipes.DEFAULT.id)!!.favorite)
        s.toggleFavorite(BuiltInRecipes.DEFAULT.id)
        assertFalse(s.byId(BuiltInRecipes.DEFAULT.id)!!.favorite)
    }

    @Test fun deleteAndFavouriteUserRecipe() {
        val s = store(tmp()).apply { load() }
        val r = s.save(RecipeOps.create("Mine", now = 1))
        s.toggleFavorite(r.id)
        assertTrue(s.byId(r.id)!!.favorite)
        s.delete(r.id)
        assertNull(s.byId(r.id))
    }

    @Test fun exportImportRoundTripWithFreshIds() {
        val s = store(tmp()).apply { load() }
        val r = s.save(RecipeOps.create("Shared", now = 1).copy(tone = ToneSettings(shadows = 1.5)))
        val text = s.exportText(listOf(r.id, BuiltInRecipes.DEFAULT.id))
        val other = store(tmp()).apply { load() }
        val res = other.importText(text)
        assertNull(res.error)
        assertEquals(2, res.imported.size)
        assertTrue(res.imported.all { it.source == RecipeSource.IMPORTED })
        // A built-in exported and re-imported becomes an editable copy with a new id.
        assertTrue(res.imported.none { it.id == BuiltInRecipes.DEFAULT.id })
        assertEquals(1.5, other.user.value.first { it.name == "Shared" }.tone.shadows, 0.0)
        // Importing into the same library again does not overwrite: ids collide -> fresh ids.
        val again = s.importText(text)
        assertTrue(again.imported.none { it.id == r.id })
        assertEquals(3, s.user.value.size)
    }

    @Test fun importReportsGarbage() {
        val s = store(tmp()).apply { load() }
        assertNotNull(s.importText("not json").error)
        assertNotNull(s.importText("""{"format":"filmcraft.recipe","schemaVersion":1,"recipes":[]}""").error)
    }

    @Test fun unreadableLibraryIsKeptNotOverwritten() {
        val dir = tmp()
        File(dir, "library.${RecipeCodec.FILE_EXTENSION}").writeText("{broken")
        val s = store(dir).apply { load() }
        assertTrue(s.user.value.isEmpty())
        assertTrue(s.loadWarnings.isNotEmpty())
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("library.unreadable") })
    }

    @Test fun lutCacheRoundTripAndKeying() {
        val dir = tmp()
        val c = LutCache(dir, maxEntries = 2)
        val p1 = ColorParams(profile = FilmProfiles.VIVID)
        val p2 = ColorParams(profile = FilmProfiles.NEGATIVE)
        assertNotEquals(c.key(p1, 17), c.key(p2, 17))
        assertNotEquals(c.key(p1, 17), c.key(p1, 33))
        assertEquals(c.key(p1, 17), c.key(ColorParams(profile = FilmProfiles.VIVID), 17))
        val lut = LutBaker.bake(p1, 17)
        c.put(c.key(p1, 17), lut)
        val back = c.get(c.key(p1, 17), 17)!!
        assertArrayEquals(lut.data, back.data, 0f)
        assertNull(c.get(c.key(p2, 17), 17))
        assertNull(c.get(c.key(p1, 17), 33)) // size mismatch is a miss
        // Pruning keeps the newest entries only.
        c.put("a", Lut3D.identity(2)); Thread.sleep(5); c.put("b", Lut3D.identity(2)); Thread.sleep(5); c.put("c", Lut3D.identity(2))
        assertEquals(2, dir.listFiles { f -> f.name.endsWith(".lut") }!!.size)
    }
}
