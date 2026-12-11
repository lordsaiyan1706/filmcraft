package com.filmcraft.storage.sources

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.OutputStream

/** What is known about a kept source image (the photo before any recipe was applied). */
@Serializable
data class SourceInfo(
    /** Photo base name, e.g. FC_20261211_100522_308 (shared by all files of one shot). */
    val baseName: String,
    val wallTimeMs: Long,
    val width: Int,
    val height: Int,
    /** "ISP" or "RAW": how the source was developed. */
    val pipeline: String,
    /** DR stops by which the capture was underexposed (the recipe engine lifts them back). */
    val appliedDrStops: Int,
    val recipeId: String,
    val recipeName: String,
    val bytes: Long = 0,
    /** Extra underexposure of an HDR burst (EV), lifted back on re-render. */
    val extraLiftEv: Double = 0.0,
    /** Source pixels are Display P3 (wide colour capture). */
    val wideColor: Boolean = false,
)

/**
 * App-private store of unprocessed renders, so photos can be re-rendered with another recipe
 * later without touching the originals in the gallery. Bounded by [budgetBytes]; the oldest
 * sources are evicted first. A budget of 0 disables keeping (and clears nothing by itself).
 */
class SourceStore(private val dir: File, @Volatile var budgetBytes: Long) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private fun img(base: String) = File(dir, "$base.jpg")
    private fun meta(base: String) = File(dir, "$base.json")

    val enabled: Boolean get() = budgetBytes > 0

    /** Stores a source; [write] writes the JPEG. Returns null when keeping is disabled. */
    fun put(info: SourceInfo, write: (OutputStream) -> Unit): SourceInfo? = synchronized(lock) {
        if (!enabled) return null
        require(BASE_NAME.matches(info.baseName)) { "bad base name ${info.baseName}" }
        dir.mkdirs()
        val tmp = File(dir, "${info.baseName}.jpg.tmp")
        tmp.outputStream().use(write)
        val stored = info.copy(bytes = tmp.length())
        check(tmp.renameTo(img(info.baseName))) { "could not store source" }
        val mtmp = File(dir, "${info.baseName}.json.tmp")
        mtmp.writeText(json.encodeToString(SourceInfo.serializer(), stored))
        check(mtmp.renameTo(meta(info.baseName))) { "could not store source metadata" }
        evict()
        stored
    }

    fun get(base: String): Pair<File, SourceInfo>? = synchronized(lock) {
        val i = img(base); val m = meta(base)
        if (!i.isFile || !m.isFile) return null
        val info = runCatching { json.decodeFromString(SourceInfo.serializer(), m.readText()) }.getOrNull() ?: return null
        i to info
    }

    fun list(): List<SourceInfo> = synchronized(lock) {
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { json.decodeFromString(SourceInfo.serializer(), f.readText()) }.getOrNull() }
            .filter { img(it.baseName).isFile }
            .sortedByDescending { it.wallTimeMs }
    }

    fun usedBytes(): Long = synchronized(lock) { dir.listFiles().orEmpty().sumOf { it.length() } }

    fun delete(base: String) = synchronized(lock) { img(base).delete(); meta(base).delete() }

    fun clear() = synchronized(lock) { dir.listFiles().orEmpty().forEach { it.delete() } }

    /** Removes the oldest sources until the store fits [budgetBytes]. */
    fun evict() = synchronized(lock) {
        var used = usedBytes()
        if (used <= budgetBytes) return
        for (s in list().sortedBy { it.wallTimeMs }) {
            if (used <= budgetBytes) break
            used -= img(s.baseName).length() + meta(s.baseName).length()
            delete(s.baseName)
        }
        // Orphans (e.g. interrupted writes).
        dir.listFiles { f -> f.name.endsWith(".tmp") }.orEmpty().forEach { it.delete() }
    }

    companion object {
        val BASE_NAME = Regex("FC_\\d{8}_\\d{6}_\\d{3}")

        /** Base name of any file of a shot (FC_..._original.jpg, FC_..._r2.jpg, FC_....dng). */
        fun baseOf(displayName: String): String? = BASE_NAME.find(displayName)?.value?.takeIf { displayName.startsWith(it) }
    }
}
