package com.filmcraft.camera.capabilities

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** How a lens option is reached. */
@Serializable
enum class LensStrategy {
    /** The sensor's camera id is in the id list: open it directly. Full per-sensor control. */
    DIRECT,
    /** Reached through a logical multi-camera with CONTROL_ZOOM_RATIO; the HAL picks the sensor. */
    LOGICAL_ZOOM,
}

@Serializable
data class LensOption(
    /** Stable key, e.g. "back:1.0". */
    val key: String,
    val facing: Facing,
    /** Short label shown on the lens selector, e.g. "0.6", "1", "3", "5". */
    val label: String,
    /** Field of view relative to the main camera. */
    val relativeZoom: Float,
    val equivalentFocalMm: Float?,
    /** Physical sensor id this option targets (for display and verification). */
    val sensorId: String,
    /** Camera id to open. */
    val openCameraId: String,
    val strategy: LensStrategy,
    /** CONTROL_ZOOM_RATIO to request when [strategy] is LOGICAL_ZOOM (else 1.0). */
    val zoomRatio: Float = 1f,
    /**
     * Larger zoom ratios to try, in order, if the HAL does not switch to [sensorId] at
     * [zoomRatio]. Vendors often switch sensors at the nominal marketing ratio (e.g. 3.0) rather
     * than the optical one computed from focal lengths (e.g. 2.74).
     */
    val fallbackZoomRatios: List<Float> = emptyList(),
)

/**
 * Builds the lens selector from discovered modules. Pure logic, unit-tested with synthetic
 * S25 Ultra-like and generic configurations.
 *
 * Rules:
 *  - Each distinct physical sensor becomes at most one option.
 *  - The *main* camera is the back sensor whose equivalent focal length is closest to 24 mm,
 *    preferring the highest pixel count; options are labelled by FOV relative to it.
 *  - DIRECT is preferred when the sensor is openable; otherwise LOGICAL_ZOOM is used when a
 *    logical camera exposing that sensor supports the needed zoom ratio. Sensors reachable by
 *    neither are omitted rather than faked with digital zoom.
 */
object LensClassifier {
    private const val MAIN_TARGET_MM = 24f

    fun classify(modules: List<CameraModule>, facing: Facing): List<LensOption> {
        val byId = modules.associateBy { it.id }
        // Sensor candidates: every non-logical module (physical or standalone) of this facing.
        val sensors = modules.filter { it.facing == facing && !it.isLogicalMultiCamera && it.equivalentFocalMm != null }
            .distinctBy { it.id }
        if (sensors.isEmpty()) {
            // Fall back to logical cameras when no physical info is exposed at all.
            return modules.filter { it.facing == facing && it.openable }.take(1).map {
                LensOption("${facing.name.lowercase()}:1", facing, "1", 1f, it.equivalentFocalMm, it.id, it.id, LensStrategy.DIRECT)
            }
        }
        val main = sensors.minWithOrNull(compareBy<CameraModule>({ abs(it.equivalentFocalMm!! - MAIN_TARGET_MM) }, { -(it.pixelArray?.pixels ?: 0L) }))!!
        val mainEq = main.equivalentFocalMm!!
        val logicals = modules.filter { it.facing == facing && it.isLogicalMultiCamera && it.openable }

        val options = sensors.mapNotNull { s ->
            val rel = s.equivalentFocalMm!! / mainEq
            val direct = s.openable
            val logical = logicals.firstOrNull { l ->
                s.id in l.physicalIds && (l.zoomRatioRange?.let { rel >= it.lower - 0.01f && rel <= it.upper + 0.01f } ?: false)
            }
            when {
                direct -> LensOption(key(facing, rel), facing, label(rel), rel, s.equivalentFocalMm, s.id, s.id, LensStrategy.DIRECT)
                logical != null -> {
                    val zoom = logicalZoomFor(rel, logical, byId, mainEq)
                    LensOption(
                        key(facing, rel), facing, label(rel), rel, s.equivalentFocalMm, s.id, logical.id,
                        LensStrategy.LOGICAL_ZOOM, zoomRatio = zoom, fallbackZoomRatios = fallbackRatios(rel, zoom, logical),
                    )
                }
                else -> null
            }
        }
        // Collapse duplicates that round to the same label (e.g. two sensors at ~1x), keep the main.
        return options.groupBy { it.label }.map { (_, group) ->
            group.firstOrNull { it.sensorId == main.id } ?: group.maxBy { byId[it.sensorId]?.pixelArray?.pixels ?: 0L }
        }.sortedBy { it.relativeZoom }
    }

    /**
     * Zoom ratio on the logical camera. Zoom ratio 1.0 on a logical camera corresponds to its
     * default field of view, which on phones is the main sensor; if the logical camera's own
     * reported focal length differs, scale accordingly.
     */
    private fun logicalZoomFor(rel: Float, logical: CameraModule, byId: Map<String, CameraModule>, mainEq: Float): Float {
        val logicalEq = logical.equivalentFocalMm ?: mainEq
        val ratio = rel * mainEq / logicalEq
        val range = logical.zoomRatioRange ?: return ratio
        return ratio.coerceIn(range.lower, range.upper)
    }

    /** Nominal ratio (the label's number) when it is meaningfully above the optical one. */
    private fun fallbackRatios(rel: Float, zoom: Float, logical: CameraModule): List<Float> {
        if (rel < 1.5f) return emptyList()
        val nominal = rel.roundToInt().toFloat()
        val upper = logical.zoomRatioRange?.upper ?: return emptyList()
        return listOf(nominal).filter { it > zoom + 0.05f && it <= upper }
    }

    fun label(rel: Float): String = when {
        rel < 0.95f -> "%.1f".format(java.util.Locale.ROOT, (rel * 10).roundToInt() / 10f)
        else -> rel.roundToInt().coerceAtLeast(1).toString()
    }

    private fun key(facing: Facing, rel: Float) = "${facing.name.lowercase()}:${label(rel)}"
}
