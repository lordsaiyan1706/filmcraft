package com.filmcraft.app.gallery

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.recipe.RenderContext
import com.filmcraft.storage.PhotoExporter
import com.filmcraft.storage.recipes.LutCache
import com.filmcraft.storage.sources.SourceInfo
import com.filmcraft.storage.sources.SourceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/** Capture facts read back from a photo's EXIF. */
data class PhotoInfo(
    val look: String?,
    val iso: String?,
    val shutter: String?,
    val aperture: String?,
    val focal35: String?,
    val pipeline: String?,
)

@Singleton
class GalleryRepository @Inject constructor(
    private val context: Context,
    private val sources: SourceStore,
    private val still: StillRenderer,
    private val lutCache: LutCache,
    private val exporter: PhotoExporter,
) {
    private val albums = listOf(PhotoExporter.ALBUM) + PhotoExporter.LEGACY_ALBUMS
    private val collection get() = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** This app's own photos in Pictures/Noira and earlier Pictures/FilmCraft (other apps' files are never listed). */
    suspend fun entries(): List<AlbumEntry<Uri>> = withContext(Dispatchers.IO) {
        val out = ArrayList<AlbumEntry<Uri>>()
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN, MediaStore.MediaColumns.MIME_TYPE),
            albums.joinToString(" OR ", "(", ")") { "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" } +
                " AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
            (albums.map { "%/$it/%" } + context.packageName).toTypedArray(),
            "${MediaStore.Images.Media.DATE_TAKEN} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                out += AlbumEntry(
                    ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1) ?: continue, c.getLong(2), c.getString(3) ?: "",
                )
            }
        }
        out
    }

    suspend fun items(): List<GalleryItem<Uri>> = GalleryIndex.group(entries())

    suspend fun thumbnail(uri: Uri, px: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
    }

    /** Decodes an image scaled so its longer side is at most [maxSide] (software bitmap). */
    suspend fun decode(uri: Uri, maxSide: Int): Bitmap = withContext(Dispatchers.IO) {
        decodeSource(ImageDecoder.createSource(context.contentResolver, uri), maxSide)
    }

    suspend fun decode(file: File, maxSide: Int): Bitmap = withContext(Dispatchers.IO) { decodeSource(ImageDecoder.createSource(file), maxSide) }

    private fun decodeSource(src: ImageDecoder.Source, maxSide: Int): Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        val s = info.size
        val scale = minOf(1.0, maxSide.toDouble() / max(s.width, s.height))
        if (scale < 1.0) d.setTargetSize((s.width * scale).roundToInt().coerceAtLeast(1), (s.height * scale).roundToInt().coerceAtLeast(1))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    suspend fun info(uri: Uri): PhotoInfo? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                val e = ExifInterface(s)
                val exp = e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
                PhotoInfo(
                    look = e.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
                    iso = e.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY),
                    shutter = if (exp <= 0) null else if (exp >= 1) "%.1fs".format(exp) else "1/${(1 / exp).roundToInt()}",
                    aperture = e.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull()?.let { "ƒ%.1f".format(it) },
                    focal35 = e.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.let { "${it}mm" },
                    pipeline = e.getAttribute(ExifInterface.TAG_USER_COMMENT)?.substringAfter("pipeline=", "")?.substringBefore(";")?.ifBlank { null },
                )
            }
        }.getOrNull()
    }

    fun source(base: String?): Pair<File, SourceInfo>? = base?.let { sources.get(it) }

    /**
     * Applies [recipe] to a kept source. The source already contains the capture's white balance,
     * exposure and DR underexposure; only the look changes (colour, tone, grain, sharpness).
     */
    suspend fun render(source: Bitmap, info: SourceInfo, recipe: Recipe): Bitmap {
        val space = if (info.wideColor) com.filmcraft.engine.color.RgbColorSpace.DISPLAY_P3 else com.filmcraft.engine.color.RgbColorSpace.SRGB
        val compiled = RecipeCompiler.compile(
            recipe, RenderContext(appliedDrStops = info.appliedDrStops, extraLiftEv = info.extraLiftEv, inputSpace = space, outputSpace = space),
        )
        val key = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
        val lut = withContext(Dispatchers.IO) { lutCache.get(key, Lut3D.DEFAULT_SIZE) }
            ?: withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = 4) }.also { l ->
                withContext(Dispatchers.IO) { lutCache.put(key, l) }
            }
        return still.renderBitmap(source, lut, compiled.spatial, Random.nextInt()).processed.also {
            if (info.wideColor) it.setColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3))
        }
    }

    /** Full-resolution re-render saved as a new file; the original is never modified. */
    suspend fun saveRerender(item: GalleryItem<Uri>, recipe: Recipe, quality: Int): Uri {
        val (file, info) = source(item.baseName) ?: error("No source kept for this photo")
        val full = decode(file, Int.MAX_VALUE)
        val out = try { render(full, info, recipe) } finally { full.recycle() }
        try {
            val name = GalleryIndex.nextRerenderName(info.baseName, entries().map { it.name })
            val profile = FilmProfiles.byId(recipe.film.profileId)?.displayName ?: recipe.film.profileId
            return exporter.saveRerender(out, quality, item.key, name, info.wallTimeMs, recipe.name, profile, recipe.id).uri
        } finally {
            out.recycle()
        }
    }

    /** System-confirmed deletion (Android asks the user). */
    fun deleteRequest(uris: List<Uri>): PendingIntent = MediaStore.createDeleteRequest(context.contentResolver, uris)
}
