package com.filmcraft.recipe

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Envelope written to `.fcrecipe` files so they are self-describing. */
@Serializable
data class RecipeFile(
    val format: String = RecipeCodec.FORMAT,
    val schemaVersion: Int = RecipeCodec.CURRENT_SCHEMA,
    val recipes: List<Recipe>,
)

sealed interface DecodeResult {
    data class Success(val recipes: List<Recipe>, val warnings: List<String>) : DecodeResult
    data class Failure(val message: String) : DecodeResult
}

/**
 * JSON serialisation with schema versioning. Older documents are upgraded through [migrations]
 * one version at a time; newer documents are read leniently (unknown fields ignored).
 */
object RecipeCodec {
    const val FORMAT = "filmcraft.recipe"
    const val CURRENT_SCHEMA = 1
    const val FILE_EXTENSION = "fcrecipe"
    const val MIME_TYPE = "application/json"

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
        coerceInputValues = true
    }

    /**
     * Migrations keyed by the version they upgrade *from*. Each receives a recipe JSON object at
     * that version and returns one at version + 1. Version 1 is the first public schema, so the
     * map is empty; it exists so future schema changes stay backward compatible.
     */
    private val migrations: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    fun encode(recipes: List<Recipe>): String = json.encodeToString(RecipeFile.serializer(), RecipeFile(recipes = recipes))
    fun encode(recipe: Recipe): String = encode(listOf(recipe))

    fun decode(text: String): DecodeResult {
        val root: JsonElement = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            return DecodeResult.Failure("Not valid JSON: ${e.message}")
        }
        val warnings = mutableListOf<String>()
        val rawRecipes: List<JsonElement> = when {
            root is JsonObject && root["recipes"] is JsonArray -> {
                val fmt = (root["format"] as? JsonPrimitive)?.content
                if (fmt != null && fmt != FORMAT) return DecodeResult.Failure("Unsupported format '$fmt'")
                root["recipes"] as JsonArray
            }
            root is JsonObject && root["id"] != null -> listOf(root) // bare recipe object
            root is JsonArray -> root
            else -> return DecodeResult.Failure("No recipes found")
        }
        val out = mutableListOf<Recipe>()
        for ((index, el) in rawRecipes.withIndex()) {
            val obj = el as? JsonObject ?: run { warnings += "Entry $index is not an object"; null } ?: continue
            try {
                out += decodeOne(obj, warnings)
            } catch (e: Exception) {
                warnings += "Entry $index could not be read: ${e.message}"
            }
        }
        return if (out.isEmpty()) DecodeResult.Failure(warnings.joinToString("; ").ifEmpty { "No recipes found" })
        else DecodeResult.Success(out, warnings)
    }

    private fun decodeOne(obj: JsonObject, warnings: MutableList<String>): Recipe {
        var version = obj["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 1
        var current = obj
        if (version > CURRENT_SCHEMA) {
            warnings += "Recipe '${obj["name"]?.jsonPrimitive?.content}' uses schema $version (newer than $CURRENT_SCHEMA); unknown settings were ignored"
        }
        while (version < CURRENT_SCHEMA) {
            val m = migrations[version] ?: error("No migration from schema $version")
            current = m(current)
            version++
        }
        val upgraded = JsonObject(current + ("schemaVersion" to JsonPrimitive(CURRENT_SCHEMA)))
        return json.decodeFromJsonElement(Recipe.serializer(), upgraded)
    }

    @Suppress("unused")
    private fun JsonElement.intValue(): Int = jsonPrimitive.int
    @Suppress("unused")
    private fun JsonElement.obj(): JsonObject = jsonObject
}
