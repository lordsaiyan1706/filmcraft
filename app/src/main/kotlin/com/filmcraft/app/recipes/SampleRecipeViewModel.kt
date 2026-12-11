package com.filmcraft.app.recipes

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.filmcraft.app.onboarding.LookRenderer
import com.filmcraft.recipe.Recipe
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SamplePreview(val original: Bitmap? = null, val rendered: Map<String, Bitmap> = emptyMap())

/** Renders the sample photograph in a sample recipe, for the "How it was made" sheet. */
@HiltViewModel
class SampleRecipeViewModel @Inject constructor(private val looks: LookRenderer) : ViewModel() {
    private val _state = MutableStateFlow(SamplePreview())
    val state: StateFlow<SamplePreview> = _state.asStateFlow()
    private val lock = Mutex()

    fun prepare(r: Recipe) = viewModelScope.launch {
        lock.withLock {
            if (r.id in _state.value.rendered) return@withLock
            val src = _state.value.original ?: withContext(Dispatchers.IO) {
                val names = looks.bundledNames()
                // The landscape photograph suits a wide sheet; fall back to the first bundled one.
                (names.firstOrNull { it.startsWith(PHOTO) } ?: names.firstOrNull())?.let { runCatching { looks.decodeAsset(it, MAX_SIDE) }.getOrNull() }
            } ?: return@withLock
            _state.update { it.copy(original = src) }
            val img = runCatching { looks.render(src, r) }.onFailure { Log.w("SampleRecipe", "${r.name}: ${it.message}") }.getOrNull() ?: return@withLock
            _state.update { it.copy(rendered = it.rendered + (r.id to img)) }
        }
    }

    private companion object {
        const val PHOTO = "02"
        const val MAX_SIDE = 1280
    }
}
