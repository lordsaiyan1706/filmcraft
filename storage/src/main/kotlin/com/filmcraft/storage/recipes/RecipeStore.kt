package com.filmcraft.storage.recipes

import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.DecodeResult
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCodec
import com.filmcraft.recipe.RecipeOps
import com.filmcraft.recipe.RecipeSource
import com.filmcraft.recipe.RecipeValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Result of importing a recipe file. */
data class ImportResult(val imported: List<Recipe>, val warnings: List<String>, val error: String? = null)

/**
 * The recipe library: built-in recipes (read-only) plus the user's own, stored as one versioned
 * `.fcrecipe` document in app storage. The same codec reads imports, so the on-disk format,
 * the export format and backward compatibility are one thing.
 *
 * Why a JSON document and not a database: recipes are small, edited one at a time, and already
 * have a versioned, migrating, validated codec; a table schema would duplicate it.
 *
 * Writes are atomic (temp file + rename). Built-in recipes can be favourited; that state is
 * stored as a list of ids next to the user recipes. Not thread-safe across processes; callers
 * use it from one process and serialise writes through [lock].
 */
class RecipeStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val file get() = File(dir, "library.${RecipeCodec.FILE_EXTENSION}")
    private val favFile get() = File(dir, "favorites.txt")

    private val _user = MutableStateFlow<List<Recipe>>(emptyList())
    /** The user's own and imported recipes, most recently updated first. */
    val user: StateFlow<List<Recipe>> = _user.asStateFlow()

    private val _favoriteBuiltIns = MutableStateFlow<Set<String>>(emptySet())
    val favoriteBuiltIns: StateFlow<Set<String>> = _favoriteBuiltIns.asStateFlow()

    /** Warnings from the last load (e.g. a recipe that needed clamping). */
    var loadWarnings: List<String> = emptyList()
        private set

    @Volatile private var loaded = false

    /** Loads once (call from a background thread). */
    fun ensureLoaded() { if (!loaded) synchronized(lock) { if (!loaded) { load(); } } }

    fun load() = synchronized(lock) {
        loaded = true
        val f = file
        _user.value = if (f.isFile) {
            when (val r = RecipeCodec.decode(f.readText())) {
                is DecodeResult.Success -> { loadWarnings = r.warnings; sorted(r.recipes.filter { it.source != RecipeSource.BUILT_IN }) }
                is DecodeResult.Failure -> {
                    // Keep the unreadable file for inspection instead of overwriting it.
                    f.copyTo(File(dir, "library.unreadable-${clock()}.${RecipeCodec.FILE_EXTENSION}"), overwrite = true)
                    loadWarnings = listOf("Recipe library could not be read (${r.message}); a copy was kept.")
                    emptyList()
                }
            }
        } else emptyList()
        _favoriteBuiltIns.value = if (favFile.isFile) favFile.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() else emptySet()
    }

    /** Built-ins first by their own order, then user recipes. */
    fun all(): List<Recipe> = BuiltInRecipes.ALL.map { it.copy(favorite = it.id in _favoriteBuiltIns.value) } + _user.value

    fun byId(id: String): Recipe? =
        _user.value.firstOrNull { it.id == id } ?: BuiltInRecipes.byId(id)?.let { it.copy(favorite = it.id in _favoriteBuiltIns.value) }

    /** Saves a user recipe (insert or replace). Built-in ids are refused. */
    fun save(recipe: Recipe): Recipe = synchronized(lock) {
        require(BuiltInRecipes.byId(recipe.id) == null) { "Built-in recipes are read-only" }
        val fixed = RecipeValidator.validate(recipe).recipe.let {
            it.copy(source = if (it.source == RecipeSource.BUILT_IN) RecipeSource.USER else it.source, updatedAt = clock())
        }
        write(sorted(_user.value.filter { it.id != fixed.id } + fixed))
        fixed
    }

    fun delete(id: String) = synchronized(lock) {
        if (_user.value.any { it.id == id }) write(_user.value.filter { it.id != id })
    }

    fun toggleFavorite(id: String) = synchronized(lock) {
        val u = _user.value.firstOrNull { it.id == id }
        if (u != null) {
            write(_user.value.map { if (it.id == id) RecipeOps.toggleFavorite(it) else it })
        } else if (BuiltInRecipes.byId(id) != null) {
            val set = _favoriteBuiltIns.value.let { if (id in it) it - id else it + id }
            dir.mkdirs()
            atomicWrite(favFile, set.sorted().joinToString("\n"))
            _favoriteBuiltIns.value = set
        }
    }

    fun importText(text: String): ImportResult = synchronized(lock) {
        when (val r = RecipeCodec.decode(text)) {
            is DecodeResult.Failure -> ImportResult(emptyList(), emptyList(), r.message)
            is DecodeResult.Success -> {
                if (r.recipes.isEmpty()) return ImportResult(emptyList(), r.warnings, "The file contains no recipes")
                val existing = (_user.value.map { it.id } + BuiltInRecipes.ALL.map { it.id }).toSet()
                val incoming = RecipeOps.prepareImport(r.recipes, existing, clock())
                write(sorted(_user.value + incoming))
                ImportResult(incoming, r.warnings)
            }
        }
    }

    fun exportText(ids: Collection<String>): String = RecipeCodec.encode(ids.mapNotNull { byId(it) }.map { it.copy(favorite = false) })

    private fun write(list: List<Recipe>) {
        dir.mkdirs()
        atomicWrite(file, RecipeCodec.encode(list))
        _user.value = sorted(list)
    }

    private fun atomicWrite(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "Could not write ${target.name}" }
        }
    }

    private fun sorted(list: List<Recipe>) = list.sortedByDescending { it.updatedAt }
}
