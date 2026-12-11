package com.filmcraft.engine

/**
 * Bump whenever a change to the colour engine alters the output for the same parameters.
 * Cached LUTs are keyed on it, so stale looks are never served after an update.
 */
object EngineVersion {
    const val VALUE = 1
}
