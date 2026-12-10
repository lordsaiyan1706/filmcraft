package com.filmcraft.camera.controls

import com.filmcraft.camera.capabilities.CameraModule
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Photographic 1/3-stop scales, filtered to what the hardware reports. */
object ExposureScales {
    private val SHUTTER_DENOMS = listOf(
        8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250, 200, 160,
        125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3,
    )
    private val SHUTTER_SECONDS = listOf(0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 20.0, 25.0, 30.0)
    private val ISOS = listOf(25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800)

    val allShutterNs: List<Long> = SHUTTER_DENOMS.map { (1e9 / it).roundToLong() } + SHUTTER_SECONDS.map { (it * 1e9).roundToLong() }

    fun shutterSpeeds(m: CameraModule): List<Long> {
        val r = m.exposureTimeRangeNs ?: return emptyList()
        return allShutterNs.filter { it >= r.lower && it <= r.upper }
    }

    fun isoValues(m: CameraModule): List<Int> {
        val r = m.isoRange ?: return emptyList()
        return ISOS.filter { it >= r.lower && it <= r.upper }
    }

    fun nearest(values: List<Long>, v: Long): Long = values.minByOrNull { abs(it - v) } ?: v
    fun nearestIso(values: List<Int>, v: Int): Int = values.minByOrNull { abs(it - v) } ?: v

    fun formatShutter(ns: Long): String {
        val s = ns / 1e9
        return if (s >= 0.3) {
            if (s >= 1.0 && abs(s - Math.round(s)) < 0.05) "${Math.round(s)}\"" else "%.1f\"".format(java.util.Locale.ROOT, s)
        } else {
            "1/${Math.round(1.0 / s)}"
        }
    }

    fun formatEv(ev: Float): String = when {
        abs(ev) < 0.05f -> "±0.0"
        ev > 0 -> "+%.1f".format(java.util.Locale.ROOT, ev)
        else -> "%.1f".format(java.util.Locale.ROOT, ev).replace("-", "−")
    }

    /** Focus distance (diopters) to metres for display. */
    fun formatFocus(diopters: Float): String = when {
        diopters <= 0.01f -> "∞"
        1f / diopters >= 10f -> "%.0fm".format(java.util.Locale.ROOT, 1f / diopters)
        1f / diopters >= 1f -> "%.1fm".format(java.util.Locale.ROOT, 1f / diopters)
        else -> "%.0fcm".format(java.util.Locale.ROOT, 100f / diopters)
    }

    fun evFromIndex(index: Int, step: Float) = index * step
    fun twoPow(x: Double) = 2.0.pow(x)
}
