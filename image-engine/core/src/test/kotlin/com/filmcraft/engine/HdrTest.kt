package com.filmcraft.engine

import com.filmcraft.engine.hdr.AlignmentField
import com.filmcraft.engine.hdr.FrameSelector
import com.filmcraft.engine.hdr.BurstMerge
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
    @Test fun plannerRules() {
        assertEquals(0, HdrPlanner.extraStops(HdrMode.OFF))
        assertEquals(1, HdrPlanner.extraStops(HdrMode.AUTO))
        assertEquals(2, HdrPlanner.extraStops(HdrMode.ON))
        assertEquals(1, HdrPlanner.frames(HdrMode.OFF, 100, 0))
        assertEquals(4, HdrPlanner.frames(HdrMode.AUTO, 100, 1))
        assertEquals(HdrPlanner.MAX_FRAMES, HdrPlanner.frames(HdrMode.ON, 3200, 2))
        assertTrue(HdrPlanner.localTone(HdrMode.ON, 2) > HdrPlanner.localTone(HdrMode.AUTO, 1))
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

class HdrRecipeAndSelectionTest {
    @Test fun toneStrengthsFollowRecipeShadowIntent() {
        val neutral = HdrPlanner.toneStrengths(HdrMode.ON, 2, 0.0, 0.0)
        val dark = HdrPlanner.toneStrengths(HdrMode.ON, 2, -2.0, 2.0)
        val open = HdrPlanner.toneStrengths(HdrMode.ON, 2, 2.0, 0.0)
        assertEquals(neutral.hold, dark.hold, 0.0) // highlights are always held
        assertTrue(neutral.lift < neutral.hold)     // HDR mainly protects highlights
        assertTrue(dark.lift < neutral.lift)
        assertTrue(open.lift > neutral.lift)
        assertEquals(0.0, HdrPlanner.toneStrengths(HdrMode.ON, 2, -2.0, 4.0).lift, 0.0)
        assertEquals(0.0, HdrPlanner.toneStrengths(HdrMode.OFF, 0, 0.0, 0.0).hold, 0.0)
    }

    @Test fun gridLiftAndHoldAreIndependent() {
        val cells = floatArrayOf(-6f, -6f, -1f, -1f) // two dark, two bright cells
        val noLift = LocalTone.grid(cells, 2, 2, lift = 0.0, hold = 0.4)
        val g = noLift.gainEv
        assertTrue(g.filterIndexed { i, _ -> cells[i] < -3 }.all { it == 0f })   // shadows untouched
        assertTrue(g.filterIndexed { i, _ -> cells[i] > -3 }.all { it <= 0f })   // highlights held (or neutral at the key)
    }

    private fun frame(w: Int, h: Int, blur: Int): ByteArray {
        val sharp = DoubleArray(w * h) { i -> com.filmcraft.engine.hdr.SyntheticTexture.at((i % w).toDouble() * 3, (i / w).toDouble() * 3) }
        return ByteArray(w * h) { i ->
            val x = i % w; val y = i / w
            var s = 0.0; var n = 0
            for (d in -blur..blur) { val xx = (x + d).coerceIn(0, w - 1); s += sharp[y * w + xx]; n++ } // horizontal motion blur
            ((s / n) * 255).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    @Test fun sharpestRecentFrameBecomesReferenceAndBlurredFramesAreDropped() {
        val w = 200; val h = 150
        // Newest first: slightly blurred, sharp, blurred, very blurred.
        val s = listOf(frame(w, h, 1), frame(w, h, 0), frame(w, h, 2), frame(w, h, 6)).map { FrameSelector.sharpness(it, w, h) }
        assertTrue(s[1] > s[0] && s[0] > s[2] && s[2] > s[3])
        val order = FrameSelector.order(s)
        assertEquals(1, order.first())
        assertTrue("very blurred frame should be dropped: $s", 3 !in order)
        // A sharper frame outside the recent window cannot become the reference (moment of the press).
        assertEquals(0, FrameSelector.order(listOf(5.0, 4.0, 3.0, 100.0)).first())
        assertEquals(listOf(0, 1), FrameSelector.order(listOf(10.0, 1.0)))
    }
}
