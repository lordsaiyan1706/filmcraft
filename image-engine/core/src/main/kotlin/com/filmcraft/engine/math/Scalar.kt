package com.filmcraft.engine.math

import kotlin.math.max
import kotlin.math.min

fun clamp(x: Double, lo: Double, hi: Double): Double = max(lo, min(hi, x))
fun saturate(x: Double): Double = clamp(x, 0.0, 1.0)
fun mix(a: Double, b: Double, t: Double): Double = a + (b - a) * t

fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
    val t = saturate((x - edge0) / (edge1 - edge0))
    return t * t * (3.0 - 2.0 * t)
}

/** Smallest signed difference between two angles in degrees, in (-180, 180]. */
fun angleDiffDeg(a: Double, b: Double): Double {
    var d = (a - b) % 360.0
    if (d > 180.0) d -= 360.0
    if (d <= -180.0) d += 360.0
    return d
}

fun wrapDeg(a: Double): Double {
    val r = a % 360.0
    return if (r < 0) r + 360.0 else r
}
