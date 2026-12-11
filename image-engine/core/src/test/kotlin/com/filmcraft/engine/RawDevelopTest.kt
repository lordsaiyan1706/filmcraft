package com.filmcraft.engine

import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.math.Mat3
import com.filmcraft.engine.raw.BaseCurve
import com.filmcraft.engine.raw.CfaPattern
import com.filmcraft.engine.raw.DenoiseParams
import com.filmcraft.engine.raw.ExposureMatch
import com.filmcraft.engine.raw.LensShadingMap
import com.filmcraft.engine.raw.NoiseModel
import com.filmcraft.engine.raw.RawDevelop
import com.filmcraft.engine.raw.RawMetadata
import com.filmcraft.engine.raw.SyntheticRaw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

class RawDevelopTest {
    private val ccm = Mat3.of(1.6, -0.45, -0.15, -0.25, 1.5, -0.25, 0.05, -0.55, 1.5)

    private fun meta(cfa: CfaPattern, w: Int, h: Int, shading: LensShadingMap? = null, noise: NoiseModel? = null) = RawMetadata(
        w, h, cfa, black = floatArrayOf(64f, 64f, 64f, 64f), white = 1023f,
        wbGains = floatArrayOf(2.0f, 1f, 1f, 1.7f), ccm = ccm, noise = noise, shading = shading,
    )

    @Test fun gainIndexFollowsCamera2Convention() {
        // GBRG (S25 Ultra main): row 0 = G B, row 1 = R G.
        val p = CfaPattern.GBRG
        assertEquals(1, p.gainIndex(0, 0)) // G on even row
        assertEquals(3, p.gainIndex(1, 0)) // B
        assertEquals(0, p.gainIndex(0, 1)) // R
        assertEquals(2, p.gainIndex(1, 1)) // G on odd row
    }

    @Test fun demosaicIsExactForConstantAndLinearFieldsOnAllPatterns() {
        val w = 24; val h = 18
        for (cfa in CfaPattern.entries) {
            fun field(c: Int, x: Int, y: Int) = 0.2 + 0.1 * c + 0.01 * x + 0.004 * y * (c + 1)
            val n = DoubleArray(w * h) { i -> field(cfa.channel(i % w, i / w), i % w, i / w) }
            val rgb = RawDevelop.demosaic(n, w, h, cfa)
            var maxErr = 0.0
            for (y in 2 until h - 2) for (x in 2 until w - 2) for (c in 0..2) maxErr = maxOf(maxErr, abs(rgb[(y * w + x) * 3 + c] - field(c, x, y)))
            assertTrue("$cfa max error $maxErr", maxErr < 1e-12)
        }
    }

    @Test fun developRecoversSceneThroughWbShadingAndCcm() {
        val w = 32; val h = 24
        val shading = LensShadingMap(3, 3, FloatArray(36) { i -> if ((i / 4) == 4) 1f else 1.4f }) // brighter centre needs less gain
        for (cfa in CfaPattern.entries) {
            val m = meta(cfa, w, h, shading)
            val scene = SyntheticRaw.smoothScene(w, h, detail = 0.06)
            val mosaic = SyntheticRaw.mosaic(scene, m)
            val out = RawDevelop.develop(mosaic, m, gain = 1.0, dn = DenoiseParams(0.0, 0.0))
            val expected = scene.copyOf().also { RawDevelop.render(it, 1.0) }
            var maxErr = 0.0
            for (y in 2 until h - 2) for (x in 2 until w - 2) for (c in 0..2) maxErr = maxOf(maxErr, abs(out[(y * w + x) * 3 + c] - expected[(y * w + x) * 3 + c]))
            assertTrue("$cfa max error $maxErr (10-bit quantisation + smooth-field demosaic)", maxErr < 0.01)
        }
    }

    @Test fun clippedHighlightsBecomeNeutralNotMagenta() {
        val w = 8; val h = 8
        val m = meta(CfaPattern.RGGB, w, h)
        val mosaic = ShortArray(w * h) { 1023 }
        val rgb = RawDevelop.demosaic(RawDevelop.normalize(mosaic, m), w, h, m.cfa)
        RawDevelop.toLinearSrgb(rgb, m)
        val i = (4 * w + 4) * 3
        // White-preserving CCM rows sum to 1, so a clamped neutral stays neutral.
        assertEquals(rgb[i], rgb[i + 1], 1e-9); assertEquals(rgb[i + 2], rgb[i + 1], 1e-9)
    }

    @Test fun denoiseReducesNoiseAndKeepsEdges() {
        val w = 48; val h = 32
        val rnd = java.util.Random(3)
        val s = 2e-4; val o = 4e-6
        val clean = DoubleArray(w * h * 3) { i -> val x = (i / 3) % w; if (x < w / 2) 0.1 else 0.4 }
        val noisy = DoubleArray(w * h * 3) { i ->
            val v = clean[i]; v + sqrt(s * v + o) * 1.8 * rnd.nextGaussian()
        }
        val out = RawDevelop.denoise(noisy, w, h, s, o, DenoiseParams())
        fun std(a: DoubleArray, c: Int, x0: Int, x1: Int): Double {
            val v = (6 until h - 6).flatMap { y -> (x0 until x1).map { x -> a[(y * w + x) * 3 + c] } }
            val m = v.average(); return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        }
        fun chromaStd(a: DoubleArray): Double {
            val v = (6 until h - 6).flatMap { y -> (6 until w / 2 - 6).map { x -> a[(y * w + x) * 3] - a[(y * w + x) * 3 + 1] } }
            val m = v.average(); return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        }
        assertTrue("luma noise not reduced", std(out, 1, 6, w / 2 - 6) < 0.75 * std(noisy, 1, 6, w / 2 - 6))
        assertTrue("chroma noise not reduced", chromaStd(out) < 0.35 * chromaStd(noisy))
        // Edge: contrast across the step stays > 90%.
        val left = (4 until h - 4).map { y -> out[(y * w + w / 2 - 2) * 3 + 1] }.average()
        val right = (4 until h - 4).map { y -> out[(y * w + w / 2 + 1) * 3 + 1] }.average()
        assertTrue("edge softened: ${right - left}", right - left > 0.27)
    }

    @Test fun baseCurveIsMonotoneAndInvertible() {
        var prev = -1.0
        for (i in 0..2000) { val y = BaseCurve.f(i / 100.0); assertTrue(y >= prev); prev = y }
        for (x in listOf(0.01, 0.18, 0.5, 2.0)) assertEquals(x, BaseCurve.inverse(BaseCurve.f(x)), 1e-9)
        val px = doubleArrayOf(0.18, 0.18, 0.18)
        BaseCurve.apply(px)
        assertEquals(px[0], px[1], 1e-12) // neutral stays neutral
    }

    @Test fun exposureMatchHitsIspMedian() {
        val rnd = Random(1)
        val raw = DoubleArray(500) { 0.02 + 0.3 * rnd.nextDouble() }
        val isp = DoubleArray(500) { 0.3 + 0.4 * rnd.nextDouble() }
        val g = ExposureMatch.gain(isp, raw)
        val rendered = TransferFunctions.linearToSrgb(BaseCurve.f(g * ExposureMatch.median(raw)))
        assertEquals(ExposureMatch.median(isp), rendered, 1e-6)
        assertEquals(1.0, ExposureMatch.gain(isp, DoubleArray(10)), 0.0) // black frame: no gain
    }

    @Test fun luminanceSamplesMatchDevelopedLuminance() {
        val w = 32; val h = 24
        val m = meta(CfaPattern.GBRG, w, h)
        val scene = DoubleArray(w * h * 3) { i -> 0.1 + 0.2 * (i % 3) } // flat colour
        val mosaic = SyntheticRaw.mosaic(scene, m)
        val samples = RawDevelop.luminanceSamples(mosaic, m, 4)
        val expected = 0.2126 * 0.1 + 0.7152 * 0.3 + 0.0722 * 0.5
        samples.forEach { assertEquals(expected, it, 0.004) }
    }
}

class RawBurstTest {
    private val ccm = Mat3.of(1.6, -0.45, -0.15, -0.25, 1.5, -0.25, 0.05, -0.55, 1.5)
    private fun meta(w: Int, h: Int) = RawMetadata(
        w, h, CfaPattern.GBRG, floatArrayOf(64f, 64f, 64f, 64f), 1023f, floatArrayOf(2.0f, 1f, 1f, 1.7f), ccm,
        NoiseModel(DoubleArray(4) { 2e-4 }, DoubleArray(4) { 4e-6 }),
    )

    @Test fun quadRoundTripKeepsCfaPhase() {
        val w = 16; val h = 12
        val m = meta(w, h)
        val data = ShortArray(w * h) { (64 + it).toShort() }
        val quad = com.filmcraft.engine.raw.RawQuad.fromMosaic(data, m)
        val back = com.filmcraft.engine.raw.RawQuad.toMosaic(quad, w / 2, h / 2)
        for (i in data.indices) assertEquals((data[i] - 64.0) / (1023 - 64), back[i], 1e-6)
    }

    /** Merged-then-developed equals developing the clean scene, far better than a single noisy frame. */
    @Test fun mergeInQuadsBeforeDevelopingReducesNoise() {
        val w = 384; val h = 288
        val m = meta(w, h)
        val scene = SyntheticRaw.smoothScene(w, h, detail = 0.2)
        val clean = SyntheticRaw.mosaic(scene, m)
        val rnd = java.util.Random(4)
        fun noisy() = ShortArray(clean.size) { i -> (clean[i] + rnd.nextGaussian() * 6.0).roundToInt().coerceIn(0, 1023).toShort() }
        val frames = List(6) { noisy() }
        val quads = frames.map { com.filmcraft.engine.raw.RawQuad.fromMosaic(it, m) }
        val w0 = w / 2; val h0 = h / 2
        val al = com.filmcraft.engine.hdr.TileAligner(1)
        val refP = al.pyramidFromLevel0(com.filmcraft.engine.raw.RawQuad.gray(quads[0], w0, h0), w0, h0)
        val fields = quads.drop(1).map { q ->
            com.filmcraft.engine.hdr.BurstMerge.toQuadUnits(al.align(refP, al.pyramidFromLevel0(com.filmcraft.engine.raw.RawQuad.gray(q, w0, h0), w0, h0)))
        }
        fields.forEach { f -> // static scene: typical displacement ~0
            val e = f.dx.indices.map { maxOf(abs(f.dx[it]), abs(f.dy[it])) }.sorted()
            assertTrue("median displacement ${e[e.size / 2]}", e[e.size / 2] < 0.3f)
        }
        fun d(q: FloatArray) = DoubleArray(q.size) { q[it].toDouble() }
        val merged = com.filmcraft.engine.hdr.BurstMerge.mergeChannels(d(quads[0]), quads.drop(1).map(::d).zip(fields), w0, h0, 4)
        val mosaicMerged = com.filmcraft.engine.raw.RawQuad.toMosaic(FloatArray(merged.size) { merged[it].toFloat() }, w0, h0)
        val mosaicCleanLevels = com.filmcraft.engine.raw.RawQuad.toMosaic(com.filmcraft.engine.raw.RawQuad.fromMosaic(clean, m), w0, h0)
        val mosaicSingle = com.filmcraft.engine.raw.RawQuad.toMosaic(com.filmcraft.engine.raw.RawQuad.fromMosaic(frames[0], m), w0, h0)
        fun rms(a: DoubleArray) = sqrt(a.indices.sumOf { (a[it] - mosaicCleanLevels[it]).let { d -> d * d } } / a.size)
        assertTrue("merged ${rms(mosaicMerged)} vs single ${rms(mosaicSingle)}", rms(mosaicMerged) < 0.55 * rms(mosaicSingle))
        // Developing the merged mosaic works end to end.
        val small = RawMetadata(32, 24, m.cfa, m.black, m.white, m.wbGains, m.ccm, m.noise)
        val out = RawDevelop.developMerged(DoubleArray(32 * 24) { mosaicMerged[(it / 32) * w + it % 32] }, small, 1.0, 6.0)
        assertTrue(out.all { it in 0.0..1.0 })
    }
}

class RawWideColourTest {
    /** A P3 green outside sRGB survives RAW development when the matrix targets P3 (no clipping). */
    @Test fun p3MatrixKeepsColoursOutsideSrgb() {
        val w = 16; val h = 12
        val ccm = Mat3.of(1.6, -0.45, -0.15, -0.25, 1.5, -0.25, 0.05, -0.55, 1.5)
        val srgbToP3 = com.filmcraft.engine.color.RgbColorSpace.SRGB.conversionTo(com.filmcraft.engine.color.RgbColorSpace.DISPLAY_P3)
        val p3ToSrgb = srgbToP3.inverse()
        val p3Green = doubleArrayOf(0.05, 0.5, 0.05) // linear P3, outside sRGB
        val asSrgb = p3ToSrgb.apply(p3Green[0], p3Green[1], p3Green[2])
        assertTrue("test colour must be outside sRGB", asSrgb.any { it < 0 })
        val srgbMeta = RawMetadata(w, h, CfaPattern.RGGB, floatArrayOf(64f, 64f, 64f, 64f), 4095f, floatArrayOf(1.8f, 1f, 1f, 1.6f), ccm)
        // Camera RGB is positive for this colour; build the mosaic through the sRGB model.
        val scene = DoubleArray(w * h * 3) { asSrgb[it % 3] }
        val mosaic = SyntheticRaw.mosaic(scene, srgbMeta)
        val p3Meta = RawMetadata(w, h, srgbMeta.cfa, srgbMeta.black, srgbMeta.white, srgbMeta.wbGains, srgbToP3 * ccm)
        val p3Out = RawDevelop.develop(mosaic, p3Meta, 1.0, DenoiseParams(0.0, 0.0))
        val srgbOut = RawDevelop.develop(mosaic, srgbMeta, 1.0, DenoiseParams(0.0, 0.0))
        val c = (6 * w + 8) * 3
        // In P3 the red/blue channels stay above zero (colour kept); in sRGB they clip to zero.
        assertTrue("P3 keeps red: ${p3Out[c]}", p3Out[c] > 0.05)
        assertEquals(0.0, srgbOut[c], 1e-9)
    }
}
