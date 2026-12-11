package com.filmcraft.engine.hdr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class HdrMode { OFF, AUTO, ON }

/** Exposure facts at the moment of capture (what auto exposure settled on). */
data class ExposureState(
    val iso: Int,
    val exposureNs: Long,
    val isoRange: IntRange,
    val exposureRangeNs: LongRange,
    /** Fraction of the rendered preview that is clipped (0..1). */
    val highlightClip: Double,
    /** Underexposure already applied by the recipe's dynamic range setting. */
    val recipeDrStops: Int,
)

/**
 * A burst for multi-frame merging: [frames] captures at the same manual exposure, [extraStops]
 * darker than auto exposure (on top of the recipe's DR), later lifted back by the engine.
 */
data class BurstPlan(
    val frames: Int,
    val extraStops: Double,
    val iso: Int,
    val exposureNs: Long,
    /** Local tone-mapping strength, 0..1. */
    val localTone: Double,
    val reason: String,
)

/**
 * Decides whether and how to shoot a merge burst. Rules (all bounded by hardware ranges):
 *  - Highlight headroom: AUTO underexposes 1 EV when >0.3% of the frame clips, 2 EV when >2%;
 *    ON always aims for 2 EV. The recipe's DR underexposure counts towards that.
 *  - Noise: more frames the more the image is lifted later and the higher the ISO (max 6).
 *  - Motion: per-frame exposure is capped at 1/15 s; ISO rises instead.
 *  - AUTO skips the burst when there is nothing to gain (no clipping and ISO <= 200).
 */
object HdrPlanner {
    const val MAX_FRAMES = 6
    const val MAX_FRAME_EXPOSURE_NS = 66_666_666L

    fun plan(mode: HdrMode, e: ExposureState): BurstPlan? {
        if (mode == HdrMode.OFF) return null
        val targetStops = when {
            mode == HdrMode.ON -> 2.0
            e.highlightClip > 0.02 -> 2.0
            e.highlightClip > 0.003 -> 1.0
            else -> 0.0
        }
        val extra = max(0.0, targetStops - e.recipeDrStops)
        val totalLift = extra + e.recipeDrStops
        if (mode == HdrMode.AUTO && totalLift == 0.0 && e.iso <= 200) return null

        // Exposure: darker by `extra`, preferring shorter time (less blur), never longer than the cap.
        var t = e.exposureNs / 2.0.pow(extra)
        var iso = e.iso.toDouble()
        if (t > MAX_FRAME_EXPOSURE_NS) { iso *= t / MAX_FRAME_EXPOSURE_NS; t = MAX_FRAME_EXPOSURE_NS.toDouble() }
        if (t < e.exposureRangeNs.first) { iso *= t / e.exposureRangeNs.first; t = e.exposureRangeNs.first.toDouble() }
        if (t > e.exposureRangeNs.last) { iso *= t / e.exposureRangeNs.last; t = e.exposureRangeNs.last.toDouble() }
        val isoClamped = iso.roundToInt().coerceIn(e.isoRange.first, e.isoRange.last)
        // If ISO could not absorb the change, the remaining difference shows as extra (or less) darkening.
        val achievedExtra = extra + kotlin.math.log2(iso / isoClamped)

        val isoBoost = when { isoClamped >= 1600 -> 2; isoClamped >= 640 -> 1; else -> 0 }
        val frames = min(MAX_FRAMES, 3 + (2 * (totalLift)).roundToInt() / 2 + isoBoost).coerceAtLeast(3)
        val localTone = when { totalLift >= 2 -> 0.4; totalLift >= 1 -> 0.3; else -> 0.15 }
        val reason = buildString {
            append(if (targetStops > 0) "highlights ${"%.1f".format(e.highlightClip * 100)}% clipped" else "noise reduction")
            append(", ${"%.1f".format(achievedExtra)} EV darker, ISO $isoClamped")
        }
        return BurstPlan(frames, max(0.0, achievedExtra), isoClamped, t.roundToLong(), localTone, reason)
    }
}
