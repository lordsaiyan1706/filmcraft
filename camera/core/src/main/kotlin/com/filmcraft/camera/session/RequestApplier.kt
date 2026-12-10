package com.filmcraft.camera.session

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.MeteringRectangle
import android.os.Build
import android.util.Range
import com.filmcraft.camera.controls.AePlan
import com.filmcraft.camera.controls.AfPlan
import com.filmcraft.camera.controls.FlashPlan
import com.filmcraft.camera.controls.MeteringRect
import com.filmcraft.camera.controls.RequestPlan
import com.filmcraft.recipe.HalAwb

/** Writes a [RequestPlan] onto a Camera2 request builder. */
object RequestApplier {
    fun apply(b: CaptureRequest.Builder, p: RequestPlan) {
        b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        b.set(
            CaptureRequest.CONTROL_AE_MODE,
            when (p.ae) {
                AePlan.OFF -> CameraMetadata.CONTROL_AE_MODE_OFF
                AePlan.ON -> CameraMetadata.CONTROL_AE_MODE_ON
                AePlan.ON_AUTO_FLASH -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                AePlan.ON_ALWAYS_FLASH -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            },
        )
        if (p.ae == AePlan.OFF) {
            p.sensitivity?.let { b.set(CaptureRequest.SENSOR_SENSITIVITY, it) }
            p.exposureTimeNs?.let { b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, it) }
            p.frameDurationNs?.let { b.set(CaptureRequest.SENSOR_FRAME_DURATION, it) }
        } else {
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, p.aeCompensationIndex)
            b.set(CaptureRequest.CONTROL_AE_LOCK, p.aeLock)
            p.fpsRange?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.lower, it.upper)) }
        }
        b.set(CaptureRequest.CONTROL_AE_REGIONS, p.aeRegions.toCamera2())
        b.set(
            CaptureRequest.CONTROL_AF_MODE,
            when (p.af) {
                AfPlan.OFF -> CameraMetadata.CONTROL_AF_MODE_OFF
                AfPlan.AUTO -> CameraMetadata.CONTROL_AF_MODE_AUTO
                AfPlan.CONTINUOUS_PICTURE -> CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            },
        )
        p.focusDistance?.let { b.set(CaptureRequest.LENS_FOCUS_DISTANCE, it) }
        b.set(CaptureRequest.CONTROL_AF_REGIONS, p.afRegions.toCamera2())
        if (p.awb == HalAwb.CCT && Build.VERSION.SDK_INT >= 36 && p.cctKelvin != null) {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_CCT)
            b.set(CaptureRequest.COLOR_CORRECTION_COLOR_TEMPERATURE, p.cctKelvin)
            b.set(CaptureRequest.COLOR_CORRECTION_COLOR_TINT, p.cctTint ?: 0)
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, awbConstant(p.awb))
        }
        b.set(CaptureRequest.CONTROL_AWB_LOCK, p.awbLock)
        b.set(CaptureRequest.FLASH_MODE, if (p.flash == FlashPlan.TORCH) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)
        p.zoomRatio?.let { b.set(CaptureRequest.CONTROL_ZOOM_RATIO, it) }
        p.ois?.let {
            b.set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (it) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF,
            )
        }
    }

    fun awbConstant(a: HalAwb) = when (a) {
        HalAwb.AUTO, HalAwb.CCT -> CameraMetadata.CONTROL_AWB_MODE_AUTO
        HalAwb.DAYLIGHT -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
        HalAwb.CLOUDY -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
        HalAwb.SHADE -> CameraMetadata.CONTROL_AWB_MODE_SHADE
        HalAwb.INCANDESCENT -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
        HalAwb.FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
        HalAwb.WARM_FLUORESCENT -> CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT
    }

    private fun List<MeteringRect>.toCamera2(): Array<MeteringRectangle>? =
        if (isEmpty()) null else map { MeteringRectangle(it.x, it.y, it.width, it.height, it.weight) }.toTypedArray()

    fun afStateName(v: Int?) = when (v) {
        CameraMetadata.CONTROL_AF_STATE_INACTIVE -> "INACTIVE"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN -> "SCANNING"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "FOCUSED"
        CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN -> "SCANNING"
        CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED -> "LOCKED"
        CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "FAILED"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "UNFOCUSED"
        else -> "INACTIVE"
    }

    fun aeStateName(v: Int?) = when (v) {
        CameraMetadata.CONTROL_AE_STATE_SEARCHING -> "SEARCHING"
        CameraMetadata.CONTROL_AE_STATE_CONVERGED -> "CONVERGED"
        CameraMetadata.CONTROL_AE_STATE_LOCKED -> "LOCKED"
        CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED -> "FLASH_REQUIRED"
        CameraMetadata.CONTROL_AE_STATE_PRECAPTURE -> "PRECAPTURE"
        else -> "INACTIVE"
    }

    fun awbStateName(v: Int?) = when (v) {
        CameraMetadata.CONTROL_AWB_STATE_SEARCHING -> "SEARCHING"
        CameraMetadata.CONTROL_AWB_STATE_CONVERGED -> "CONVERGED"
        CameraMetadata.CONTROL_AWB_STATE_LOCKED -> "LOCKED"
        else -> "INACTIVE"
    }
}
