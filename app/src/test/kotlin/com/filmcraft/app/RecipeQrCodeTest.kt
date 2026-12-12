package com.filmcraft.app

import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.DecodeResult
import com.filmcraft.recipe.RecipeCodec
import com.filmcraft.recipe.RecipeQr
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every built-in recipe survives the full trip: payload → QR image → scan → recipe. */
class RecipeQrCodeTest {
    @Test fun qrImagesScanBackToTheSameRecipe() {
        for (r in BuiltInRecipes.ALL) {
            val payload = RecipeQr.encode(r)
            val m = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 720, 720,
                mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))
            val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else -1 }
            // The same reader the app uses for pictures of codes.
            val text = com.filmcraft.app.recipes.QrDecode.read(px, m.width, m.height)
                ?: throw AssertionError("${r.name}: ${payload.length} chars, ${m.width}px: not found")
            assertEquals(payload, text)
            val back = (RecipeCodec.decode(RecipeQr.decode(text)!!) as DecodeResult.Success).recipes.single()
            assertEquals(r.copy(favorite = false), back)
        }
    }

    @Test fun payloadIsALink() {
        assertTrue(RecipeQr.encode(BuiltInRecipes.DEFAULT).startsWith("noira://r/1/"))
    }
}
