package com.filmcraft.storage.dng

import com.filmcraft.engine.validation.CheckResult
import com.filmcraft.engine.validation.CheckStatus
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads a DNG back and checks that it is a usable raw file, independently of the code that wrote
 * it. Pure Kotlin (a minimal TIFF reader), so it is unit-tested on the host and run on the phone
 * against files the app actually saved. Nothing here "trusts" DngCreator.
 */
object DngInspector {
    // TIFF / DNG tag numbers.
    const val NEW_SUBFILE_TYPE = 254
    const val IMAGE_WIDTH = 256
    const val IMAGE_LENGTH = 257
    const val BITS_PER_SAMPLE = 258
    const val COMPRESSION = 259
    const val PHOTOMETRIC = 262
    const val MAKE = 271
    const val MODEL = 272
    const val STRIP_OFFSETS = 273
    const val ORIENTATION = 274
    const val SAMPLES_PER_PIXEL = 277
    const val ROWS_PER_STRIP = 278
    const val STRIP_BYTE_COUNTS = 279
    const val TILE_OFFSETS = 324
    const val TILE_BYTE_COUNTS = 325
    const val SUB_IFDS = 330
    const val CFA_REPEAT_PATTERN_DIM = 33421
    const val CFA_PATTERN = 33422
    const val DNG_VERSION = 50706
    const val UNIQUE_CAMERA_MODEL = 50708
    const val BLACK_LEVEL = 50714
    const val WHITE_LEVEL = 50717
    const val COLOR_MATRIX_1 = 50721
    const val COLOR_MATRIX_2 = 50722
    const val AS_SHOT_NEUTRAL = 50728
    const val CALIBRATION_ILLUMINANT_1 = 50778

    const val PHOTOMETRIC_CFA = 32803

    class Ifd(val offset: Int, val entries: Map<Int, DoubleArray>, val strings: Map<Int, String>) {
        fun int(tag: Int): Int? = entries[tag]?.firstOrNull()?.toInt()
        fun ints(tag: Int): IntArray? = entries[tag]?.map { it.toInt() }?.toIntArray()
        fun doubles(tag: Int): DoubleArray? = entries[tag]
    }

    class Parsed(val littleEndian: Boolean, val ifds: List<Ifd>) {
        val main get() = ifds.first()
        /** The IFD holding the full-resolution CFA image. */
        val raw: Ifd? get() = ifds.firstOrNull { it.int(PHOTOMETRIC) == PHOTOMETRIC_CFA && (it.int(NEW_SUBFILE_TYPE) ?: 0) == 0 }
            ?: ifds.firstOrNull { it.int(PHOTOMETRIC) == PHOTOMETRIC_CFA }
        fun find(tag: Int): Ifd? = ifds.firstOrNull { tag in it.entries || tag in it.strings }
    }

    fun parse(bytes: ByteArray): Parsed {
        require(bytes.size >= 8) { "File too small (${bytes.size} bytes)" }
        val order = when {
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> error("Not a TIFF file (bad byte-order mark)")
        }
        val b = ByteBuffer.wrap(bytes).order(order)
        require(b.getShort(2).toInt() == 42) { "Not a TIFF file (magic != 42)" }
        val ifds = ArrayList<Ifd>()
        val visited = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        queue += b.getInt(4)
        while (queue.isNotEmpty() && ifds.size < 32) {
            val off = queue.removeFirst()
            if (off <= 0 || off + 2 > bytes.size || !visited.add(off)) continue
            val ifd = readIfd(b, off)
            ifds += ifd
            ifd.ints(SUB_IFDS)?.forEach { queue += it }
            val countPos = off + 2 + 12 * (b.getShort(off).toInt() and 0xFFFF)
            if (countPos + 4 <= bytes.size) b.getInt(countPos).takeIf { it != 0 }?.let { queue += it }
        }
        return Parsed(order == ByteOrder.LITTLE_ENDIAN, ifds)
    }

    private fun typeSize(type: Int) = when (type) {
        1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9, 11 -> 4; 5, 10, 12 -> 8; else -> 0
    }

    private fun readIfd(b: ByteBuffer, off: Int): Ifd {
        val n = b.getShort(off).toInt() and 0xFFFF
        val entries = HashMap<Int, DoubleArray>()
        val strings = HashMap<Int, String>()
        for (i in 0 until n) {
            val e = off + 2 + 12 * i
            if (e + 12 > b.limit()) break
            val tag = b.getShort(e).toInt() and 0xFFFF
            val type = b.getShort(e + 2).toInt() and 0xFFFF
            val count = b.getInt(e + 4)
            val size = typeSize(type)
            if (size == 0 || count < 0 || count > 10_000_000) continue
            val total = size.toLong() * count
            val dataPos = if (total <= 4) e + 8 else b.getInt(e + 8)
            if (dataPos < 0 || dataPos + total > b.limit()) continue
            if (type == 2) {
                val raw = ByteArray(count) { b.get(dataPos + it) }
                strings[tag] = String(raw, Charsets.ISO_8859_1).trimEnd('\u0000')
                continue
            }
            // Large arrays (strip/tile offsets) are fine; skip only implausibly huge byte blobs.
            if ((type == 1 || type == 7) && count > 4096) continue
            entries[tag] = DoubleArray(count) { k ->
                val p = dataPos + k * size
                when (type) {
                    1, 7 -> (b.get(p).toInt() and 0xFF).toDouble()
                    6 -> b.get(p).toDouble()
                    3 -> (b.getShort(p).toInt() and 0xFFFF).toDouble()
                    8 -> b.getShort(p).toDouble()
                    4 -> (b.getInt(p).toLong() and 0xFFFFFFFFL).toDouble()
                    9 -> b.getInt(p).toDouble()
                    5 -> { val d = (b.getInt(p + 4).toLong() and 0xFFFFFFFFL); if (d == 0L) Double.NaN else (b.getInt(p).toLong() and 0xFFFFFFFFL).toDouble() / d }
                    10 -> { val d = b.getInt(p + 4); if (d == 0) Double.NaN else b.getInt(p).toDouble() / d }
                    11 -> b.getFloat(p).toDouble()
                    12 -> b.getDouble(p)
                    else -> Double.NaN
                }
            }
        }
        return Ifd(off, entries, strings)
    }

    /**
     * Full inspection. [expectedWidth]/[expectedHeight]: the RAW stream size that was configured
     * (null to skip that check).
     */
    fun inspect(bytes: ByteArray, expectedWidth: Int? = null, expectedHeight: Int? = null): List<CheckResult> {
        val out = ArrayList<CheckResult>()
        fun add(id: String, title: String, s: CheckStatus, d: String, m: Map<String, Double> = emptyMap()) {
            out += CheckResult("dng.$id", title, s, d, m)
        }
        val p = try { parse(bytes) } catch (t: Throwable) {
            add("parse", "DNG structure", CheckStatus.FAIL, t.message ?: "unreadable"); return out
        }
        add("parse", "DNG structure", CheckStatus.PASS, "${if (p.littleEndian) "little" else "big"}-endian TIFF, ${p.ifds.size} IFDs, ${bytes.size} bytes")

        val version = p.find(DNG_VERSION)?.ints(DNG_VERSION)
        add("version", "DNGVersion tag", if (version != null && version.size == 4 && version[0] == 1) CheckStatus.PASS else CheckStatus.FAIL,
            version?.joinToString(".") ?: "missing")

        val model = p.find(UNIQUE_CAMERA_MODEL)?.strings?.get(UNIQUE_CAMERA_MODEL)
        add("model", "UniqueCameraModel", if (!model.isNullOrBlank()) CheckStatus.PASS else CheckStatus.FAIL, model ?: "missing")

        val raw = p.raw
        if (raw == null) {
            add("cfa", "CFA raw image", CheckStatus.FAIL, "no IFD with PhotometricInterpretation = CFA"); return out
        }
        val w = raw.int(IMAGE_WIDTH) ?: 0
        val h = raw.int(IMAGE_LENGTH) ?: 0
        val bps = raw.int(BITS_PER_SAMPLE) ?: 0
        val spp = raw.int(SAMPLES_PER_PIXEL) ?: 1
        val compression = raw.int(COMPRESSION) ?: 1
        val sizeOk = w > 0 && h > 0 && (expectedWidth == null || (w == expectedWidth && h == expectedHeight))
        add("size", "Raw image size", if (sizeOk) CheckStatus.PASS else CheckStatus.FAIL,
            "${w}x$h" + (expectedWidth?.let { " (stream ${it}x$expectedHeight)" } ?: ""), mapOf("width" to w.toDouble(), "height" to h.toDouble()))
        add("format", "Sample format", if (spp == 1 && bps in 8..16) CheckStatus.PASS else CheckStatus.FAIL,
            "$bps bits, $spp sample(s)/pixel, compression $compression")

        val dim = raw.ints(CFA_REPEAT_PATTERN_DIM) ?: p.find(CFA_REPEAT_PATTERN_DIM)?.ints(CFA_REPEAT_PATTERN_DIM)
        val pattern = raw.ints(CFA_PATTERN) ?: p.find(CFA_PATTERN)?.ints(CFA_PATTERN)
        val cfaOk = dim != null && dim.size == 2 && pattern != null && pattern.size == dim[0] * dim[1] &&
            pattern.all { it in 0..2 } && (0..2).all { c -> c in pattern }
        add("cfa", "CFA pattern", if (cfaOk) CheckStatus.PASS else CheckStatus.FAIL,
            if (pattern != null) "${dim?.joinToString("x")} ${pattern.joinToString("") { "RGB"[it.coerceIn(0, 2)].toString() }}" else "missing")

        val orientation = p.main.int(ORIENTATION) ?: raw.int(ORIENTATION)
        add("orientation", "Orientation tag", if (orientation in 1..8) CheckStatus.PASS else CheckStatus.WARN, orientation?.toString() ?: "missing")

        val black = (raw.doubles(BLACK_LEVEL) ?: p.find(BLACK_LEVEL)?.doubles(BLACK_LEVEL))
        val white = (raw.doubles(WHITE_LEVEL) ?: p.find(WHITE_LEVEL)?.doubles(WHITE_LEVEL))?.firstOrNull()
        val blackMax = black?.maxOrNull()
        val maxCode = if (bps in 1..16) (1 shl bps) - 1 else 65535
        val levelsOk = blackMax != null && white != null && blackMax >= 0 && white > blackMax && white <= maxCode
        add("levels", "Black / white level", if (levelsOk) CheckStatus.PASS else CheckStatus.FAIL,
            "black ${black?.joinToString("/") { "%.0f".format(it) } ?: "missing"}, white ${white?.let { "%.0f".format(it) } ?: "missing"}")

        val cm1 = p.find(COLOR_MATRIX_1)?.doubles(COLOR_MATRIX_1)
        val cmOk = cm1 != null && cm1.size == 9 && cm1.all { it.isFinite() } && kotlin.math.abs(det3(cm1)) > 1e-6
        add("matrix", "ColorMatrix1", if (cmOk) CheckStatus.PASS else CheckStatus.FAIL,
            cm1?.joinToString(" ") { "%.4f".format(it) } ?: "missing")
        val illum = p.find(CALIBRATION_ILLUMINANT_1)?.int(CALIBRATION_ILLUMINANT_1)
        add("illuminant", "CalibrationIlluminant1", if (illum != null) CheckStatus.PASS else CheckStatus.WARN, illum?.toString() ?: "missing")

        val neutral = p.find(AS_SHOT_NEUTRAL)?.doubles(AS_SHOT_NEUTRAL)
        val neutralOk = neutral != null && neutral.size == 3 && neutral.all { it > 0 && it <= 1.0001 }
        add("neutral", "AsShotNeutral", if (neutralOk) CheckStatus.PASS else CheckStatus.FAIL,
            neutral?.joinToString(" ") { "%.4f".format(it) } ?: "missing")

        // Pixel data: location and, for uncompressed 16-bit data, statistics.
        val offsets = raw.ints(STRIP_OFFSETS) ?: raw.ints(TILE_OFFSETS)
        val counts = raw.ints(STRIP_BYTE_COUNTS) ?: raw.ints(TILE_BYTE_COUNTS)
        if (offsets == null || counts == null || offsets.size != counts.size) {
            add("data", "Pixel data", CheckStatus.FAIL, "missing strip/tile offsets"); return out
        }
        val inBounds = offsets.indices.all { offsets[it] >= 0 && offsets[it].toLong() + counts[it] <= bytes.size }
        val totalBytes = counts.sumOf { it.toLong() }
        val needed = w.toLong() * h * ((bps + 7) / 8)
        val dataOk = inBounds && (compression != 1 || totalBytes >= needed)
        add("data", "Pixel data", if (dataOk) CheckStatus.PASS else CheckStatus.FAIL,
            "${offsets.size} ${if (raw.ints(STRIP_OFFSETS) != null) "strips" else "tiles"}, $totalBytes bytes" +
                if (compression == 1) " (need $needed)" else "")
        if (dataOk && compression == 1 && bps == 16 && raw.ints(STRIP_OFFSETS) != null && levelsOk) {
            out += pixelStats(bytes, p.littleEndian, offsets, counts, w, h, blackMax!!, white!!)
        }
        return out
    }

    private fun pixelStats(
        bytes: ByteArray, little: Boolean, offsets: IntArray, counts: IntArray, w: Int, h: Int, black: Double, white: Double,
    ): CheckResult {
        val b = ByteBuffer.wrap(bytes).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        var n = 0L; var sum = 0.0; var clipped = 0L; var belowBlack = 0L
        val step = maxOf(1, ((w.toLong() * h) / 2_000_000L).toInt()) // sample ≤ ~2M pixels
        var idx = 0L
        for (s in offsets.indices) {
            var p = offsets[s]
            val end = offsets[s] + counts[s]
            while (p + 1 < end && idx < w.toLong() * h) {
                if (idx % step == 0L) {
                    val v = (b.getShort(p).toInt() and 0xFFFF).toDouble()
                    sum += v; n++
                    if (v >= white) clipped++
                    if (v < black - 1) belowBlack++
                }
                p += 2; idx++
            }
        }
        val mean = if (n > 0) sum / n else 0.0
        val norm = (mean - black) / (white - black)
        val clipPct = 100.0 * clipped / maxOf(1, n)
        val status = when {
            n == 0L -> CheckStatus.FAIL
            norm <= 0.0005 -> CheckStatus.WARN // all black: lens cap, or broken data
            else -> CheckStatus.INFO
        }
        return CheckResult(
            "dng.pixels", "Raw pixel statistics", status,
            "mean %.1f (%.3f of range), %.2f%% clipped, %.2f%% below black".format(mean, norm, clipPct, 100.0 * belowBlack / maxOf(1, n)),
            mapOf("mean" to mean, "meanNormalized" to norm, "clippedPercent" to clipPct),
        )
    }

    private fun det3(m: DoubleArray) =
        m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
}
