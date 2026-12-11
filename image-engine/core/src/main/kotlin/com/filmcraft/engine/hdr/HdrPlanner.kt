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

    /** Local tone mapping: how much to lift dark regions and how much to hold bright ones. */
    data class ToneStrengths(val lift: Double, val hold: Double)

    /** Default share of shadow lifting relative to highlight holding: HDR mainly protects highlights. */
    const val BASE_LIFT_SHARE = 0.6

    /**
     * Keeps the recipe in charge of the mood: highlights are always held (that is what the burst's
     * headroom is for), but shadow lifting follows the recipe's own shadow intent — less for dark
     * recipes (negative shadows, raised black point), a little more for open-shadow recipes.
     *
     * @param recipeShadows recipe tone.shadows (-2..+4)
     * @param recipeBlackPoint recipe tone.blackPoint (-4 faded .. +4 crushed)
     */
    fun toneStrengths(mode: HdrMode, totalLiftStops: Int, recipeShadows: Double, recipeBlackPoint: Double): ToneStrengths {
        val hold = localTone(mode, totalLiftStops)
        val intent = (1.0 + 0.2 * recipeShadows - 0.15 * maxOf(recipeBlackPoint, 0.0)).coerceIn(0.0, 1.5)
        return ToneStrengths(lift = hold * BASE_LIFT_SHARE * intent, hold = hold)
    }

    /** Local tone-mapping strength (0..1). */
    fun localTone(mode: HdrMode, totalLiftStops: Int): Double = when (mode) {
        HdrMode.OFF -> 0.0
        HdrMode.AUTO -> if (totalLiftStops >= 2) 0.3 else 0.25
        HdrMode.ON -> 0.4
    }
}
