package com.filmcraft.app.guide

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.filmcraft.app.onboarding.LookRenderer
import com.filmcraft.app.onboarding.OnboardingContent
import com.filmcraft.storage.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RecipeGuideState(
    /** Rendered examples by "page:index". */
    val images: Map<String, Bitmap> = emptyMap(),
    /** No photograph bundled: pages show the colour chart instead. */
    val noPhoto: Boolean = false,
)

/** Renders every example of the guide from the bundled photograph, page by page in order. */
@HiltViewModel
class RecipeGuideViewModel @Inject constructor(
    private val looks: LookRenderer,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(RecipeGuideState())
    val state: StateFlow<RecipeGuideState> = _state.asStateFlow()

    /** The page the user is on renders first. */
    private val priority = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            val src = withContext(Dispatchers.IO) {
                looks.bundledNames().firstOrNull()?.let { runCatching { looks.decodeAsset(it, MAX_SIDE) }.getOrNull() }
            }
            if (src == null) { _state.update { it.copy(noPhoto = true) }; return@launch }
            val pages = RecipeGuideContent.pages
            val todo = pages.indices.flatMap { p -> pages[p].examples.indices.map { p to it } }.toMutableList()
            while (todo.isNotEmpty()) {
                val next = todo.minBy { (p, _) -> if (p >= priority.value) p - priority.value else 100 + p }
                todo.remove(next)
                val (p, i) = next
                val r = pages[p].examples[i].recipe
                val img = runCatching { looks.render(src, r) }.onFailure { Log.w(TAG, "guide ${r.name}: ${it.message}") }.getOrNull() ?: continue
                _state.update { it.copy(images = it.images + (key(p, i) to img)) }
            }
        }
    }

    fun onPage(page: Int) { priority.value = page }

    fun swatches(page: Int, index: Int): List<IntArray> = OnboardingContent.swatches(RecipeGuideContent.pages[page].examples[index].recipe)

    /** Opening the guide counts as seeing it: the camera stops suggesting it. */
    fun markSeen() = viewModelScope.launch { settings.update { it.copy(recipeGuideSeen = true) } }

    companion object {
        private const val TAG = "RecipeGuide"
        private const val MAX_SIDE = 960
        fun key(page: Int, index: Int) = "$page:$index"
    }
}
