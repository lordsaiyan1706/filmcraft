package com.filmcraft.app.recipes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.max
import kotlin.math.roundToInt

/** Drawing QR codes and reading them from pictures (zxing). */
object QrCodes {
    /** Dark modules on white, with the standard quiet zone; [size] in pixels. */
    fun render(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4, EncodeHintType.CHARACTER_SET to "UTF-8"),
        )
        val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    /** A shareable card: the code with the recipe's name and how to open it. */
    fun card(text: String, title: String): Bitmap {
        val w = 1080; val qr = render(text, 900)
        val out = Bitmap.createBitmap(w, 1260, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(qr, (w - qr.width) / 2f, 60f, null)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textAlign = Paint.Align.CENTER }
        p.typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL); p.textSize = 64f
        c.drawText(title.take(32), w / 2f, 1060f, p)
        p.typeface = Typeface.MONOSPACE; p.textSize = 30f; p.letterSpacing = 0.12f; p.color = Color.rgb(110, 107, 100)
        c.drawText("NOIRA RECIPE · RECIPES › IMPORT › SCAN", w / 2f, 1140f, p)
        return out
    }

    /** Reads a QR code from a picture (e.g. a screenshot of a shared code); null if none is found. */
    fun read(context: Context, uri: Uri): String? = runCatching {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            val s = info.size
            val scale = minOf(1.0, 1600.0 / max(s.width, s.height))
            if (scale < 1.0) d.setTargetSize((s.width * scale).roundToInt(), (s.height * scale).roundToInt())
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        read(bmp)
    }.getOrNull()

    fun read(bmp: Bitmap): String? {
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        val src = RGBLuminanceSource(bmp.width, bmp.height, px)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))
        for (bin in listOf(HybridBinarizer(src), GlobalHistogramBinarizer(src))) {
            runCatching { return QRCodeReader().decode(BinaryBitmap(bin), hints).text }
        }
        return null
    }
}
