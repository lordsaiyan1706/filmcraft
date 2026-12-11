package com.filmcraft.app.gallery

import com.filmcraft.storage.sources.SourceStore

/** One MediaStore entry of the app's album. [K] is the item key (a Uri in the app, a String in tests). */
data class AlbumEntry<K>(val key: K, val name: String, val dateTaken: Long, val mime: String)

/**
 * A photo as shown in the gallery: a FilmCraft JPEG (the recipe render or a re-render) plus the
 * other files of the same shot.
 */
data class GalleryItem<K>(
    val key: K,
    val name: String,
    val baseName: String?,
    val dateTaken: Long,
    /** Camera image without recipe (_original). */
    val original: K?,
    /** RAW development beta: camera-processed comparison (_isp). */
    val isp: K?,
    val dng: K?,
    /** Re-render number (_rN), or null for the capture render. */
    val rerender: Int?,
)

object GalleryIndex {
    private val RERENDER = Regex("_r(\\d+)\\.jpg$")

    fun <K> group(entries: List<AlbumEntry<K>>): List<GalleryItem<K>> {
        val byBase = entries.groupBy { SourceStore.baseOf(it.name) }
        return entries
            .filter { it.mime == "image/jpeg" && !it.name.endsWith("_original.jpg") && !it.name.endsWith("_isp.jpg") }
            .map { e ->
                val base = SourceStore.baseOf(e.name)
                val siblings = if (base != null) byBase[base].orEmpty() else emptyList()
                GalleryItem(
                    key = e.key, name = e.name, baseName = base, dateTaken = e.dateTaken,
                    original = siblings.firstOrNull { it.name.endsWith("_original.jpg") }?.key,
                    isp = siblings.firstOrNull { it.name.endsWith("_isp.jpg") }?.key,
                    dng = siblings.firstOrNull { it.name.endsWith(".dng") }?.key,
                    rerender = RERENDER.find(e.name)?.groupValues?.get(1)?.toIntOrNull(),
                )
            }
            .sortedWith(compareByDescending<GalleryItem<K>> { it.dateTaken }.thenBy { it.rerender ?: 0 })
    }

    /** Next free re-render file name for [base] given the album's names. */
    fun nextRerenderName(base: String, names: Collection<String>): String {
        val used = names.mapNotNull { n -> if (n.startsWith(base)) RERENDER.find(n)?.groupValues?.get(1)?.toIntOrNull() else null }
        return "${base}_r${(used.maxOrNull() ?: 0) + 1}.jpg"
    }
}
