package com.filmcraft.engine.math

/**
 * Immutable row-major 3x3 matrix in double precision.
 * Used for colour-space conversions, chromatic adaptation and film crosstalk matrices.
 */
class Mat3(private val m: DoubleArray) {
    init {
        require(m.size == 9) { "Mat3 needs 9 elements" }
    }

    operator fun get(row: Int, col: Int): Double = m[row * 3 + col]

    operator fun times(o: Mat3): Mat3 {
        val r = DoubleArray(9)
        for (i in 0..2) for (j in 0..2) {
            r[i * 3 + j] = m[i * 3] * o.m[j] + m[i * 3 + 1] * o.m[3 + j] + m[i * 3 + 2] * o.m[6 + j]
        }
        return Mat3(r)
    }

    /** Applies the matrix to [v] (length >= 3) in place. */
    fun applyInPlace(v: DoubleArray) {
        val x = v[0]; val y = v[1]; val z = v[2]
        v[0] = m[0] * x + m[1] * y + m[2] * z
        v[1] = m[3] * x + m[4] * y + m[5] * z
        v[2] = m[6] * x + m[7] * y + m[8] * z
    }

    fun apply(x: Double, y: Double, z: Double): DoubleArray =
        doubleArrayOf(x, y, z).also { applyInPlace(it) }

    fun determinant(): Double =
        m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])

    fun inverse(): Mat3 {
        val d = determinant()
        require(kotlin.math.abs(d) > 1e-12) { "Matrix is singular" }
        val inv = DoubleArray(9)
        inv[0] = (m[4] * m[8] - m[5] * m[7]) / d
        inv[1] = (m[2] * m[7] - m[1] * m[8]) / d
        inv[2] = (m[1] * m[5] - m[2] * m[4]) / d
        inv[3] = (m[5] * m[6] - m[3] * m[8]) / d
        inv[4] = (m[0] * m[8] - m[2] * m[6]) / d
        inv[5] = (m[2] * m[3] - m[0] * m[5]) / d
        inv[6] = (m[3] * m[7] - m[4] * m[6]) / d
        inv[7] = (m[1] * m[6] - m[0] * m[7]) / d
        inv[8] = (m[0] * m[4] - m[1] * m[3]) / d
        return Mat3(inv)
    }

    /** Row sums; a white-preserving matrix has all row sums equal to 1. */
    fun rowSums(): DoubleArray = DoubleArray(3) { i -> m[i * 3] + m[i * 3 + 1] + m[i * 3 + 2] }

    /** Returns a copy whose rows are scaled to sum to 1 (keeps neutral axis neutral). */
    fun normalizedRows(): Mat3 {
        val r = m.copyOf()
        for (i in 0..2) {
            val s = r[i * 3] + r[i * 3 + 1] + r[i * 3 + 2]
            for (j in 0..2) r[i * 3 + j] /= s
        }
        return Mat3(r)
    }

    fun toFloatArray(): FloatArray = FloatArray(9) { m[it].toFloat() }
    fun toDoubleArray(): DoubleArray = m.copyOf()

    override fun toString(): String = m.joinToString(prefix = "Mat3[", postfix = "]") { "%.6f".format(it) }

    companion object {
        val IDENTITY = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))
        fun diagonal(a: Double, b: Double, c: Double) = Mat3(doubleArrayOf(a, 0.0, 0.0, 0.0, b, 0.0, 0.0, 0.0, c))
        fun of(vararg v: Double) = Mat3(v.copyOf())
    }
}
