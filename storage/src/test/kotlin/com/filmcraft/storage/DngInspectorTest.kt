package com.filmcraft.storage

import com.filmcraft.engine.validation.CheckStatus
import com.filmcraft.storage.dng.DngInspector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DngInspectorTest {
    /** Minimal single-IFD DNG writer for tests. Entries: tag -> (type, values). */
    private class Writer(private val order: ByteOrder) {
        val entries = sortedMapOf<Int, Pair<Int, List<Number>>>()
        val strings = sortedMapOf<Int, String>()

        fun build(pixels: ShortArray): ByteArray {
            val all = (entries.keys + strings.keys).sorted()
            val n = all.size
            val ifdOff = 8
            val ifdSize = 2 + 12 * n + 4
            val extra = ByteArrayOutputStream()
            val extraBase = ifdOff + ifdSize
            // Pixel data goes after the extra area; compute extra first.
            val entryBytes = ByteBuffer.allocate(12 * n).order(order)
            val placeholders = HashMap<Int, Int>() // entry index -> extra offset of strip offsets
            all.forEachIndexed { i, tag ->
                val (type, vals) = if (tag in strings) 2 to strings[tag]!!.toByteArray().toList().plus(0).map { it } else entries[tag]!!
                val size = when (type) { 1, 2, 7 -> 1; 3 -> 2; 4 -> 4; 5, 10 -> 8; else -> 4 }
                val data = ByteBuffer.allocate(size * vals.size).order(order)
                vals.forEach { v ->
                    when (type) {
                        1, 2, 7 -> data.put(v.toByte())
                        3 -> data.putShort(v.toShort())
                        4 -> data.putInt(v.toInt())
                        5, 10 -> { val d = v.toDouble(); data.putInt((d * 10000).toInt()); data.putInt(10000) }
                    }
                }
                entryBytes.putShort(tag.toShort()); entryBytes.putShort(type.toShort()); entryBytes.putInt(vals.size)
                if (data.capacity() <= 4) {
                    val four = ByteArray(4); data.array().copyInto(four); entryBytes.put(four)
                } else {
                    entryBytes.putInt(extraBase + extra.size()); extra.write(data.array())
                    if (extra.size() % 2 == 1) extra.write(0)
                }
                if (tag == DngInspector.STRIP_OFFSETS) placeholders[i] = 0
            }
            val pixelOff = extraBase + extra.size()
            // Patch strip offset (single strip, LONG, inline).
            placeholders.keys.forEach { i -> entryBytes.putInt(12 * i + 8, pixelOff) }
            val out = ByteBuffer.allocate(pixelOff + pixels.size * 2).order(order)
            if (order == ByteOrder.LITTLE_ENDIAN) { out.put('I'.code.toByte()); out.put('I'.code.toByte()) } else { out.put('M'.code.toByte()); out.put('M'.code.toByte()) }
            out.putShort(42); out.putInt(ifdOff)
            out.putShort(n.toShort()); out.put(entryBytes.array()); out.putInt(0)
            out.put(extra.toByteArray())
            pixels.forEach { out.putShort(it) }
            return out.array()
        }
    }

    private val w = 8
    private val h = 6

    private fun validWriter(order: ByteOrder = ByteOrder.LITTLE_ENDIAN) = Writer(order).apply {
        entries[DngInspector.NEW_SUBFILE_TYPE] = 4 to listOf(0)
        entries[DngInspector.IMAGE_WIDTH] = 4 to listOf(w)
        entries[DngInspector.IMAGE_LENGTH] = 4 to listOf(h)
        entries[DngInspector.BITS_PER_SAMPLE] = 3 to listOf(16)
        entries[DngInspector.COMPRESSION] = 3 to listOf(1)
        entries[DngInspector.PHOTOMETRIC] = 3 to listOf(DngInspector.PHOTOMETRIC_CFA)
        entries[DngInspector.STRIP_OFFSETS] = 4 to listOf(0)
        entries[DngInspector.ORIENTATION] = 3 to listOf(6)
        entries[DngInspector.SAMPLES_PER_PIXEL] = 3 to listOf(1)
        entries[DngInspector.ROWS_PER_STRIP] = 4 to listOf(h)
        entries[DngInspector.STRIP_BYTE_COUNTS] = 4 to listOf(w * h * 2)
        entries[DngInspector.CFA_REPEAT_PATTERN_DIM] = 3 to listOf(2, 2)
        entries[DngInspector.CFA_PATTERN] = 1 to listOf(0, 1, 1, 2)
        entries[DngInspector.DNG_VERSION] = 1 to listOf(1, 4, 0, 0)
        strings[DngInspector.UNIQUE_CAMERA_MODEL] = "Test Phone"
        entries[DngInspector.BLACK_LEVEL] = 3 to listOf(64, 64, 64, 64)
        entries[DngInspector.WHITE_LEVEL] = 3 to listOf(1023)
        entries[DngInspector.COLOR_MATRIX_1] = 10 to listOf(0.9, -0.3, -0.1, -0.4, 1.2, 0.2, -0.05, 0.15, 0.6)
        entries[DngInspector.CALIBRATION_ILLUMINANT_1] = 3 to listOf(21)
        entries[DngInspector.AS_SHOT_NEUTRAL] = 5 to listOf(0.5, 1.0, 0.6)
    }

    private val pixels = ShortArray(w * h) { (64 + it * 20).coerceAtMost(1023).toShort() }

    private fun statuses(bytes: ByteArray, ew: Int? = w, eh: Int? = h) =
        DngInspector.inspect(bytes, ew, eh).associate { it.id to it.status }

    @Test fun validFilePassesEveryCheck() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val results = DngInspector.inspect(validWriter(order).build(pixels), w, h)
            val failures = results.filter { it.status == CheckStatus.FAIL || it.status == CheckStatus.WARN }
            assertTrue("$order: $failures", failures.isEmpty())
            val stats = results.first { it.id == "dng.pixels" }
            val expectedMean = pixels.map { it.toDouble() }.average()
            assertEquals(expectedMean, stats.metrics["mean"]!!, 1e-9)
        }
    }

    @Test fun detectsMissingColourMatrixAndNeutral() {
        val wr = validWriter().apply { entries.remove(DngInspector.COLOR_MATRIX_1); entries.remove(DngInspector.AS_SHOT_NEUTRAL) }
        val s = statuses(wr.build(pixels))
        assertEquals(CheckStatus.FAIL, s["dng.matrix"])
        assertEquals(CheckStatus.FAIL, s["dng.neutral"])
    }

    @Test fun detectsSizeMismatchAndTruncation() {
        assertEquals(CheckStatus.FAIL, statuses(validWriter().build(pixels), 4000, 3000)["dng.size"])
        val bytes = validWriter().build(pixels)
        assertEquals(CheckStatus.FAIL, statuses(bytes.copyOf(bytes.size - 10))["dng.data"])
    }

    @Test fun detectsBadLevelsAndCfa() {
        val wr = validWriter().apply {
            entries[DngInspector.WHITE_LEVEL] = 3 to listOf(32)
            entries[DngInspector.CFA_PATTERN] = 1 to listOf(0, 1, 1, 1)
        }
        val s = statuses(wr.build(pixels))
        assertEquals(CheckStatus.FAIL, s["dng.levels"])
        assertEquals(CheckStatus.FAIL, s["dng.cfa"])
    }

    @Test fun rejectsNonTiff() {
        assertEquals(CheckStatus.FAIL, statuses(ByteArray(64) { 1 })["dng.parse"])
    }
}
