package com.filmcraft.app.validation

import android.net.Uri
import com.filmcraft.camera.capabilities.SizeI
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** What one capture produced, kept in memory for the self-test (not persisted). */
data class CaptureRecord(
    val wallTimeMs: Long,
    val lensLabel: String,
    val cameraId: String,
    val physicalId: String?,
    val rotationDegrees: Int,
    val deviceOrientation: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val jpeg: Uri,
    val original: Uri?,
    val dng: Uri?,
    /** File name the DNG was saved under (for finding it again if the MediaStore id changes). */
    val dngName: String? = null,
    val rawStreamSize: SizeI?,
    val recipeId: String,
    /** "ISP" or "RAW". */
    val pipeline: String = "ISP",
    /** RAW only: exposure gain chosen to match the camera's processed frame, in EV. */
    val rawExposureEv: Double? = null,
    /** Why RAW development was not used although it was on. */
    val rawFallbackReason: String? = null,
    /** RAW only: the camera-processed version saved for comparison. */
    val ispVersion: Uri? = null,
    /** HDR burst summary when the shot was merged. */
    val hdr: String? = null,
)

@Singleton
class CaptureLog @Inject constructor() {
    private val _records = MutableStateFlow<List<CaptureRecord>>(emptyList())
    val records: StateFlow<List<CaptureRecord>> = _records.asStateFlow()

    fun add(r: CaptureRecord) = _records.update { (it + r).takeLast(50) }
    fun lastWithDng(): CaptureRecord? = _records.value.lastOrNull { it.dng != null }
}
