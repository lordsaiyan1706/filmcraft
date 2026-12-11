package com.filmcraft.storage.recipes

import com.filmcraft.engine.EngineVersion
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.pipeline.ColorParams
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Disk cache of baked LUTs. A LUT is a pure function of the compiled [ColorParams], the grid size
 * and the engine version, so that triple is the key: nothing stale can be returned. Loading a
 * 65³ LUT (3.3 MB) takes a few ms versus ~250 ms to bake warm and ~2 s on a cold start.
 */
class LutCache(private val dir: File, private val maxEntries: Int = 16) {

    fun key(params: ColorParams, size: Int): String {
        val text = "engine=${EngineVersion.VALUE};size=$size;$params"
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun get(key: String, size: Int): Lut3D? {
        val f = File(dir, "$key.lut")
        if (!f.isFile) return null
        return try {
            val bytes = f.readBytes()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (b.int != MAGIC || b.int != size) return null.also { f.delete() }
            val n = size * size * size * 3
            if (bytes.size != 8 + n * 4) return null.also { f.delete() }
            val data = FloatArray(n)
            b.asFloatBuffer().get(data)
            f.setLastModified(System.currentTimeMillis())
            Lut3D(size, data)
        } catch (t: Throwable) {
            f.delete(); null
        }
    }

    fun put(key: String, lut: Lut3D) {
        runCatching {
            dir.mkdirs()
            val b = ByteBuffer.allocate(8 + lut.data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(MAGIC); b.putInt(lut.size)
            b.asFloatBuffer().put(lut.data)
            val tmp = File(dir, "$key.tmp")
            tmp.writeBytes(b.array())
            if (!tmp.renameTo(File(dir, "$key.lut"))) tmp.delete()
            prune()
        }
    }

    private fun prune() {
        val files = dir.listFiles { f -> f.name.endsWith(".lut") }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(maxEntries).forEach { it.delete() }
    }

    companion object {
        private const val MAGIC = 0x46434C54 // "FCLT"
    }
}
