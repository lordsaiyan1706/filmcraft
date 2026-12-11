package com.filmcraft.camera.session

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.media.Image
import com.filmcraft.engine.math.Mat3
import com.filmcraft.engine.raw.CfaPattern
import com.filmcraft.engine.raw.LensShadingMap
import com.filmcraft.engine.raw.NoiseModel
import com.filmcraft.engine.raw.RawMetadata

/** A RAW_SENSOR frame copied out of the camera buffer, with what is needed to develop it. */
class RawFrame(val data: ShortArray, val meta: RawMetadata)

/**
 * Reads the development data of one RAW frame from its own capture result (falling back to the
 * static characteristics only where Camera2 allows that). Returns null — and the caller falls
 * back to the camera's processed image — when anything essential is missing, rather than
 * developing with guessed values.
 */
object RawExtractor {
    sealed interface Result {
        class Ok(val frame: RawFrame) : Result
        class Unavailable(val reason: String) : Result
    }

    fun extract(image: Image, result: CaptureResult, ch: CameraCharacteristics): Result {
        val cfa = when (ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> CfaPattern.RGGB
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> CfaPattern.GRBG
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> CfaPattern.GBRG
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> CfaPattern.BGGR
            else -> return Result.Unavailable("unsupported colour filter layout")
        }
        val black = result.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)?.takeIf { it.size == 4 }
            ?: ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { p -> FloatArray(4) { i -> p.getOffsetForIndex(i % 2, i / 2).toFloat() } }
            ?: return Result.Unavailable("no black level")
        val white = result.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL)?.toFloat()
            ?: ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)?.toFloat()
            ?: return Result.Unavailable("no white level")
        val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS) ?: return Result.Unavailable("no white-balance gains")
        val transform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM) ?: return Result.Unavailable("no colour matrix")
        val ccm = Mat3.of(*DoubleArray(9) { i -> transform.getElement(i % 3, i / 3).toDouble() })
        if (kotlin.math.abs(ccm.determinant()) < 1e-6) return Result.Unavailable("singular colour matrix")
        val noise = result.get(CaptureResult.SENSOR_NOISE_PROFILE)?.takeIf { it.size >= 4 }?.let { prof ->
            NoiseModel(DoubleArray(4) { prof[it].first }, DoubleArray(4) { prof[it].second })
        }
        val shading = result.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP)?.let { m ->
            if (m.columnCount < 2 || m.rowCount < 2) null
            else LensShadingMap(m.columnCount, m.rowCount, FloatArray(m.columnCount * m.rowCount * 4) { i ->
                val ch4 = i % 4; val cell = i / 4
                m.getGainFactor(ch4, cell % m.columnCount, cell / m.columnCount)
            })
        }
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        if (plane.pixelStride != 2) return Result.Unavailable("unexpected RAW pixel stride ${plane.pixelStride}")
        val buf = plane.buffer.duplicate().order(java.nio.ByteOrder.nativeOrder())
        val data = ShortArray(w * h)
        val row = java.nio.ShortBuffer.wrap(data)
        for (y in 0 until h) {
            buf.position(y * plane.rowStride)
            val rowBuf = buf.slice().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
            rowBuf.limit(w)
            row.position(y * w)
            row.put(rowBuf)
        }
        return try {
            Result.Ok(
                RawFrame(
                    data,
                    RawMetadata(
                        w, h, cfa, black, white,
                        floatArrayOf(gains.red, gains.greenEven, gains.greenOdd, gains.blue),
                        ccm, noise, shading,
                    ),
                ),
            )
        } catch (t: IllegalArgumentException) {
            Result.Unavailable(t.message ?: "invalid RAW metadata")
        }
    }
}
