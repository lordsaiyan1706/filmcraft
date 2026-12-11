package com.filmcraft.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** Metadata written to EXIF. Pixels are always stored upright (orientation = normal). */
data class ExportMetadata(
    val wallTimeMs: Long,
    val iso: Int?,
    val exposureTimeNs: Long?,
    val aperture: Float?,
    val focalLengthMm: Float?,
    val equivalentFocalMm: Float?,
    val lensDescription: String,
    val flashFired: Boolean,
    val recipeName: String,
    val profileName: String,
    val recipeId: String,
    /** How the image was developed: "ISP" (camera-processed YUV) or "RAW" (FilmCraft development). */
    val pipeline: String = "ISP",
    /** Display P3 pixels (the JPEG then carries a P3 ICC profile from the bitmap's colour space). */
    val wideColor: Boolean = false,
)

data class SavedPhoto(val uri: Uri, val bytes: Long, val encodeMs: Long, val saveMs: Long)

/**
 * Writes photographs to the shared Pictures/Noira collection through MediaStore (no storage
 * permission needed on Android 10+). Originals are never overwritten: each capture gets new
 * entries, and the unprocessed version is only written when the user enables it.
 */
@Singleton
class PhotoExporter @Inject constructor(private val context: Context) {

    suspend fun saveJpeg(bitmap: Bitmap, quality: Int, meta: ExportMetadata, baseName: String, suffix: String = ""): SavedPhoto =
        withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            val tmp = File(context.cacheDir, "export_${System.nanoTime()}.jpg")
            try {
                FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                writeExif(tmp, meta, bitmap.width, bitmap.height)
                val t1 = SystemClock.elapsedRealtime()
                val uri = insert("$baseName$suffix.jpg", "image/jpeg", meta.wallTimeMs) { out -> tmp.inputStream().use { it.copyTo(out, 1 shl 16) } }
                SavedPhoto(uri, tmp.length(), t1 - t0, SystemClock.elapsedRealtime() - t1)
            } finally {
                tmp.delete()
            }
        }

    /**
     * Saves a re-rendered photo as a new file next to the original, copying the original's
     * capture EXIF (exposure, lens, time) and recording the new recipe.
     */
    suspend fun saveRerender(
        bitmap: Bitmap, quality: Int, original: Uri, fileName: String, wallTimeMs: Long, recipeName: String, profileName: String, recipeId: String,
    ): SavedPhoto = withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        val tmp = File(context.cacheDir, "rerender_${System.nanoTime()}.jpg")
        try {
            FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            val src = context.contentResolver.openInputStream(original)?.use { ExifInterface(it) }
            val exif = ExifInterface(tmp)
            if (src != null) COPIED_TAGS.forEach { t -> src.getAttribute(t)?.let { exif.setAttribute(t, it) } }
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, bitmap.width.toString())
            exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, bitmap.height.toString())
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "$recipeName ($profileName)")
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "Noira recipe=$recipeId; profile=$profileName; rerendered")
            exif.saveAttributes()
            val t1 = SystemClock.elapsedRealtime()
            val uri = insert(fileName, "image/jpeg", wallTimeMs) { out -> tmp.inputStream().use { it.copyTo(out, 1 shl 16) } }
            SavedPhoto(uri, tmp.length(), t1 - t0, SystemClock.elapsedRealtime() - t1)
        } finally {
            tmp.delete()
        }
    }

    suspend fun saveDng(dng: ByteArray, baseName: String, wallTimeMs: Long): Uri = withContext(Dispatchers.IO) {
        insert("$baseName.dng", "image/x-adobe-dng", wallTimeMs) { it.write(dng) }
    }

    private fun insert(displayName: String, mime: String, timeMs: Long, write: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
            put(MediaStore.Images.Media.DATE_TAKEN, timeMs)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert failed for $displayName")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Cannot open output for $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }

    private fun writeExif(file: File, m: ExportMetadata, w: Int, h: Int) {
        val exif = ExifInterface(file)
        val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(m.wallTimeMs))
        exif.setAttribute(ExifInterface.TAG_DATETIME, date)
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, date)
        val tz = TimeZone.getDefault().getOffset(m.wallTimeMs) / 60000
        val off = "%s%02d:%02d".format(if (tz >= 0) "+" else "-", kotlin.math.abs(tz) / 60, kotlin.math.abs(tz) % 60)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, off)
        exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Noira")
        exif.setAttribute(ExifInterface.TAG_LENS_MODEL, m.lensDescription)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, w.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, h.toString())
        // EXIF has no P3 value: wide-gamut files use "uncalibrated" and rely on the embedded ICC profile.
        exif.setAttribute(ExifInterface.TAG_COLOR_SPACE, if (m.wideColor) ExifInterface.COLOR_SPACE_UNCALIBRATED.toString() else ExifInterface.COLOR_SPACE_S_RGB.toString())
        m.iso?.let { exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
        m.exposureTimeNs?.let { exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (it / 1e9).toString()) }
        m.aperture?.let { exif.setAttribute(ExifInterface.TAG_F_NUMBER, it.toString()) }
        m.focalLengthMm?.let { exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 1000).roundToInt()}/1000") }
        m.equivalentFocalMm?.let { exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.roundToInt().toString()) }
        exif.setAttribute(ExifInterface.TAG_FLASH, if (m.flashFired) "1" else "0")
        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "${m.recipeName} (${m.profileName})")
        exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "Noira recipe=${m.recipeId}; profile=${m.profileName}; pipeline=${m.pipeline}")
        exif.saveAttributes()
    }

    companion object {
        const val ALBUM = "Noira"

        /** Folders used by earlier versions (when the app was called FilmCraft); still listed in the gallery. */
        val LEGACY_ALBUMS = listOf("FilmCraft")

        /** Capture facts carried over to re-rendered versions. */
        val COPIED_TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_FLASH,
        )

        fun baseName(timeMs: Long): String = "FC_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(timeMs))
    }
}
