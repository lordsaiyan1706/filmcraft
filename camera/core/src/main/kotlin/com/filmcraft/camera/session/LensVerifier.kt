package com.filmcraft.camera.session

import com.filmcraft.camera.capabilities.LensOption
import com.filmcraft.camera.capabilities.LensStrategy

/** What the camera is really using for the selected lens. */
sealed interface LensCheck {
    /** Opened directly: the sensor is known by construction. */
    data object Direct : LensCheck
    /** Waiting for the HAL to settle after a zoom change. */
    data object Checking : LensCheck
    /** Capture results confirm the intended sensor. */
    data object Verified : LensCheck
    /** The HAL streams from another sensor (usually a crop of the main one, e.g. in low light). */
    data class Substituted(val activeSensorId: String) : LensCheck
    /** The HAL does not report the active physical camera; nothing can be claimed. */
    data object Unreported : LensCheck
}

/**
 * Confirms that a LOGICAL_ZOOM lens really streams from its sensor, using
 * LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID from capture results. If the HAL keeps another sensor
 * at the optical zoom ratio, the verifier asks for the next fallback ratio (e.g. 2.74 -> 3.0)
 * once; after that it reports the substitution honestly instead of claiming the lens.
 *
 * Pure logic driven by [onResult]; the caller applies [Decision.zoomRatio] when it changes.
 */
class LensVerifier(private val lens: LensOption, startMs: Long, private val settleMs: Long = SETTLE_MS) {
    private var ratioIndex = 0
    private var since = startMs
    private var everVerified = false
    val lensKey: String get() = lens.key

    val zoomRatio: Float
        get() = if (ratioIndex == 0) lens.zoomRatio else lens.fallbackZoomRatios[ratioIndex - 1]

    data class Decision(val check: LensCheck, val zoomRatio: Float, val zoomChanged: Boolean)

    fun onResult(activePhysicalId: String?, nowMs: Long): Decision {
        if (lens.strategy != LensStrategy.LOGICAL_ZOOM) return Decision(LensCheck.Direct, zoomRatio, false)
        if (nowMs - since < settleMs) return Decision(LensCheck.Checking, zoomRatio, false)
        if (activePhysicalId == null) return Decision(LensCheck.Unreported, zoomRatio, false)
        if (activePhysicalId == lens.sensorId) {
            everVerified = true
            return Decision(LensCheck.Verified, zoomRatio, false)
        }
        // Mismatch. Before the lens was ever confirmed, try the next ratio; afterwards the HAL is
        // choosing another sensor on purpose (low light, close focus): report, don't fight it.
        if (!everVerified && ratioIndex < lens.fallbackZoomRatios.size) {
            ratioIndex++
            since = nowMs
            return Decision(LensCheck.Checking, zoomRatio, true)
        }
        return Decision(LensCheck.Substituted(activePhysicalId), zoomRatio, false)
    }

    companion object {
        const val SETTLE_MS = 700L
    }
}
