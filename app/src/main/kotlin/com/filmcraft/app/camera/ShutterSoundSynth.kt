package com.filmcraft.app.camera

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * FilmCraft's own shutter sound, synthesised (no recorded or third-party audio): the quiet,
 * dry character of a leaf shutter in a fixed-lens rangefinder.
 *
 *  - a soft low "thud" of the mechanism (~170 Hz, short decay),
 *  - an opening click: a 3 ms band-limited noise transient with a faint metallic ring (2.9 kHz),
 *  - a closing click ~26 ms later, a little softer and lower (2.4 kHz ring).
 *
 * Deterministic (fixed noise seed), mono 16-bit PCM, peak at -3 dBFS.
 */
object ShutterSoundSynth {
    const val SAMPLE_RATE = 48_000
    const val DURATION_MS = 110
    const val SECOND_CLICK_MS = 26.0

    fun pcm(): ShortArray {
        val n = SAMPLE_RATE * DURATION_MS / 1000
        val out = DoubleArray(n)
        val rnd = java.util.Random(0x5EED)
        fun t(i: Int) = i.toDouble() / SAMPLE_RATE
        // Low mechanical thud.
        for (i in 0 until n) out[i] += 0.35 * sin(2 * PI * 170 * t(i)) * exp(-t(i) / 0.012) * (1 - exp(-t(i) / 0.0008))
        fun click(startMs: Double, gain: Double, ringHz: Double) {
            val s = (startMs / 1000 * SAMPLE_RATE).roundToInt()
            var lp = 0.0; var prev = 0.0
            for (i in s until n) {
                val dt = t(i - s)
                // Noise transient, high-passed (difference) then lightly low-passed: crisp, not harsh.
                val white = rnd.nextGaussian()
                val hp = white - prev; prev = white
                lp += 0.45 * (hp - lp)
                val transient = lp * exp(-dt / 0.0016)
                val ring = 0.25 * sin(2 * PI * ringHz * dt) * exp(-dt / 0.006)
                out[i] += gain * (transient + ring)
            }
        }
        click(1.5, 1.0, 2900.0)
        click(1.5 + SECOND_CLICK_MS, 0.75, 2400.0)
        // Short fade-out to avoid a click at the end of the buffer.
        val fade = SAMPLE_RATE / 200
        for (i in 0 until fade) out[n - 1 - i] *= i.toDouble() / fade
        val peak = out.maxOf { abs(it) }.coerceAtLeast(1e-9)
        val scale = 0.708 * Short.MAX_VALUE / peak // -3 dBFS
        return ShortArray(n) { (out[it] * scale).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort() }
    }
}
