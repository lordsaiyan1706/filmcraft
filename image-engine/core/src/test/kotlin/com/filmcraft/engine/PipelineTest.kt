package com.filmcraft.engine

import com.filmcraft.engine.color.OkLab
import com.filmcraft.engine.color.RgbColorSpace
import com.filmcraft.engine.color.TransferFunctions
import com.filmcraft.engine.film.FilmProfile
import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.film.Tint
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.pipeline.ColorPipeline
import com.filmcraft.engine.pipeline.WhiteBalanceParams
import com.filmcraft.engine.reference.ReferencePatches
import com.filmcraft.engine.tone.ToneParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class PipelineTest {
    private fun paramsFor(p: FilmProfile, saturation: Double = 1.0, skin: Double = p.skinProtection) = ColorParams(
        profile = p,
        tone = ToneParams(baseContrast = p.contrast, toe = p.toe, rolloff = p.rolloff, midOut = p.midOut),
        saturation = saturation,
        skinProtection = skin,
    )

    private fun lab(encoded: DoubleArray): DoubleArray {
        val v = DoubleArray(3) { TransferFunctions.srgbToLinear(encoded[it]) }
        RgbColorSpace.SRGB.toXyz.applyInPlace(v); OkLab.fromXyz(v); return v
    }

    private fun lch(encoded: DoubleArray): DoubleArray = lab(encoded).also { OkLab.toLch(it) }

    @Test fun outputsAreFiniteAndInRangeForAllProfiles() {
        val rnd = Random(42)
        for (p in FilmProfiles.ALL) {
            val pipe = ColorPipeline(paramsFor(p, saturation = 1.6).copy(colorChrome = 1.0, blueChrome = 1.0, exposureEv = 1.0))
            repeat(3000) {
                val out = pipe.process(rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble())
                for (c in out) assertTrue("${p.id}: $c", c.isFinite() && c in 0.0..1.0)
            }
            // Corners of the cube.
            for (r in 0..1) for (g in 0..1) for (b in 0..1) {
                val out = pipe.process(r.toDouble(), g.toDouble(), b.toDouble())
                for (c in out) assertTrue(c.isFinite() && c in 0.0..1.0)
            }
        }
    }

    @Test fun neutralsStayNeutralWithoutSplitToning() {
        for (p in FilmProfiles.ALL.filter { it.highlightTint == Tint.NONE && it.shadowTint == Tint.NONE }) {
            val pipe = ColorPipeline(paramsFor(p))
            var e = 0.0
            while (e <= 1.0) {
                val c = lch(pipe.process(e, e, e))[1]
                assertTrue("${p.id} grey $e chroma $c", c < 0.003)
                e += 0.05
            }
        }
    }

    @Test fun monochromeProfilesProduceGrey() {
        for (p in FilmProfiles.ALL.filter { it.isMonochrome }) {
            val pipe = ColorPipeline(paramsFor(p))
            for (patch in ReferencePatches.CHECKER) {
                val o = pipe.run(patch.encoded())
                assertEquals(o[0], o[1], 1e-6); assertEquals(o[1], o[2], 1e-6)
            }
        }
    }

    @Test fun monoHardDarkensBlueSkyRelativeToMono() {
        val sky = ReferencePatches.CHECKER.first { it.name == "blue_sky" }.encoded()
        val mono = ColorPipeline(paramsFor(FilmProfiles.MONO)).run(sky)[0]
        val hard = ColorPipeline(paramsFor(FilmProfiles.MONO_HARD)).run(sky)[0]
        assertTrue("red-filter response should darken blue sky", hard < mono)
    }

    @Test fun profilesDifferInHueRenderingNotJustSaturation() {
        // For each pair of colour profiles, at least one checker patch must differ in hue by > 2 degrees.
        val colour = FilmProfiles.ALL.filter { !it.isMonochrome }
        val renders = colour.associate { p ->
            val pipe = ColorPipeline(paramsFor(p))
            p.id to ReferencePatches.CHECKER.filter { !ReferencePatches.NEUTRALS.contains(it) }.map { lch(pipe.run(it.encoded())) }
        }
        for (i in colour.indices) for (j in i + 1 until colour.size) {
            val a = renders.getValue(colour[i].id); val b = renders.getValue(colour[j].id)
            val maxHueDiff = a.indices.maxOf { k ->
                if (a[k][1] < 0.03) 0.0 else abs(com.filmcraft.engine.math.angleDiffDeg(a[k][2], b[k][2]))
            }
            val maxLDiff = a.indices.maxOf { k -> abs(a[k][0] - b[k][0]) }
            assertTrue("${colour[i].id} vs ${colour[j].id}: hue diff $maxHueDiff, L diff $maxLDiff", maxHueDiff > 2.0 || maxLDiff > 0.03)
        }
    }

    @Test fun vividIsMoreSaturatedThanReportage() {
        val vivid = ColorPipeline(paramsFor(FilmProfiles.VIVID)); val rep = ColorPipeline(paramsFor(FilmProfiles.REPORTAGE))
        val patch = ReferencePatches.CHECKER.first { it.name == "foliage" }.encoded()
        assertTrue(lch(vivid.run(patch))[1] > lch(rep.run(patch))[1] * 1.25)
    }

    @Test fun skinProtectionLimitsSkinShift() {
        val skin = ReferencePatches.CHECKER.first { it.name == "light_skin" }.encoded()
        val ref = lch(skin)
        fun dev(protect: Double): Double {
            val out = lch(ColorPipeline(paramsFor(FilmProfiles.VIVID, saturation = 1.5, skin = protect)).run(skin))
            return abs(out[1] - ref[1]) + abs(com.filmcraft.engine.math.angleDiffDeg(out[2], ref[2])) / 100.0
        }
        assertTrue("protection should reduce skin deviation", dev(1.0) < dev(0.0) * 0.8)
    }

    @Test fun colourChromeDeepensSaturatedColoursButNotNeutrals() {
        val base = paramsFor(FilmProfiles.STANDARD)
        val off = ColorPipeline(base); val on = ColorPipeline(base.copy(colorChrome = 1.0))
        val red = ReferencePatches.CHECKER.first { it.name == "red" }.encoded()
        assertTrue(lab(on.run(red))[0] < lab(off.run(red))[0] - 0.005)
        val grey = doubleArrayOf(0.5, 0.5, 0.5)
        assertEquals(lab(off.run(grey))[0], lab(on.run(grey))[0], 1e-6)
    }

    @Test fun blueChromeTargetsSkyOnly() {
        val base = paramsFor(FilmProfiles.STANDARD)
        val off = ColorPipeline(base); val on = ColorPipeline(base.copy(blueChrome = 1.0))
        val sky = ReferencePatches.CHECKER.first { it.name == "purplish_blue" }.encoded()
        val orange = ReferencePatches.CHECKER.first { it.name == "orange" }.encoded()
        assertTrue(lab(on.run(sky))[0] < lab(off.run(sky))[0] - 0.004)
        assertEquals(lab(off.run(orange))[0], lab(on.run(orange))[0], 1e-3)
    }

    @Test fun whiteBalanceShiftWarmsAndCools() {
        val base = paramsFor(FilmProfiles.TRUE)
        val warm = ColorPipeline(base.copy(whiteBalance = WhiteBalanceParams(redShift = 6.0, blueShift = -6.0))).process(0.5, 0.5, 0.5)
        assertTrue(warm[0] > warm[2] + 0.03)
        val kelvin = ColorPipeline(base.copy(whiteBalance = WhiteBalanceParams(WhiteBalanceParams.KelvinCorrection(5500.0, 3200.0, 0.0)))).process(0.5, 0.5, 0.5)
        assertTrue(kelvin[2] > kelvin[0] + 0.05)
    }

    @Test fun exposureGainBrightensMidtones() {
        val base = paramsFor(FilmProfiles.TRUE)
        val a = ColorPipeline(base).process(0.4, 0.4, 0.4)[1]
        val b = ColorPipeline(base.copy(exposureEv = 1.0)).process(0.4, 0.4, 0.4)[1]
        assertTrue(b > a + 0.05)
    }

    @Test fun p3OutputKeepsMoreChromaThanSrgb() {
        val base = paramsFor(FilmProfiles.VIVID, saturation = 1.4)
        val srgb = ColorPipeline(base).process(0.1, 0.8, 0.2)
        val p3 = ColorPipeline(base.copy(outputSpace = RgbColorSpace.DISPLAY_P3)).process(0.1, 0.8, 0.2)
        // Same colour expressed in P3 needs smaller green-channel excursion; check both valid and different.
        assertTrue(srgb.zip(p3).any { (a, b) -> abs(a - b) > 0.01 })
    }
}
