package com.filmcraft.engine.tone

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * Steffen (1990) monotone piecewise-cubic interpolation. Guarantees the curve is monotone
 * between data points and never overshoots, which keeps tone curves free of reversals and
 * banding-prone kinks. C1 continuous.
 */
class MonotoneSpline(private val xs: DoubleArray, private val ys: DoubleArray) {
    private val slopes: DoubleArray

    init {
        require(xs.size == ys.size && xs.size >= 2) { "Need >= 2 points" }
        for (i in 1 until xs.size) require(xs[i] > xs[i - 1]) { "x must be strictly increasing" }
        val n = xs.size
        val h = DoubleArray(n - 1) { xs[it + 1] - xs[it] }
        val s = DoubleArray(n - 1) { (ys[it + 1] - ys[it]) / h[it] }
        slopes = DoubleArray(n)
        slopes[0] = s[0]
        slopes[n - 1] = s[n - 2]
        for (i in 1 until n - 1) {
            val p = (s[i - 1] * h[i] + s[i] * h[i - 1]) / (h[i - 1] + h[i])
            slopes[i] = (sign(s[i - 1]) + sign(s[i])) * min(min(abs(s[i - 1]), abs(s[i])), 0.5 * abs(p))
        }
    }

    val minX: Double get() = xs.first()
    val maxX: Double get() = xs.last()

    fun eval(x: Double): Double {
        if (x <= xs[0]) return ys[0] + slopes[0] * (x - xs[0]) * 0.0
        if (x >= xs[xs.size - 1]) return ys[ys.size - 1]
        var lo = 0; var hi = xs.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (xs[mid] <= x) lo = mid else hi = mid
        }
        val h = xs[hi] - xs[lo]
        val t = (x - xs[lo]) / h
        val t2 = t * t; val t3 = t2 * t
        val h00 = 2 * t3 - 3 * t2 + 1
        val h10 = t3 - 2 * t2 + t
        val h01 = -2 * t3 + 3 * t2
        val h11 = t3 - t2
        return h00 * ys[lo] + h10 * h * slopes[lo] + h01 * ys[hi] + h11 * h * slopes[hi]
    }
}
