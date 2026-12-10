package com.filmcraft.camera.controls

import com.filmcraft.camera.capabilities.RectI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A 3A region in sensor active-array pixel coordinates. */
data class MeteringRect(val x: Int, val y: Int, val width: Int, val height: Int, val weight: Int)

/**
 * Maps a point on the visible (upright, possibly cropped and mirrored) preview to the camera's
 * active-array coordinate system used by AE/AF/AWB regions.
 *
 * @param sensorOrientation clockwise rotation needed to make the sensor image upright (0/90/180/270)
 * @param mirrored true for front cameras, whose preview is shown mirrored
 * @param visibleCrop part of the upright preview buffer shown on screen, normalised (l, t, r, b)
 * @param bufferAspect preview buffer aspect (long/short side) used to find the region of the
 *   active array the buffer covers (HAL centre-crops when aspects differ)
 * @param zoomRatio CONTROL_ZOOM_RATIO in effect; regions are relative to the zoomed field of view
 *   centred in the active array
 */
class MeteringMapper(
    private val activeArray: RectI,
    private val sensorOrientation: Int,
    private val mirrored: Boolean,
    private val visibleCrop: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
    private val bufferAspect: Float = 4f / 3f,
    private val zoomRatio: Float = 1f,
) {
    /** Upright-display normalised point -> sensor-normalised point (0..1 in active array). */
    fun toSensorNormalized(p: NormPoint): Pair<Float, Float> {
        var u = visibleCrop[0] + p.x * (visibleCrop[2] - visibleCrop[0])
        val v = visibleCrop[1] + p.y * (visibleCrop[3] - visibleCrop[1])
        if (mirrored) u = 1f - u
        val (sx, sy) = when (((sensorOrientation % 360) + 360) % 360) {
            90 -> v to (1f - u)
            180 -> (1f - u) to (1f - v)
            270 -> (1f - v) to u
            else -> u to v
        }
        // The buffer covers a centred crop of the active array when aspects differ.
        val arrayAspect = activeArray.width.toFloat() / activeArray.height
        var cx = 1f; var cy = 1f
        if (bufferAspect > arrayAspect) cy = arrayAspect / bufferAspect else cx = bufferAspect / arrayAspect
        val fx = 0.5f + (sx - 0.5f) * cx / zoomRatio
        val fy = 0.5f + (sy - 0.5f) * cy / zoomRatio
        return fx to fy
    }

    /** A square region of [sizeFraction] (of the shorter active-array side) around [p]. */
    fun region(p: NormPoint, sizeFraction: Float, weight: Int = 1000): MeteringRect {
        val (fx, fy) = toSensorNormalized(p)
        val side = (min(activeArray.width, activeArray.height) * sizeFraction / zoomRatio).roundToInt().coerceAtLeast(16)
        val cx = activeArray.left + fx * activeArray.width
        val cy = activeArray.top + fy * activeArray.height
        val left = (cx - side / 2f).roundToInt().coerceIn(activeArray.left, activeArray.right - side)
        val top = (cy - side / 2f).roundToInt().coerceIn(activeArray.top, activeArray.bottom - side)
        return MeteringRect(max(left, activeArray.left), max(top, activeArray.top), side, side, weight)
    }
}
