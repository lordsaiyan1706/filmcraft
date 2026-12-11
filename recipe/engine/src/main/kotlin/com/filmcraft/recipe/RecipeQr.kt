package com.filmcraft.recipe

import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * One recipe as a QR-code payload: a `noira://` link carrying the recipe file (compact JSON,
 * deflated, base64url). As a link, a phone's own camera app can offer to open it in Noira.
 */
object RecipeQr {
    const val PREFIX = "noira://r/1/"

    /** Longest payload that still scans reliably from a phone screen (QR version ~25 at level M). */
    const val MAX_PAYLOAD = 1800

    private const val MAX_JSON_BYTES = 256 * 1024

    fun encode(recipe: Recipe): String {
        val compact = Json.parseToJsonElement(RecipeCodec.encode(recipe.copy(favorite = false))).toString()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(deflate(compact.toByteArray()))
    }

    /** Recipe-file JSON from a scanned payload; also accepts a plain recipe file. Null if neither. */
    fun decode(text: String): String? {
        val t = text.trim()
        if (t.startsWith("{")) return t
        if (!t.startsWith(PREFIX)) return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(t.removePrefix(PREFIX)) }.getOrNull() ?: return null
        return runCatching { String(inflate(bytes)) }.getOrNull()
    }

    fun fits(payload: String): Boolean = payload.length <= MAX_PAYLOAD

    private fun deflate(input: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(input); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun inflate(input: ByteArray): ByteArray {
        val i = Inflater(true)
        i.setInput(input)
        val out = ByteArrayOutputStream(); val buf = ByteArray(1024)
        try {
            while (!i.finished()) {
                val n = i.inflate(buf)
                if (n == 0 && (i.needsInput() || i.needsDictionary())) break
                out.write(buf, 0, n)
                require(out.size() <= MAX_JSON_BYTES) { "too large" }
            }
            require(i.finished()) { "truncated" }
        } finally { i.end() }
        return out.toByteArray()
    }
}
