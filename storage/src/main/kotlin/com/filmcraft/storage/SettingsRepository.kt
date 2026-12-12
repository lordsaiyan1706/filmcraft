package com.filmcraft.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class GridMode { OFF, THIRDS, GOLDEN, CROSSHAIR }

data class AppSettings(
    /** First-launch introduction completed (or skipped). */
    val onboardingDone: Boolean = false,
    /** The first-launch title sequence has been seen (reached the welcome screen, or skipped). */
    val introSeen: Boolean = false,
    /** The recipe guide was opened or its prompt dismissed; the camera stops suggesting it. */
    val recipeGuideSeen: Boolean = false,
    val activeRecipeId: String = "builtin.standard",
    val grid: GridMode = GridMode.THIRDS,
    /** Photo aspect ratio, long side first: "4:3" (the sensor's), "3:2", "16:9" or "1:1". */
    val aspectRatio: String = "4:3",
    val histogram: Boolean = true,
    val focusPeaking: Boolean = false,
    val zebra: Boolean = false,
    val rawEnabled: Boolean = false,
    /** Develop photos from the RAW sensor data with FilmCraft's own pipeline (beta). */
    val rawProcessing: Boolean = false,
    /** Shutter sound: "CLASSIC" (FilmCraft leaf shutter), "SYSTEM" or "OFF". */
    val shutterSound: String = "CLASSIC",
    val shutterHaptics: Boolean = true,
    /** Volume buttons while the camera is open: "SHUTTER" (take a photo) or "VOLUME". */
    val volumeKeys: String = "SHUTTER",
    /** Save front-camera photos mirrored, as the viewfinder shows them. */
    val mirrorSelfies: Boolean = false,
    val shutterAnimation: Boolean = true,
    /** Capture and save in Display P3 (wide colour) where the camera supports it. */
    val wideColor: Boolean = false,
    /** Bind 3x/5x (non-default sensors of a logical camera) to their own sensor. */
    val forceLenses: Boolean = true,
    /** Multi-frame HDR: "OFF", "AUTO" or "ON". */
    val hdrMode: String = "OFF",
    val keepOriginal: Boolean = false,
    /** App-private space for unprocessed sources used to re-render photos (0 = off). */
    val sourceBudgetMb: Int = 1024,
    val jpegQuality: Int = 95,
    val targetFps: Int = 30,
    val perfOverlay: Boolean = false,
    val lastLensKey: String? = null,
    /** Running average of saved JPEG size, used for the remaining-shots estimate. */
    val avgJpegBytes: Long = StorageEstimator.DEFAULT_JPEG_BYTES,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(private val context: Context) {
    private object K {
        val recipe = stringPreferencesKey("active_recipe")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val introSeen = booleanPreferencesKey("intro_seen")
        val recipeGuide = booleanPreferencesKey("recipe_guide_seen")
        val grid = stringPreferencesKey("grid")
        val aspect = stringPreferencesKey("aspect_ratio")
        val histogram = booleanPreferencesKey("histogram")
        val peaking = booleanPreferencesKey("peaking")
        val zebra = booleanPreferencesKey("zebra")
        val raw = booleanPreferencesKey("raw")
        val rawProcessing = booleanPreferencesKey("raw_processing")
        val hdr = stringPreferencesKey("hdr_mode")
        val forceLenses = booleanPreferencesKey("force_lenses")
        val wideColor = booleanPreferencesKey("wide_color")
        val shutterSound = stringPreferencesKey("shutter_sound")
        val shutterHaptics = booleanPreferencesKey("shutter_haptics")
        val volumeKeys = stringPreferencesKey("volume_keys")
        val mirrorSelfies = booleanPreferencesKey("mirror_selfies")
        val shutterAnimation = booleanPreferencesKey("shutter_animation")
        val keepOriginal = booleanPreferencesKey("keep_original")
        val sourceBudget = intPreferencesKey("source_budget_mb")
        val quality = intPreferencesKey("jpeg_quality")
        val fps = intPreferencesKey("target_fps")
        val perf = booleanPreferencesKey("perf_overlay")
        val lens = stringPreferencesKey("last_lens")
        val avgJpeg = longPreferencesKey("avg_jpeg_bytes")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            introSeen = p[K.introSeen] ?: d.introSeen,
            recipeGuideSeen = p[K.recipeGuide] ?: d.recipeGuideSeen,
            activeRecipeId = p[K.recipe] ?: d.activeRecipeId,
            grid = p[K.grid]?.let { runCatching { GridMode.valueOf(it) }.getOrNull() } ?: d.grid,
            aspectRatio = p[K.aspect] ?: d.aspectRatio,
            histogram = p[K.histogram] ?: d.histogram,
            focusPeaking = p[K.peaking] ?: d.focusPeaking,
            zebra = p[K.zebra] ?: d.zebra,
            rawEnabled = p[K.raw] ?: d.rawEnabled,
            rawProcessing = p[K.rawProcessing] ?: d.rawProcessing,
            hdrMode = p[K.hdr] ?: d.hdrMode,
            forceLenses = p[K.forceLenses] ?: d.forceLenses,
            wideColor = p[K.wideColor] ?: d.wideColor,
            shutterSound = p[K.shutterSound] ?: d.shutterSound,
            shutterHaptics = p[K.shutterHaptics] ?: d.shutterHaptics,
            volumeKeys = p[K.volumeKeys] ?: d.volumeKeys,
            mirrorSelfies = p[K.mirrorSelfies] ?: d.mirrorSelfies,
            shutterAnimation = p[K.shutterAnimation] ?: d.shutterAnimation,
            keepOriginal = p[K.keepOriginal] ?: d.keepOriginal,
            sourceBudgetMb = p[K.sourceBudget] ?: d.sourceBudgetMb,
            jpegQuality = (p[K.quality] ?: d.jpegQuality).coerceIn(70, 100),
            targetFps = p[K.fps] ?: d.targetFps,
            perfOverlay = p[K.perf] ?: d.perfOverlay,
            lastLensKey = p[K.lens],
            avgJpegBytes = p[K.avgJpeg] ?: d.avgJpegBytes,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val cur = AppSettings(
                onboardingDone = p[K.onboarding] ?: false,
                introSeen = p[K.introSeen] ?: false,
                recipeGuideSeen = p[K.recipeGuide] ?: false,
                activeRecipeId = p[K.recipe] ?: AppSettings().activeRecipeId,
                grid = p[K.grid]?.let { runCatching { GridMode.valueOf(it) }.getOrNull() } ?: AppSettings().grid,
                aspectRatio = p[K.aspect] ?: AppSettings().aspectRatio,
                histogram = p[K.histogram] ?: true, focusPeaking = p[K.peaking] ?: false, zebra = p[K.zebra] ?: false,
                rawEnabled = p[K.raw] ?: false, rawProcessing = p[K.rawProcessing] ?: false,
                hdrMode = p[K.hdr] ?: AppSettings().hdrMode, forceLenses = p[K.forceLenses] ?: AppSettings().forceLenses, wideColor = p[K.wideColor] ?: false,
                shutterSound = p[K.shutterSound] ?: AppSettings().shutterSound, shutterHaptics = p[K.shutterHaptics] ?: true, volumeKeys = p[K.volumeKeys] ?: AppSettings().volumeKeys, mirrorSelfies = p[K.mirrorSelfies] ?: false,
                shutterAnimation = p[K.shutterAnimation] ?: true, keepOriginal = p[K.keepOriginal] ?: false,
                sourceBudgetMb = p[K.sourceBudget] ?: AppSettings().sourceBudgetMb, jpegQuality = p[K.quality] ?: 95,
                targetFps = p[K.fps] ?: 30, perfOverlay = p[K.perf] ?: false, lastLensKey = p[K.lens],
                avgJpegBytes = p[K.avgJpeg] ?: StorageEstimator.DEFAULT_JPEG_BYTES,
            )
            val n = transform(cur)
            p[K.recipe] = n.activeRecipeId
            p[K.onboarding] = n.onboardingDone
            p[K.introSeen] = n.introSeen
            p[K.recipeGuide] = n.recipeGuideSeen
            p[K.grid] = n.grid.name
            p[K.aspect] = n.aspectRatio
            p[K.histogram] = n.histogram
            p[K.peaking] = n.focusPeaking
            p[K.zebra] = n.zebra
            p[K.raw] = n.rawEnabled
            p[K.rawProcessing] = n.rawProcessing
            p[K.hdr] = n.hdrMode
            p[K.forceLenses] = n.forceLenses
            p[K.wideColor] = n.wideColor
            p[K.shutterSound] = n.shutterSound
            p[K.shutterHaptics] = n.shutterHaptics
            p[K.volumeKeys] = n.volumeKeys
            p[K.mirrorSelfies] = n.mirrorSelfies
            p[K.shutterAnimation] = n.shutterAnimation
            p[K.keepOriginal] = n.keepOriginal
            p[K.sourceBudget] = n.sourceBudgetMb
            p[K.quality] = n.jpegQuality
            p[K.fps] = n.targetFps
            p[K.perf] = n.perfOverlay
            n.lastLensKey?.let { p[K.lens] = it }
            p[K.avgJpeg] = n.avgJpegBytes
        }
    }
}
