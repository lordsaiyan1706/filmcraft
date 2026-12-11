package com.filmcraft.app.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.recipe.RenderContext
import com.filmcraft.storage.recipes.LutCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders a photograph in a recipe with the real still pipeline (same LUT, grain and finishing as a
 * capture). Shared by the introduction and the recipe guide.
 */
class LookRenderer @Inject constructor(
    private val context: Context,
    private val still: StillRenderer,
    private val lutCache: LutCache,
) {
    /** Bundled photographs in assets/onboarding/, in name order. */
    fun bundledNames(): List<String> = runCatching {
        context.assets.list(ASSET_DIR)?.filter { it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) }?.sorted()
    }.getOrNull().orEmpty()

    fun decodeAsset(name: String, maxSide: Int): Bitmap = decodeAssetPath("$ASSET_DIR/$name", maxSide)

    /** Any bundled image by its path under assets/. */
    fun decodeAssetPath(path: String, maxSide: Int): Bitmap = decode(ImageDecoder.createSource(context.assets, path), maxSide)

    fun decode(src: ImageDecoder.Source, maxSide: Int): Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        val s = info.size
        val scale = minOf(1.0, maxSide.toDouble() / max(s.width, s.height))
        if (scale < 1.0) d.setTargetSize((s.width * scale).roundToInt(), (s.height * scale).roundToInt())
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    suspend fun render(src: Bitmap, r: Recipe, drStops: Int = 0, seed: Int = 7): Bitmap {
        val compiled = RecipeCompiler.compile(r, RenderContext(appliedDrStops = drStops))
        val key = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
        val lut = withContext(Dispatchers.IO) { lutCache.get(key, Lut3D.DEFAULT_SIZE) }
            ?: withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = 4) }.also { l ->
                withContext(Dispatchers.IO) { lutCache.put(key, l) }
            }
        return still.renderBitmap(src, lut, compiled.spatial, seed = seed).processed
    }

    companion object {
        const val ASSET_DIR = "onboarding"
    }
}
