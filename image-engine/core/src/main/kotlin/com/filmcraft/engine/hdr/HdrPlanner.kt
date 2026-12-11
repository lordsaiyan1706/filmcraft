package com.filmcraft.engine.hdr

enum class HdrMode { OFF, AUTO, ON }

/**
 * Multi-frame HDR settings for the zero-shutter-lag design (as published for HDR+): the camera
 * streams frames that are darker than normal all the time (highlights stay intact), the viewfinder
 * lifts them back through the look, and the shutter merges frames that were already captured.
 *
 * The darkening is fixed per mode rather than adapted to the scene: the lifted preview hides
 * clipping once the stream is darker, so an adaptive loop would flip back and forth.
 */
object HdrPlanner {
    const val MIN_FRAMES = 2
    const val MAX_FRAMES = 6

    /** Extra underexposure of the stream (on top of the recipe's DR; the total is capped at 2). */
    fun extraStops(mode: HdrMode): Int = when (mode) { HdrMode.OFF -> 0; HdrMode.AUTO -> 1; HdrMode.ON -> 2 }

    /** Frames to merge: more when the image is lifted more and when ISO is higher. */
    fun frames(mode: HdrMode, iso: Int, totalLiftStops: Int): Int {
        if (mode == HdrMode.OFF) return 1
        val base = 3 + totalLiftStops
        val isoBoost = when { iso >= 1600 -> 2; iso >= 640 -> 1; else -> 0 }
        return (base + isoBoost).coerceIn(3, MAX_FRAMES)
    }

    /** Local tone-mapping strength (0..1). */
    fun localTone(mode: HdrMode, totalLiftStops: Int): Double = when (mode) {
        HdrMode.OFF -> 0.0
        HdrMode.AUTO -> if (totalLiftStops >= 2) 0.3 else 0.25
        HdrMode.ON -> 0.4
    }
}
