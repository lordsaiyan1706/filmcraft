package com.filmcraft.app.camera

import android.net.Uri
import com.filmcraft.camera.capabilities.CameraModule
import com.filmcraft.camera.capabilities.Facing
import com.filmcraft.camera.capabilities.LensOption
import com.filmcraft.camera.controls.CaptureControls
import com.filmcraft.camera.controls.RequestPlan
import com.filmcraft.camera.perf.PerfSnapshot
import com.filmcraft.camera.session.LiveMetadata
import com.filmcraft.camera.session.SessionState
import com.filmcraft.camera.session.LensCheck
import com.filmcraft.gpu.Histogram
import com.filmcraft.recipe.Recipe
import com.filmcraft.recipe.WbPlan
import com.filmcraft.storage.AppSettings

enum class ManualParam { ISO, SHUTTER, EV, FOCUS }

data class CameraUiState(
    val facing: Facing = Facing.BACK,
    val lenses: List<LensOption> = emptyList(),
    val activeLens: LensOption? = null,
    val module: CameraModule? = null,
    val session: SessionState = SessionState.Closed,
    val controls: CaptureControls = CaptureControls(),
    val plan: RequestPlan? = null,
    val wbPlan: WbPlan? = null,
    val recipe: Recipe? = null,
    val lookReady: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val remainingShots: Long = 0,
    val lastPhotoUri: Uri? = null,
    /** Small thumbnail of the last photo (for the gallery button). */
    val lastThumb: android.graphics.Bitmap? = null,
    val capturing: Boolean = false,
    val processing: Int = 0,
    val message: String? = null,
    val manualParam: ManualParam? = null,
    val hasFront: Boolean = false,
    val rawAvailable: Boolean = false,
    val previewAspect: Float = 3f / 4f,
    val lensCheck: LensCheck = LensCheck.Direct,
    /** Every recipe the user can pick: built-ins (with favourite state) and their own. */
    val library: List<Recipe> = emptyList(),
    /** Recipe being edited (a user recipe draft); rendered live instead of [recipe] while set. */
    val editing: Recipe? = null,
    /** True while the draft differs from what is saved. */
    val editingDirty: Boolean = false,
    /** Showing the unprocessed camera image (before/after compare). */
    val compare: Boolean = false,
    /** GPU supports FilmCraft RAW development (half-float render targets). */
    val rawDevelopmentAvailable: Boolean = false,
    /** Multi-frame HDR can run on this phone (GPU and memory tier). */
    val hdrAvailable: Boolean = false,
    /** Recipe editor test shot, rendered with the draft (null when none). */
    val testShot: android.graphics.Bitmap? = null,
    val testShotBusy: Boolean = false,
    /** Draft settings that only apply when a photo is taken and changed since the test shot. */
    val testShotStale: List<String> = emptyList(),
    /** This phone's measured tier, once known. */
    val device: com.filmcraft.app.device.DeviceProfile? = null,
    /** The camera currently delivers Display P3 frames. */
    val wideColorActive: Boolean = false,
    /** Night (vendor extension) mode is on / offered by the current camera. */
    val night: Boolean = false,
    val nightAvailable: Boolean = false,
    /** Night still processing progress 0..100, while a Night photo is being made. */
    val nightProgress: Int? = null,
) {
    /** What the viewfinder and the shutter currently use. */
    val activeLook: Recipe? get() = editing ?: recipe
    val warnings: List<String> get() = plan?.warnings.orEmpty()
}

data class ViewfinderInfo(
    val live: LiveMetadata = LiveMetadata(),
    val histogram: Histogram? = null,
    val perf: PerfSnapshot = PerfSnapshot(),
)
