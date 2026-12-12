package com.filmcraft.app.onboarding

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.filmcraft.recipe.Recipe
import com.filmcraft.storage.SettingsRepository
import com.filmcraft.storage.sources.SourceStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** One showcased look: the recipe, its engine-rendered colour chart, and the photo in it (if any). */
data class LookPreview(val recipe: Recipe, val swatches: List<IntArray>, val image: Bitmap? = null)

/** A photograph shown on the welcome page, already rendered in the named look. */
data class Hero(val image: Bitmap, val lookName: String)

data class OnboardingState(
    /** The unprocessed photograph used for previews; null when none is available. */
    val source: Bitmap? = null,
    /** Where [source] came from, for honest captions. */
    val sourceIsUsersPhoto: Boolean = false,
    val looks: List<LookPreview> = OnboardingContent.showcase.map { LookPreview(it, OnboardingContent.swatches(it)) },
    val standardSwatches: List<IntArray> = OnboardingContent.swatches(com.filmcraft.recipe.BuiltInRecipes.DEFAULT),
    /** Welcome-page rotation: each bundled photograph in a different look (empty until rendered). */
    val heroes: List<Hero> = emptyList(),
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
    private val sources: SourceStore,
    private val looks: LookRenderer,
    private val settings: SettingsRepository,
    private val shutter: com.filmcraft.app.camera.ShutterFeedback,
) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingState())

    init {
        // The intro's shutter click is ready before the camera completes (~3 s in).
        viewModelScope.launch(Dispatchers.IO) { shutter.prepare() }
    }

    /**
     * The leaf-shutter click as the intro's camera completes: the app's own shutter sound, with the
     * same rules as a photo (the user's sound setting; silent and vibrate modes mute it).
     */
    fun cameraComplete() {
        viewModelScope.launch {
            val s = settings.settings.first()
            val sound = runCatching { com.filmcraft.app.camera.ShutterSound.valueOf(s.shutterSound) }.getOrDefault(com.filmcraft.app.camera.ShutterSound.CLASSIC)
            shutter.fired(sound, s.shutterHaptics)
        }
    }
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
            if (users) return@launch
            // Further bundled photographs: each in the next look, for the welcome page's rotation.
            val shown = _state.value.looks
            shown.first().image?.let { first -> _state.update { it.copy(heroes = listOf(Hero(first, shown.first().recipe.name))) } }
            val extra = withContext(Dispatchers.IO) { bundledNames().drop(1) }
            extra.forEachIndexed { k, name ->
                val look = shown[(k + 1) % shown.size].recipe
                val bmp = runCatching {
                    val raw = withContext(Dispatchers.IO) { looks.decodeAsset(name, MAX_SIDE) }
                    render(raw, look, 0)
                }.onFailure { Log.w(TAG, "hero $name: ${it.message}") }.getOrNull() ?: return@forEachIndexed
                _state.update { it.copy(heroes = it.heroes + Hero(bmp, look.name)) }
            }
        }
    }

    private fun bundledNames(): List<String> = looks.bundledNames().take(MAX_HEROES)

    private data class Source(val bitmap: Bitmap, val usersPhoto: Boolean, val drStops: Int)

    private fun loadSource(): Source? {
        // 1. Curated photographs shipped with the build (optional; see docs/ONBOARDING.md).
        bundledNames().firstOrNull()?.let { name ->
            runCatching { looks.decodeAsset(name, MAX_SIDE) }.getOrNull()
                ?.let { return Source(it, usersPhoto = false, drStops = 0) }
        }
        // 2. The user's own unprocessed FilmCraft sources (kept for re-rendering).
        val info = runCatching { sources.list() }.getOrDefault(emptyList()).firstOrNull { !it.wideColor } ?: return null
        val file = sources.get(info.baseName)?.first ?: return null
        return runCatching { Source(looks.decode(ImageDecoder.createSource(file), MAX_SIDE), usersPhoto = true, drStops = info.appliedDrStops) }.getOrNull()
    }

    private suspend fun render(src: Bitmap, r: Recipe, drStops: Int): Bitmap = looks.render(src, r, drStops)

    /** Persists completion (skip or finish); the app then opens the camera on every launch. */
    suspend fun complete() = settings.update { it.copy(onboardingDone = true, introSeen = true) }

    /** Whether the title sequence was already seen (null until settings load). */
    val introSeen: kotlinx.coroutines.flow.StateFlow<Boolean?> = settings.settings.map { it.introSeen }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    /** The title sequence is not replayed once its welcome screen has been reached. */
    fun markIntroSeen() { viewModelScope.launch { settings.update { if (it.introSeen) it else it.copy(introSeen = true) } } }

    companion object {
        private const val TAG = "Onboarding"
        private const val MAX_SIDE = 1280
        private const val MAX_HEROES = 5
    }
}
