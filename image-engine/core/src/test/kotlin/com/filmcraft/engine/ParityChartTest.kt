package com.filmcraft.engine

import com.filmcraft.engine.film.FilmProfiles
import com.filmcraft.engine.lut.HalfFloat
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.ColorParams
import com.filmcraft.engine.validation.ParityChart
import com.filmcraft.engine.validation.ParityStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

class ParityChartTest {
    private val chart = ParityChart.build()

    @Test fun chartIsChromaAlignedAndDecodesConsistently() {
        assertEquals(0, chart.width % 2); assertEquals(0, chart.height % 2)
        assertTrue(chart.patches.size > 200)
        for (p in chart.patches) {
            val y = chart.y[(p.y0 + 5) * chart.width + p.x0 + 5].toInt() and 0xFF
            val u = chart.u[((p.y0 + 5) / 2) * (chart.width / 2) + (p.x0 + 5) / 2].toInt() and 0xFF
            val v = chart.v[((p.y0 + 5) / 2) * (chart.width / 2) + (p.x0 + 5) / 2].toInt() and 0xFF
            val rgb = ParityChart.yuv8ToRgb(y, u, v)
            for (c in 0..2) assertEquals(p.decoded[c], rgb[c], 1e-12)
        }
    }

    @Test fun yuvRoundTripIsWithinQuantisation() {
        for (p in chart.patches.take(24)) {
            val back = ParityChart.yuv8ToRgb(
                ParityChart.rgbToYuv8(p.decoded[0], p.decoded[1], p.decoded[2]).first,
                ParityChart.rgbToYuv8(p.decoded[0], p.decoded[1], p.decoded[2]).second,
                ParityChart.rgbToYuv8(p.decoded[0], p.decoded[1], p.decoded[2]).third,
            )
            for (c in 0..2) assertEquals(p.decoded[c], back[c], 2.5 / 255)
        }
    }

    /**
     * Models what an ideal GPU does (half-float intermediate and LUT, tetrahedral lookup, dither,
     * 8-bit rounding) and checks that it passes the device limits for every profile. A device
     * failure therefore means a GPU-specific deviation, not an expected precision loss.
     */
    @Test fun idealGpuModelPassesDeviceLimits() {
        val rnd = Random(7)
        for (profile in FilmProfiles.ALL) {
            val params = ColorParams(profile = profile)
            val lut = LutBaker.bake(params, Lut3D.DEFAULT_SIZE, threads = 4)
            val halfLut = Lut3D(lut.size, FloatArray(lut.data.size) { HalfFloat.toFloat(HalfFloat.fromFloat(lut.data[it])).toFloat() })
            val expected = chart.reference(params)
            val out = DoubleArray(3)
            val byPatch = chart.patches.map { p ->
                val c = DoubleArray(3) { HalfFloat.toFloat(HalfFloat.fromFloat(p.decoded[it].toFloat())).toDouble() }
                halfLut.sampleTetrahedral(c[0], c[1], c[2], out)
                out.copyOf()
            }
            val stats = ParityStats.compare(chart, expected) { x, y, px ->
                val i = chart.patches.indexOfFirst { x >= it.x0 && x < it.x0 + ParityChart.PATCH && y >= it.y0 && y < it.y0 + ParityChart.PATCH }
                val d = rnd.nextDouble() - 0.5
                for (ch in 0..2) px[ch] = ((byPatch[i][ch] + d / 255.0).coerceIn(0.0, 1.0) * 255.0).roundToInt()
            }
            println("parity ${profile.id}: $stats")
            assertTrue("${profile.id}: $stats", stats.passed)
        }
    }

    @Test fun expectedSourcePixelRotatesClockwise() {
        val w = 4; val h = 2
        // 90 CW: output is 2 wide, 4 tall; output top-left shows sensor bottom-left.
        assertEquals(0 to 1, ParityChart.expectedSourcePixel(0, 0, w, h, 90, false))
        assertEquals(0 to 0, ParityChart.expectedSourcePixel(1, 0, w, h, 90, false))
        assertEquals(3 to 1, ParityChart.expectedSourcePixel(0, 3, w, h, 90, false))
        assertEquals(3 to 1, ParityChart.expectedSourcePixel(0, 0, w, h, 180, false))
        assertEquals(3 to 0, ParityChart.expectedSourcePixel(0, 0, w, h, 270, false))
        assertEquals(3 to 1, ParityChart.expectedSourcePixel(1, 0, w, h, 270, false))
        assertEquals(3 to 0, ParityChart.expectedSourcePixel(0, 0, w, h, 0, true))
        assertEquals(0 to 0, ParityChart.expectedSourcePixel(0, 0, w, h, 90, true))
    }
}
