package com.filmcraft.app

import com.filmcraft.app.gallery.AlbumEntry
import com.filmcraft.app.gallery.GalleryIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryIndexTest {
    private val a = "FC_20261211_100522_308"
    private val b = "FC_20261211_101000_001"
    private val entries = listOf(
        AlbumEntry("1", "$a.jpg", 100, "image/jpeg"),
        AlbumEntry("2", "${a}_original.jpg", 100, "image/jpeg"),
        AlbumEntry("3", "${a}_isp.jpg", 100, "image/jpeg"),
        AlbumEntry("4", "$a.dng", 100, "image/x-adobe-dng"),
        AlbumEntry("5", "${a}_r1.jpg", 100, "image/jpeg"),
        AlbumEntry("6", "$b.jpg", 200, "image/jpeg"),
    )

    @Test fun groupsShotFilesAndOrdersNewestFirst() {
        val items = GalleryIndex.group(entries)
        assertEquals(listOf("6", "1", "5"), items.map { it.key })
        val main = items.first { it.key == "1" }
        assertEquals("2", main.original); assertEquals("3", main.isp); assertEquals("4", main.dng)
        assertNull(main.rerender)
        assertEquals(1, items.first { it.key == "5" }.rerender)
        assertNull(items.first { it.key == "6" }.dng)
    }

    @Test fun nextRerenderNameNeverOverwrites() {
        assertEquals("${a}_r2.jpg", GalleryIndex.nextRerenderName(a, entries.map { it.name }))
        assertEquals("${b}_r1.jpg", GalleryIndex.nextRerenderName(b, entries.map { it.name }))
    }
}
