package com.filmcraft.storage

import android.os.Environment
import android.os.StatFs
import javax.inject.Inject
import javax.inject.Singleton

/** Approximate shots remaining from free space and an average file size per shot. */
@Singleton
class StorageEstimator @Inject constructor() {
    fun freeBytes(): Long = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(0L)

    /** [bytesPerShot] defaults to a measured-average-friendly estimate for a 12 MP JPEG. */
    fun remainingShots(bytesPerShot: Long): Long {
        val free = freeBytes() - RESERVE_BYTES
        return if (free <= 0 || bytesPerShot <= 0) 0 else free / bytesPerShot
    }

    companion object {
        /** Keep headroom so the system never runs out of space because of us. */
        const val RESERVE_BYTES = 500L * 1024 * 1024
        const val DEFAULT_JPEG_BYTES = 6L * 1024 * 1024
        const val DEFAULT_DNG_BYTES = 24L * 1024 * 1024
    }
}
