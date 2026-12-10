package com.filmcraft.engine.color

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/**
 * Transfer functions. Both sRGB and Display P3 use the IEC 61966-2-1 sRGB curve.
 * Functions are sign-preserving so out-of-gamut intermediates are not silently clipped.
 */
object TransferFunctions {
    fun srgbToLinear(v: Double): Double {
        val a = abs(v)
        val r = if (a <= 0.04045) a / 12.92 else ((a + 0.055) / 1.055).pow(2.4)
        return r * sign(v)
    }

    fun linearToSrgb(v: Double): Double {
        val a = abs(v)
        val r = if (a <= 0.0031308) a * 12.92 else 1.055 * a.pow(1.0 / 2.4) - 0.055
        return r * sign(v)
    }
}

/** How pixel values entering the engine are encoded. */
enum class InputEncoding {
    /** Display-referred, sRGB transfer (camera YUV/JPEG, already tone-mapped by the ISP). */
    SRGB_DISPLAY,
    /** Scene-linear values (developed RAW). Not used by the YUV path. */
    SCENE_LINEAR,
}
