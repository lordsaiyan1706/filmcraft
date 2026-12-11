package com.filmcraft.camera.session

import kotlin.math.abs

/** Capture facts of one ring frame (from its capture result). */
data class FrameMeta(
    val iso: Int,
    val exposureNs: Long,
    val aeCompensation: Int,
    val zoomRatio: Float?,
    val focusDistance: Float?,
    val aperture: Float?,
    val focalLengthMm: Float?,
    val physicalId: String?,
    /** The frame's full capture result (RAW development needs its levels, gains and maps). */
    val result: Any? = null,
) {
    /** Sensor exposure (ISO x time), the quantity that must match for frames to be merged. */
    val exposureProduct: Double get() = iso.toDouble() * exposureNs
}

/**
 * Zero-shutter-lag ring: the newest [capacity] full-resolution frames streamed while the user
 * frames the shot, each paired with its capture result. Pressing the shutter takes frames that
 * were already captured, so there is no burst to wait for.
 *
 * Frames and results arrive separately (same sensor timestamp); a frame is usable once its result
 * is known. Older frames are released as new ones arrive, so the camera always has free buffers.
 */
class ZslRing<T : Any>(private val capacity: Int, private val close: (T) -> Unit) {
    private class Entry<T>(val ts: Long, val frame: T, var meta: FrameMeta?)

    private val entries = ArrayDeque<Entry<T>>()
    private val earlyMeta = LinkedHashMap<Long, FrameMeta>()

    @Synchronized
    fun putFrame(ts: Long, frame: T) {
        entries.addLast(Entry(ts, frame, earlyMeta.remove(ts)))
        while (entries.size > capacity) close(entries.removeFirst().frame)
    }

    @Synchronized
    fun putMeta(ts: Long, meta: FrameMeta) {
        val e = entries.lastOrNull { it.ts == ts }
        if (e != null) { e.meta = meta; return }
        earlyMeta[ts] = meta
        while (earlyMeta.size > 2 * capacity) earlyMeta.remove(earlyMeta.keys.first())
    }

    @get:Synchronized
    val size: Int get() = entries.size

    /**
     * Removes and returns up to [n] of the newest frames that can be merged with the newest one
     * (same exposure compensation and zoom, sensor exposure within [EXPOSURE_TOLERANCE]); newest
     * (the reference) first. The caller owns (and closes) the returned frames.
     */
    @Synchronized
    fun takeNewest(n: Int): List<Pair<T, FrameMeta>> {
        val ready = entries.filter { it.meta != null }.reversed()
        val ref = ready.firstOrNull() ?: return emptyList()
        val rm = ref.meta!!
        val picked = ready.filter { e ->
            val m = e.meta!!
            m.aeCompensation == rm.aeCompensation && m.zoomRatio == rm.zoomRatio &&
                abs(m.exposureProduct / rm.exposureProduct - 1) <= EXPOSURE_TOLERANCE
        }.take(n)
        entries.removeAll { e -> picked.any { it === e } }
        return picked.map { it.frame to it.meta!! }
    }

    @Synchronized
    fun clear() {
        entries.forEach { close(it.frame) }
        entries.clear()
        earlyMeta.clear()
    }

    companion object {
        const val EXPOSURE_TOLERANCE = 0.2
    }
}
