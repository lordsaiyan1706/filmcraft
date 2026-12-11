package com.filmcraft.engine

import com.filmcraft.engine.hdr.AlignmentField
import com.filmcraft.engine.hdr.BurstMerge
import com.filmcraft.engine.hdr.ExposureState
import com.filmcraft.engine.hdr.HdrMode
import com.filmcraft.engine.hdr.HdrPlanner
import com.filmcraft.engine.hdr.LocalTone
import com.filmcraft.engine.hdr.TileAligner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class HdrTest {
    private val s25 = ExposureState(iso = 100, exposureNs = 10_000_000, isoRange = 12..3200, exposureRangeNs = 83_490L..176_037_266L, highlightClip = 0.0, recipeDrStops = 0)

    @Test fun plannerRules() {
        assertNull(HdrPlanner.plan(HdrMode.OFF, s25.copy(highlightClip = 0.5)))
        assertNull(HdrPlanner.plan(HdrMode.AUTO, s25)) // nothing to gain
        val bright = HdrPlanner.plan(HdrMode.AUTO, s25.copy(highlightClip = 0.05))!!
        assertEquals(2.0, bright.extraStops, 1e-9)
        assertEquals(2_500_000L, bright.exposureNs)
        assertEquals(100, bright.iso)
        // Recipe DR200 already darkens 1 EV: only 1 more.
        assertEquals(1.0, HdrPlanner.plan(HdrMode.AUTO, s25.copy(highlightClip = 0.05, recipeDrStops = 1))!!.extraStops, 1e-9)
        // Low light: long AE exposure is capped at 1/15 s per frame, ISO rises, more frames.
        val dark = HdrPlanner.plan(HdrMode.AUTO, s25.copy(iso = 800, exposureNs = 100_000_000))!!
        assertEquals(HdrPlanner.MAX_FRAME_EXPOSURE_NS, dark.exposureNs)
        assertEquals(1200, dark.iso)
        assertTrue(dark.frames in 3..HdrPlanner.MAX_FRAMES)
        // ISO ceiling: the shortfall shows up as additional darkening, reported honestly.
        val ceiling = HdrPlanner.plan(HdrMode.AUTO, s25.copy(iso = 3200, exposureNs = 133_333_333))!!
        assertEquals(3200, ceiling.iso)
        assertEquals(1.0, ceiling.extraStops, 1e-6)
    }

    /** Non-periodic multi-scale value noise (like real scene texture), sampled at (x + ox, y + oy). */
    private fun scene(x: Double, y: Double): Double {
        fun hash(i: Int, j: Int, k: Int): Double {
            var h = i * 374761393 + j * 668265263 + k * 1274126177
            h = (h xor (h ushr 13)) * 1274126177
            return ((h xor (h ushr 16)) and 0xFFFF) / 65535.0
        }
        fun vnoise(x: Double, y: Double, k: Int): Double {
            val xi = kotlin.math.floor(x).toInt(); val yi = kotlin.math.floor(y).toInt()
            val fx = x - xi; val fy = y - yi
            val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
            val a = hash(xi, yi, k) * (1 - sx) + hash(xi + 1, yi, k) * sx
            val b = hash(xi, yi + 1, k) * (1 - sx) + hash(xi + 1, yi + 1, k) * sx
            return a * (1 - sy) + b * sy
        }
        return 0.2 + 0.35 * vnoise(x / 96, y / 96, 1) + 0.25 * vnoise(x / 24, y / 24, 2) + 0.15 * vnoise(x / 6, y / 6, 3)
    }

    private fun texture(w: Int, h: Int, ox: Double, oy: Double, noise: Double, seed: Long): ByteArray {
        val rnd = java.util.Random(seed)
        return ByteArray(w * h) { i ->
            val v = scene(i % w + ox, i / w + oy)
            ((v + noise * rnd.nextGaussian()) * 255).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    @Test fun alignerRecoversTranslationAndNoise() {
        val w = 640; val h = 480
        val al = TileAligner(threads = 2)
        val ref = al.pyramid(texture(w, h, 0.0, 0.0, 0.01, 1), w, h)
        // Alternate frame content shifted: alt(x) = scene(x + d) -> the matching alt pixel is at x - d.
        val alt = al.pyramid(texture(w, h, 13.5, -7.25, 0.01, 2), w, h)
        val f = al.align(ref, alt)
        val errs = (0 until f.tilesX * f.tilesY).map { i -> maxOf(abs(f.dx[i] - -13.5f), abs(f.dy[i] - 7.25f)) }.sorted()
        assertTrue("median error ${errs[errs.size / 2]}", errs[errs.size / 2] < 0.5)
        assertTrue("90th pct error ${errs[errs.size * 9 / 10]}", errs[errs.size * 9 / 10] < 1.0)
        assertTrue("noise estimate ${f.noiseSigma}", f.noiseSigma in 0.006..0.016)
    }

    @Test fun alignerFollowsLargeMotion() {
        val w = 640; val h = 480
        val al = TileAligner(threads = 2)
        val f = al.align(al.pyramid(texture(w, h, 0.0, 0.0, 0.0, 1), w, h), al.pyramid(texture(w, h, -95.0, 60.0, 0.0, 1), w, h))
        val c = (f.tilesY / 2) * f.tilesX + f.tilesX / 2
        assertEquals(95f, f.dx[c], 1f); assertEquals(-60f, f.dy[c], 1f)
    }

    private fun rgb(w: Int, h: Int, noise: Double, seed: Long, blob: Boolean = false): DoubleArray {
        val rnd = java.util.Random(seed)
        return DoubleArray(w * h * 3) { i ->
            val p = i / 3; val x = p % w; val y = p / w
            val base = if (blob && x in 10..20 && y in 10..20) 0.95 else 0.3 + 0.2 * sin(x * 0.2) * sin(y * 0.15)
            (base + noise * rnd.nextGaussian()).coerceIn(0.0, 1.0)
        }
    }

    @Test fun mergeReducesNoiseAndRejectsGhosts() {
        val w = 48; val h = 40; val sigma = 0.02
        val zero = AlignmentField(2, 2, 32, FloatArray(4), FloatArray(4), sigma)
        val clean = rgb(w, h, 0.0, 0)
        val ref = rgb(w, h, sigma, 1)
        val alts = (2..5).map { s -> rgb(w, h, sigma, s.toLong(), blob = s == 3) to zero }
        val out = BurstMerge.merge(ref, alts, w, h)
        fun rms(a: DoubleArray, region: (Int, Int) -> Boolean): Double {
            val d = (0 until w * h).filter { region(it % w, it / w) }.map { val o = it * 3 + 1; a[o] - clean[o] }
            return sqrt(d.sumOf { it * it } / d.size)
        }
        val outside = { x: Int, y: Int -> x > 24 && y > 24 }
        assertTrue("noise not reduced: ${rms(out, outside)} vs ${rms(ref, outside)}", rms(out, outside) < 0.6 * rms(ref, outside))
        // The object that appeared in one frame does not ghost into the result.
        val inBlob = { x: Int, y: Int -> x in 12..18 && y in 12..18 }
        val meanBlob = (0 until w * h).filter { inBlob(it % w, it / w) }.map { out[it * 3 + 1] }.average()
        val meanClean = (0 until w * h).filter { inBlob(it % w, it / w) }.map { clean[it * 3 + 1] }.average()
        assertEquals(meanClean, meanBlob, 0.03)
    }

    @Test fun localToneLiftsShadowsHoldsHighlightsWithoutHalos() {
        val w = 128; val h = 96
        // Left half dark interior, right half bright window; fine texture everywhere.
        val img = DoubleArray(w * h * 3) { i ->
            val p = i / 3; val x = p % w; val y = p / w
            (if (x < w / 2) 0.12 else 0.85) + 0.03 * sin(x * 0.9) * sin(y * 0.7)
        }
        val (cells, cw, ch) = LocalTone.cells(img, w, h)
        val grid = LocalTone.grid(cells, cw, ch, strength = 0.4)
        val out = img.copyOf().also { LocalTone.apply(it, w, h, grid) }
        fun mean(a: DoubleArray, x0: Int, x1: Int) = (8 until h - 8).flatMap { y -> (x0 until x1).map { x -> a[(y * w + x) * 3 + 1] } }.average()
        assertTrue("shadows not lifted", mean(out, 8, 56) > mean(img, 8, 56) + 0.03)
        assertTrue("highlights not held", mean(out, 72, 120) <= mean(img, 72, 120) + 1e-9)
        // No halo: the dark pixels right next to the edge are lifted like the rest of the dark side.
        assertEquals(mean(out, 8, 40), mean(out, 58, 63), 0.03)
        // Local texture survives (contrast within the dark side is not flattened).
        val tex = (8 until 56).map { x -> out[(47 * w + x) * 3 + 1] } // row where the texture has full amplitude
        assertTrue((tex.max() - tex.min()) > 0.03)
    }
}

class HdrSelfTestDataTest {
    /** Same frames as the on-device HDR parity check: alignment must be right before comparing GPU and CPU. */
    @Test fun selfTestFramesAlign() {
        val w = 256; val h = 192
        fun frame(ox: Double, oy: Double, seed: Long): ByteArray {
            val rnd = java.util.Random(seed)
            return ByteArray(w * h) { i ->
                val x = i % w + ox; val y = i / w + oy
                val v = com.filmcraft.engine.hdr.SyntheticTexture.at(x, y)
                ((v + 0.015 * rnd.nextGaussian()) * 255).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        val al = TileAligner(2)
        val ref = al.pyramid(frame(0.0, 0.0, 1), w, h)
        for ((ox, oy) in listOf(3.0 to -2.0, -4.0 to 1.5, 1.0 to 4.0)) {
            val f = al.align(ref, al.pyramid(frame(ox, oy, 7), w, h))
            val errs = (0 until f.tilesX * f.tilesY).map { i -> maxOf(abs(f.dx[i] + ox.toFloat()), abs(f.dy[i] + oy.toFloat())) }.sorted()
            assertTrue("shift ($ox,$oy): median error ${errs[errs.size / 2]}", errs[errs.size / 2] < 0.5)
        }
    }
}
