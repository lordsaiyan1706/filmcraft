package com.filmcraft.storage

import com.filmcraft.storage.sources.SourceInfo
import com.filmcraft.storage.sources.SourceStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SourceStoreTest {
    private fun info(i: Int) = SourceInfo("FC_20261211_1005%02d_000".format(i), wallTimeMs = i.toLong(), width = 4, height = 3,
        pipeline = "ISP", appliedDrStops = 1, recipeId = "builtin.standard", recipeName = "Standard")

    @Test fun putGetAndEvictOldestFirst() {
        val dir = Files.createTempDirectory("src").toFile()
        val s = SourceStore(dir, budgetBytes = 3_500)
        repeat(5) { i -> s.put(info(i)) { it.write(ByteArray(1000)) } }
        val kept = s.list().map { it.baseName }
        assertTrue("over budget: ${s.usedBytes()}", s.usedBytes() <= 3_500)
        assertEquals(listOf(info(4).baseName, info(3).baseName, info(2).baseName).take(kept.size), kept)
        assertNull(s.get(info(0).baseName))
        val (file, meta) = s.get(info(4).baseName)!!
        assertEquals(1000L, file.length())
        assertEquals(1, meta.appliedDrStops)
        assertEquals(1000L, meta.bytes)
    }

    @Test fun disabledStoreKeepsNothing() {
        val s = SourceStore(Files.createTempDirectory("src").toFile(), budgetBytes = 0)
        assertNull(s.put(info(1)) { it.write(1) })
        assertTrue(s.list().isEmpty())
    }

    @Test fun baseNameOfAllVersions() {
        assertEquals("FC_20261211_100522_308", SourceStore.baseOf("FC_20261211_100522_308.jpg"))
        assertEquals("FC_20261211_100522_308", SourceStore.baseOf("FC_20261211_100522_308_original.jpg"))
        assertEquals("FC_20261211_100522_308", SourceStore.baseOf("FC_20261211_100522_308_r3.jpg"))
        assertEquals("FC_20261211_100522_308", SourceStore.baseOf("FC_20261211_100522_308.dng"))
        assertNull(SourceStore.baseOf("IMG_1234.jpg"))
        assertNull(SourceStore.baseOf("x_FC_20261211_100522_308.jpg"))
    }

    @Test fun rejectsUnsafeNames() {
        val s = SourceStore(Files.createTempDirectory("src").toFile(), 10_000)
        try { s.put(info(1).copy(baseName = "../evil")) { it.write(1) }; throw AssertionError() } catch (_: IllegalArgumentException) {}
        assertNotNull(s.put(info(1)) { it.write(1) })
    }
}
