package com.filmcraft.app.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * What this phone can comfortably do, measured rather than assumed: memory and the platform's
 * media performance class decide how large a still is processed and whether multi-frame HDR (which
 * keeps several full-resolution frames in memory) is offered.
 */
data class DeviceProfile(
    val tier: Tier,
    val totalRamMb: Long,
    /** Build.VERSION.MEDIA_PERFORMANCE_CLASS (0 when the phone does not declare one). */
    val performanceClass: Int,
    /** Largest still (pixels) processed on the GPU; larger camera sizes are skipped. */
    val maxStillPixels: Long,
    /** Largest RAW frame developed by Noira; bigger RAW is still saved as DNG. */
    val maxRawDevelopPixels: Long,
    val hdrAllowed: Boolean,
) {
    enum class Tier(val label: String) { HIGH("High"), MID("Standard"), LOW("Light") }

    companion object {
        /** Pure classification, unit-tested. */
        fun classify(totalRamMb: Long, lowRamDevice: Boolean, performanceClass: Int): DeviceProfile {
            val tier = when {
                lowRamDevice || totalRamMb in 1 until 3_500 -> Tier.LOW
                totalRamMb >= 7_500 || performanceClass >= 33 -> Tier.HIGH
                else -> Tier.MID
            }
            return when (tier) {
                // 16 MP covers 4:3 outputs up to 4736x3552.
                Tier.HIGH -> DeviceProfile(tier, totalRamMb, performanceClass, 16_900_000, 25_500_000, hdrAllowed = true)
                // 12.6 MP covers 4000x3000 and 4080x3060.
                Tier.MID -> DeviceProfile(tier, totalRamMb, performanceClass, 12_600_000, 16_900_000, hdrAllowed = true)
                Tier.LOW -> DeviceProfile(tier, totalRamMb, performanceClass, 8_400_000, 12_600_000, hdrAllowed = false)
            }
        }

        fun detect(context: Context): DeviceProfile {
            val am = context.getSystemService(ActivityManager::class.java)
            val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
            val pc = if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0
            return classify(mem.totalMem / (1024 * 1024), am?.isLowRamDevice == true, pc)
        }
    }
}
