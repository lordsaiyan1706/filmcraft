package com.filmcraft.recipe

import java.util.UUID

/** Pure operations on recipes. Persistence lives in the storage module. */
object RecipeOps {
    fun newId(): String = UUID.randomUUID().toString()

    fun create(name: String, base: Recipe = BuiltInRecipes.DEFAULT, now: Long): Recipe =
        base.copy(
            id = newId(), name = name, source = RecipeSource.USER, parentId = base.id,
            author = "", favorite = false, createdAt = now, updatedAt = now,
        )

    /** Copy used when the user edits a built-in recipe: the original is never modified. */
    fun duplicate(r: Recipe, now: Long, name: String = "${r.name} copy"): Recipe =
        r.copy(id = newId(), name = name, source = RecipeSource.USER, parentId = r.id, favorite = false, createdAt = now, updatedAt = now)

    fun rename(r: Recipe, name: String, now: Long): Recipe = r.copy(name = name.trim().take(RecipeValidator.MAX_NAME), updatedAt = now)

    fun toggleFavorite(r: Recipe): Recipe = r.copy(favorite = !r.favorite)

    /** Imported recipes get fresh ids when they collide with existing ones. */
    fun prepareImport(incoming: List<Recipe>, existingIds: Set<String>, now: Long): List<Recipe> =
        incoming.map { RecipeValidator.validate(it).recipe }.map {
            val id = if (it.id in existingIds || it.id.isBlank()) newId() else it.id
            it.copy(id = id, source = RecipeSource.IMPORTED, favorite = false, createdAt = now, updatedAt = now)
        }

    fun isEditable(r: Recipe): Boolean = r.source != RecipeSource.BUILT_IN
}
