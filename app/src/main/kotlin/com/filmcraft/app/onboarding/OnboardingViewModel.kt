package com.filmcraft.app.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.recipe.RenderContext
import com.filmcraft.storage.SettingsRepository
import com.filmcraft.storage.recipes.LutCache
import com.filmcraft.storage.sources.SourceStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.max
import kotlin.math.roundToInt

/** One showcased look: the recipe, its engine-rendered colour chart, and the photo in it (if any). */
data class LookPreview(val recipe: Recipe, val swatches: List<IntArray>, val image: Bitmap? = null)

data class OnboardingState(
    /** The unprocessed photograph used for previews; null when none is available. */
    val source: Bitmap? = null,
    /** Where [source] came from, for honest captions. */
    val sourceIsUsersPhoto: Boolean = false,
    val looks: List<LookPreview> = OnboardingContent.showcase.map { LookPreview(it, OnboardingContent.swatches(it)) },
    val standardSwatches: List<IntArray> = OnboardingContent.swatches(com.filmcraft.recipe.BuiltInRecipes.DEFAULT),
)

/**
 * Prepares the introduction's imagery off the main thread:
 *  1. a curated photograph bundled in assets/onboarding/ (if the build includes any), else
 *  2. the newest unprocessed source the app kept from the user's own FilmCraft photos.
 * Each showcased look is then rendered from it by the real still renderer (same LUT, grain and
 * finishing code as a capture). With no photograph, pages fall back to engine-rendered colour
 * charts and drawn camera graphics — never to invented screenshots.
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val context: Context,
    private val sources: SourceStore,
    private val still: StillRenderer,
    private val lutCache: LutCache,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val (src, users, drStops) = withContext(Dispatchers.IO) { loadSource() } ?: return@launch
            _state.update { it.copy(source = src, sourceIsUsersPhoto = users) }
            // Render looks one by one so the first appears quickly.
            for (i in _state.value.looks.indices) {
                val r = _state.value.looks[i].recipe
                val img = runCatching { render(src, r, drStops) }.onFailure { Log.w(TAG, "preview ${r.name}: ${it.message}") }.getOrNull()
                _state.update { s -> s.copy(looks = s.looks.mapIndexed { j, l -> if (j == i) l.copy(image = img) else l }) }
            }
        }
    }

    private data class Source(val bitmap: Bitmap, val usersPhoto: Boolean, val drStops: Int)

    private fun loadSource(): Source? {
        // 1. Curated photographs shipped with the build (optional; see docs/ONBOARDING.md).
        runCatching {
            context.assets.list(ASSET_DIR)?.filter { it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) }?.sorted()?.firstOrNull()?.let { name ->
                return Source(decode(ImageDecoder.createSource(context.assets, "$ASSET_DIR/$name")), usersPhoto = false, drStops = 0)
            }
        }
        // 2. The user's own unprocessed FilmCraft sources (kept for re-rendering).
        val info = runCatching { sources.list() }.getOrDefault(emptyList()).firstOrNull { !it.wideColor } ?: return null
        val file = sources.get(info.baseName)?.first ?: return null
        return runCatching { Source(decode(ImageDecoder.createSource(file)), usersPhoto = true, drStops = info.appliedDrStops) }.getOrNull()
    }

    private fun decode(src: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        val s = info.size
        val scale = minOf(1.0, MAX_SIDE.toDouble() / max(s.width, s.height))
        if (scale < 1.0) d.setTargetSize((s.width * scale).roundToInt(), (s.height * scale).roundToInt())
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    private suspend fun render(src: Bitmap, r: Recipe, drStops: Int): Bitmap {
        val compiled = RecipeCompiler.compile(r, RenderContext(appliedDrStops = drStops))
        val key = lutCache.key(compiled.color, Lut3D.DEFAULT_SIZE)
        val lut = withContext(Dispatchers.IO) { lutCache.get(key, Lut3D.DEFAULT_SIZE) }
            ?: withContext(Dispatchers.Default) { LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = 4) }.also { l ->
                withContext(Dispatchers.IO) { lutCache.put(key, l) }
            }
        return still.renderBitmap(src, lut, compiled.spatial, seed = 7).processed
    }

    /** Persists completion (skip or finish); the app then opens the camera on every launch. */
    suspend fun complete() = settings.update { it.copy(onboardingDone = true) }

    companion object {
        private const val TAG = "Onboarding"
        const val ASSET_DIR = "onboarding"
        private const val MAX_SIDE = 1280
    }
}
