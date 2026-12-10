package com.filmcraft.camera.controls

/** User-facing capture controls. Pure data; [RequestPlanner] turns it into hardware settings. */
enum class ExposureMode { AUTO, MANUAL }

enum class Metering(val label: String) { MULTI("Multi"), CENTER("Center"), SPOT("Spot") }

enum class FlashMode(val label: String) { OFF("Off"), AUTO("Auto"), ON("On"), TORCH("Torch") }

sealed interface FocusMode {
    /** Continuous AF. */
    data object Continuous : FocusMode
    /** Single AF at [point] (normalised display coordinates), then held. */
    data class Locked(val point: NormPoint?, val triggerId: Long) : FocusMode
    /** Manual focus distance in diopters (0 = infinity). */
    data class Manual(val diopters: Float) : FocusMode
}

/** Point in normalised display coordinates of the visible preview (0..1, origin top-left). */
data class NormPoint(val x: Float, val y: Float)

data class CaptureControls(
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    /** Manual ISO as chosen by the user (effective ISO, including DR compensation). */
    val iso: Int = 200,
    val exposureTimeNs: Long = 8_333_333,
    /** Exposure compensation in EV (auto mode). */
    val evCompensation: Float = 0f,
    val aeLock: Boolean = false,
    val awbLock: Boolean = false,
    val metering: Metering = Metering.MULTI,
    /** Where CENTER/SPOT metering is aimed (null = frame centre). */
    val meteringPoint: NormPoint? = null,
    val focus: FocusMode = FocusMode.Continuous,
    val flash: FlashMode = FlashMode.OFF,
    /** Preview frame rate target. 60 is used only when the hardware advertises it. */
    val targetFps: Int = 30,
    val opticalStabilization: Boolean = true,
)
