package com.filmcraft.engine

import com.filmcraft.engine.color.OkLab
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.grain.GrainModel
import com.filmcraft.engine.lut.HalfFloat
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.pipeline.ColorPipeline
import com.filmcraft.engine.pipeline.GrainCharacter
import com.filmcraft.engine.pipeline.GrainParams
import com.filmcraft.engine.tone.ToneParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

class LutAndGrainTest {
    private fun lab(e: DoubleArray): DoubleArray {
        val v = DoubleArray(3) { TransferFunctions.srgbToLinear(e[it]) }
        RgbColorSpace.SRGB.toXyz.applyInPlace(v); OkLab.fromXyz(v); return v
    }

    @Test fun identityLutIsExact() {
        val lut = Lut3D.identity(17)
        val out = DoubleArray(3)
        lut.sampleTetrahedral(0.3, 0.71, 0.05, out)
        assertArrayEquals(doubleArrayOf(0.3, 0.71, 0.05), out, 1e-6)
        lut.sampleTrilinear(0.3, 0.71, 0.05, out)
        assertArrayEquals(doubleArrayOf(0.3, 0.71, 0.05), out, 1e-6)
    }

    @Test fun bakedLutMatchesAnalyticPipeline() {
        val rnd = Random(7)
        for (profile in listOf(FilmProfiles.VIVID, FilmProfiles.NEGATIVE, FilmProfiles.MONO_HARD)) {
            val params = ColorParams(
                profile = profile,
                tone = ToneParams(baseContrast = profile.contrast, toe = profile.toe, rolloff = profile.rolloff),
                colorChrome = 1.0, blueChrome = 0.5,
            )
            val lut = LutBaker.bake(params, threads = 4)
            val pipe = ColorPipeline(params)
            val tet = ArrayList<Double>(); val tri = ArrayList<Double>()
            val out = DoubleArray(3)
            repeat(20000) {
                val inp = doubleArrayOf(rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble())
                val ref = lab(pipe.process(inp[0], inp[1], inp[2]))
                lut.sampleTetrahedral(inp[0], inp[1], inp[2], out)
                tet += OkLab.deltaE(ref, lab(out))
                lut.sampleTrilinear(inp[0], inp[1], inp[2], out)
                tri += OkLab.deltaE(ref, lab(out))
            }
            tet.sort(); tri.sort()
            val mean = tet.average(); val p999 = tet[(tet.size * 0.999).toInt()]; val max = tet.last()
            println("LUT 65^3 ${profile.id}: tetra mean=%.5f p99.9=%.5f max=%.5f | trilinear p99.9=%.5f max=%.5f"
                .format(mean, p999, max, tri[(tri.size * 0.999).toInt()], tri.last()))
            // Oklab JND is ~0.002-0.005: mean error is far below it; only isolated samples at the
            // edges of the RGB cube (extreme out-of-gamut colours) approach a few JNDs.
            assertTrue("${profile.id} mean tetra dE $mean", mean < 0.0015)
            assertTrue("${profile.id} p99.9 tetra dE $p999", p999 < 0.012)
            assertTrue("${profile.id} max tetra dE $max", max < 0.02)
            assertTrue("${profile.id} max trilinear dE ${tri.last()}", tri.last() < 0.025)
        }
    }

    @Test fun lutBakingIsDeterministicAcrossThreads() {
        val params = ColorParams(profile = FilmProfiles.CINE)
        val a = LutBaker.bake(params, size = 17, threads = 1)
        val b = LutBaker.bake(params, size = 17, threads = 3)
        assertArrayEquals(a.data, b.data, 0f)
    }

    @Test fun halfFloatRoundTrip() {
        var x = 0.0f
        while (x <= 1.0f) {
            val r = HalfFloat.toFloat(HalfFloat.fromFloat(x))
            assertEquals(x, r, maxOf(x * 0.0005f, 1e-7f))
            x += 0.0007f
        }
        assertEquals(1.0f, HalfFloat.toFloat(HalfFloat.ONE), 0f)
        assertEquals(-2.5f, HalfFloat.toFloat(HalfFloat.fromFloat(-2.5f)), 0f)
    }

    @Test fun pcgMatchesUnsignedReference() {
        fun ref(v: Long): Long {
            val m = 0xFFFFFFFFL
            val state = (v * 747796405L + 2891336453L) and m
            val word = (((state ushr ((state ushr 28) + 4).toInt()) xor state) * 277803737L) and m
            return ((word ushr 22) xor word) and m
        }
        for (v in listOf(0, 1, 2, 12345, -1, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals(ref(v.toLong() and 0xFFFFFFFFL), GrainModel.pcg(v).toLong() and 0xFFFFFFFFL)
        }
    }

    @Test fun grainIsZeroMeanUnitVarianceAndUncorrelatedAtDistance() {
        val n = 300
        var sum = 0.0; var sq = 0.0; var corr = 0.0
        for (y in 0 until n) for (x in 0 until n) {
            val v = GrainModel.noise(x.toDouble(), y.toDouble(), 1.5, 0.5, 99, 0)
            sum += v; sq += v * v
            corr += v * GrainModel.noise(x + 37.0, y + 11.0, 1.5, 0.5, 99, 0)
        }
        val count = n * n.toDouble()
        val mean = sum / count
        val std = sqrt(sq / count - mean * mean)
        assertEquals(0.0, mean, 0.03)
        assertEquals(1.0, std, 0.2)
        assertEquals(0.0, corr / count / (std * std), 0.03)
    }

    @Test fun grainHasNoPeriodicity() {
        // Compare rows far apart: a tiled texture would repeat exactly.
        val a = DoubleArray(512) { GrainModel.noise(it.toDouble(), 10.0, 1.0, 1.0, 5, 0) }
        for (offset in listOf(256, 512, 1024, 2048, 4096)) {
            val b = DoubleArray(512) { GrainModel.noise(it.toDouble(), 10.0 + offset, 1.0, 1.0, 5, 0) }
            val diff = a.indices.sumOf { abs(a[it] - b[it]) } / a.size
            assertTrue("rows at offset $offset look identical", diff > 0.3)
        }
    }

    @Test fun grainVariesBetweenCapturesAndChannels() {
        val a = GrainModel.noise(100.0, 200.0, 1.2, 0.5, 1, 0)
        assertNotEquals(a, GrainModel.noise(100.0, 200.0, 1.2, 0.5, 2, 0), 1e-9)
        assertNotEquals(a, GrainModel.noise(100.0, 200.0, 1.2, 0.5, 1, 1), 1e-9)
    }

    @Test fun grainResponseFadesAtExtremes() {
        val p = GrainParams(strength = 1.0, character = GrainCharacter.CLASSIC)
        assertEquals(0.0, GrainModel.luminanceResponse(0.0, p), 1e-9)
        assertEquals(0.0, GrainModel.luminanceResponse(1.0, p), 1e-9)
        assertTrue(GrainModel.luminanceResponse(0.5, p) > GrainModel.luminanceResponse(0.95, p))
        val pushed = GrainParams(character = GrainCharacter.PUSHED)
        assertTrue(GrainModel.luminanceResponse(0.15, pushed) > GrainModel.luminanceResponse(0.15, p))
    }

    @Test fun pipelineBakePerformanceIsReasonable() {
        val params = ColorParams(profile = FilmProfiles.NEGATIVE, colorChrome = 1.0)
        val t0 = System.nanoTime()
        LutBaker.bake(params, threads = 4)
        val ms = (System.nanoTime() - t0) / 1e6
        println("65^3 LUT bake (4 threads, host JVM): ${"%.0f".format(ms)} ms")
        assertTrue(ms < 20_000)
        // Sanity: pipeline constructs quickly.
        ColorPipeline(params)
    }
}
