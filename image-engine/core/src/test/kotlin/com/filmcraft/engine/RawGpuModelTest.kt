package com.filmcraft.engine

import com.filmcraft.engine.lut.HalfFloat
import com.filmcraft.engine.math.Mat3
import com.filmcraft.engine.raw.CfaPattern
import com.filmcraft.engine.raw.DenoiseParams
import com.filmcraft.engine.raw.LensShadingMap
import com.filmcraft.engine.raw.NoiseModel
import com.filmcraft.engine.raw.RawDevelop
import com.filmcraft.engine.raw.RawMetadata
import com.filmcraft.engine.raw.SyntheticRaw
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Same synthetic frame as the on-device RAW parity check. Models an ideal GPU (half-float
 * intermediates between passes, dither, 8-bit rounding) and checks it passes the device limits,
 * so a device failure indicates a real GPU deviation.
 */
class RawGpuModelTest {
    private fun half(a: DoubleArray) { for (i in a.indices) a[i] = HalfFloat.toFloat(HalfFloat.fromFloat(a[i].toFloat())).toDouble() }

    @Test fun idealGpuPassesDeviceLimits() {
        val w = 192; val h = 144
        val noise = NoiseModel(DoubleArray(4) { 2e-4 }, DoubleArray(4) { 4e-6 })
        val shading = LensShadingMap(5, 4, FloatArray(80) { i -> val cell = i / 4; val c = cell % 5; val r = cell / 5; (1.0 + 0.12 * ((c - 2) * (c - 2) + (r - 1.5) * (r - 1.5))).toFloat() })
        val meta = RawMetadata(
            w, h, CfaPattern.GBRG, floatArrayOf(64f, 64f, 64f, 64f), 1023f, floatArrayOf(2.05f, 1f, 1f, 1.62f),
            Mat3.of(1.62, -0.48, -0.14, -0.22, 1.47, -0.25, 0.04, -0.58, 1.54), noise, shading,
        )
        val rnd = java.util.Random(11)
        val mosaic = SyntheticRaw.mosaic(SyntheticRaw.smoothScene(w, h), meta).let { m ->
            ShortArray(m.size) { i -> (m[i] + rnd.nextGaussian() * 2.5).roundToInt().coerceIn(0, 1023).toShort() }
        }
        val gain = 1.4
        val expected = RawDevelop.develop(mosaic, meta, gain)

        val n = RawDevelop.normalize(mosaic, meta).also(::half)
        val rgb = RawDevelop.demosaic(n, w, h, meta.cfa)
        RawDevelop.toLinearSrgb(rgb, meta); half(rgb)
        val den = RawDevelop.denoise(rgb, w, h, noise.meanS, noise.meanO, DenoiseParams()).also(::half)
        RawDevelop.render(den, gain); half(den)
        val dither = java.util.Random(5)
        val errors = ArrayList<Double>()
        for (y in 8 until h - 8) for (x in 8 until w - 8) {
            val o = (y * w + x) * 3
            val d = dither.nextDouble() - 0.5
            errors += (0..2).maxOf { c -> abs(((den[o + c] + d / 255).coerceIn(0.0, 1.0) * 255).roundToInt() - expected[o + c] * 255) }
        }
        errors.sort()
        val mean = errors.average(); val p99 = errors[(errors.size - 1) * 99 / 100]; val mx = errors.last()
        println("raw ideal-GPU model: mean %.3f p99 %.3f max %.3f".format(mean, p99, mx))
        assertTrue("mean $mean p99 $p99 max $mx", mean <= 1.0 && p99 <= 3.0 && mx <= 8.0)
    }
}
