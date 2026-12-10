package com.filmcraft.camera.capabilities

import android.hardware.camera2.CameraManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class CapabilityReport(
    val schema: Int = 1,
    val device: DeviceInfo,
    val modules: List<CameraModule>,
    val lensOptions: List<LensOption>,
    val notes: List<String>,
)

@Serializable
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val device: String,
    val sdkInt: Int,
    val release: String,
    val securityPatch: String,
    val socModel: String,
)

/**
 * Single source of truth for camera hardware capabilities. Discovery runs once per process
 * (cameras do not change at runtime on phones) on a background dispatcher.
 */
@Singleton
class CameraCapabilityRepository @Inject constructor(private val manager: CameraManager) {
    private val mutex = Mutex()
    @Volatile private var cached: List<CameraModule>? = null

    suspend fun modules(): List<CameraModule> = mutex.withLock {
        cached ?: withContext(Dispatchers.IO) { CapabilityExtractor(manager).extractAll() }.also { cached = it }
    }

    suspend fun module(id: String): CameraModule? = modules().firstOrNull { it.id == id }

    suspend fun lensOptions(facing: Facing): List<LensOption> = LensClassifier.classify(modules(), facing)

    suspend fun report(device: DeviceInfo): CapabilityReport {
        val mods = modules()
        val lenses = LensClassifier.classify(mods, Facing.BACK) + LensClassifier.classify(mods, Facing.FRONT)
        return CapabilityReport(device = device, modules = mods, lensOptions = lenses, notes = CapabilityNotes.derive(mods, lenses))
    }

    companion object {
        val reportJson = Json { prettyPrint = true; encodeDefaults = false }
    }
}

/** Human-readable findings about the hardware that matter to the app. */
object CapabilityNotes {
    fun derive(mods: List<CameraModule>, lenses: List<LensOption>): List<String> {
        val notes = mutableListOf<String>()
        val back = mods.filter { it.facing == Facing.BACK }
        notes += "Camera ids exposed to apps: ${mods.filter { it.openable }.joinToString { "${it.id}(${it.facing}${if (it.isLogicalMultiCamera) ",logical" else ""})" }}"
        back.filter { it.isLogicalMultiCamera }.forEach {
            notes += "Logical camera ${it.id} exposes physical ids ${it.physicalIds} with zoom ratio ${it.zoomRatioRange?.lower}..${it.zoomRatioRange?.upper}"
        }
        lenses.forEach {
            notes += "Lens ${it.label}x (${it.facing}): sensor ${it.sensorId}, ~${it.equivalentFocalMm?.let { f -> "%.0f".format(f) }}mm eq, via ${it.strategy}" +
                if (it.strategy == LensStrategy.LOGICAL_ZOOM) " (zoomRatio ${"%.2f".format(it.zoomRatio)}; HAL chooses the sensor, verified per frame)" else ""
        }
        back.forEach { m ->
            val yuv = m.stream(Fmt.YUV_420_888)?.max
            val raw = m.stream(Fmt.RAW_SENSOR)?.max
            val maxRes = m.maxResolutionStreams.firstOrNull { it.format == Fmt.RAW_SENSOR || it.format == Fmt.JPEG }?.max
            notes += "Camera ${m.id}: level=${m.hardwareLevel}, YUV max=$yuv, RAW=${if (m.supportsRaw) raw.toString() else "no"}, " +
                "manualSensor=${m.supportsManualSensor}, ultraHighRes=${m.supportsUltraHighResolution}${maxRes?.let { ", max-res mode=$it" } ?: ""}"
        }
        if (mods.none { it.colorTemperatureRange != null }) notes += "COLOR_CORRECTION_MODE_CCT not reported: Kelvin WB will be engine-side relative to the HAL daylight preset."
        return notes
    }
}
