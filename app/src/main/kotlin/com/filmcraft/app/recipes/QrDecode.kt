package com.filmcraft.app.recipes

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reads a QR code from ARGB pixels (no Android types, so it is unit-tested). zxing's finder can
 * miss a code at one particular scale, so it retries: both binarizers, then smaller copies of the
 * image, then as a clean code filling the picture (a cropped screenshot).
 */
object QrDecode {
    fun read(px: IntArray, w: Int, h: Int): String? {
        val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
        for (scale in listOf(1.0, 0.75, 0.5, 0.6)) {
            val (p, sw, sh) = if (scale == 1.0) Triple(px, w, h) else downscale(px, w, h, scale)
            if (sw < 21 || sh < 21) continue
            val src = RGBLuminanceSource(sw, sh, p)
            for (bin in listOf(HybridBinarizer(src), GlobalHistogramBinarizer(src))) {
                runCatching { return QRCodeReader().decode(BinaryBitmap(bin), hints).text }
            }
        }
        val src = RGBLuminanceSource(w, h, px)
        return runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src)), hints + (DecodeHintType.PURE_BARCODE to true)).text }.getOrNull()
    }

    /** Box-filtered downscale (keeps module edges clean). */
    private fun downscale(px: IntArray, w: Int, h: Int, scale: Double): Triple<IntArray, Int, Int> {
        val sw = (w * scale).toInt(); val sh = (h * scale).toInt()
        val out = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            val x0 = (x / scale).toInt(); val x1 = (((x + 1) / scale).toInt()).coerceAtMost(w).coerceAtLeast(x0 + 1)
            val y0 = (y / scale).toInt(); val y1 = (((y + 1) / scale).toInt()).coerceAtMost(h).coerceAtLeast(y0 + 1)
            var sum = 0L; var n = 0
            for (yy in y0 until y1) for (xx in x0 until x1) { val c = px[yy * w + xx]; sum += ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3; n++ }
            val v = (sum / n).toInt()
            out[y * sw + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Triple(out, sw, sh)
    }
}
