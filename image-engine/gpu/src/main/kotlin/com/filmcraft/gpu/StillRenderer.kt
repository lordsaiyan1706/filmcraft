package com.filmcraft.gpu

import android.graphics.Bitmap
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.HalfFloat
import com.filmcraft.engine.raw.DenoiseParams
import com.filmcraft.engine.hdr.AlignmentField
import com.filmcraft.engine.hdr.LocalTone
import com.filmcraft.engine.raw.LensShadingMap
import com.filmcraft.engine.raw.RawDevelop
import com.filmcraft.engine.raw.RawMetadata
import com.filmcraft.engine.pipeline.SpatialParams
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min

/** Planar YUV input for the still renderer (8-bit, 4:2:0, full-range BT.601). */
class StillInput(val width: Int, val height: Int, val y: ByteArray, val u: ByteArray, val v: ByteArray)

class StillOutput(val processed: Bitmap, val original: Bitmap?, val gpuMs: Long, val readbackMs: Long)

/** One RAW_SENSOR frame (16-bit samples, row-major, no padding) with its development data. */
class RawInput(val data: ShortArray, val meta: RawMetadata)

/**
 * Full-resolution final-photo renderer on its own GL context and thread (never the preview's).
 *
 * Pass 1: YUV planes -> RGB at full resolution into an RGBA16F texture (RGBA8 if half-float
 *         rendering is unavailable) so pass 2 can read exact neighbours.
 * Pass 2: rotation/mirroring + `finish()` from [ShaderLibrary] with **tetrahedral** LUT
 *         interpolation, sharpening at native resolution and grain sized to the full image.
 * Readback into a Bitmap. Optionally renders the unprocessed original from the same frame.
 */
class StillRenderer {
    private val thread = HandlerThread("StillGL").apply { start() }
    private val handler = Handler(thread.looper)
    private var egl: EglCore? = null
    private var pbuffer: EGLSurface? = null
    private var yuvProgram = 0
    private var finishProgram = 0
    private var rawNormalize = 0
    private var rawDemosaic = 0
    private var rawDenoise = 0
    private var rawCurve = 0
    private var mergeInit = 0
    private var mergeAdd = 0
    private var mergeResolve = 0
    private var toneCells = 0
    private var toneApply = 0
    private var floatTarget = false

    /** State of the burst merge in progress (GL thread only). */
    private class Merge(val w: Int, val h: Int, val ref: Int, var acc: Int, var accFbo: Int, var spare: Int, var spareFbo: Int, var frames: Int)
    private var merge: Merge? = null

    /** RAW burst merge state: half-resolution quad textures (GL thread only). */
    private class RawMerge(
        val w0: Int, val h0: Int, val meta: RawMetadata, val ref: Int,
        var acc: Int, var wsum: Int, var fbo: Int, var spareAcc: Int, var spareW: Int, var spareFbo: Int, var frames: Int,
    )
    private var rawMerge: RawMerge? = null
    private var quadPack = 0
    private var quadInit = 0
    private var quadAdd = 0
    private var quadResolve = 0
    private var quadUnpack = 0
    private var look: ShaderLibrary.LookUniforms? = null
    private var lutTex = 0
    private var uploadedLut: Lut3D? = null
    private var halfFloatTarget = false
    private var maxTexture = 4096

    private fun ensureGl() {
        if (egl != null) return
        val e = EglCore()
        val pb = e.createPbuffer(1, 1)
        e.makeCurrent(pb)
        egl = e; pbuffer = pb
        yuvProgram = Gl.program(VERTEX, YUV_FRAGMENT)
        finishProgram = Gl.program(VERTEX, FINISH_FRAGMENT)
        look = ShaderLibrary.LookUniforms(finishProgram)
        halfFloatTarget = e.hasExtension("GL_EXT_color_buffer_half_float") || e.hasExtension("GL_EXT_color_buffer_float")
        floatTarget = e.hasExtension("GL_EXT_color_buffer_float")
        val mt = IntArray(1); GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, mt, 0); maxTexture = mt[0]
    }

    suspend fun render(
        input: StillInput, lut: Lut3D, spatial: SpatialParams, rotationDegrees: Int, mirror: Boolean,
        seed: Int, alsoOriginal: Boolean,
    ): StillOutput = suspendCancellableCoroutine { cont ->
        handler.post {
            try {
                cont.resume(renderOnGlThread(input, lut, spatial, rotationDegrees, mirror, seed, alsoOriginal))
            } catch (t: Throwable) {
                Log.e(TAG, "still render failed", t)
                cont.resumeWithException(t)
            }
        }
    }

    private fun renderOnGlThread(
        input: StillInput, lut: Lut3D, spatial: SpatialParams, rotation: Int, mirror: Boolean, seed: Int, alsoOriginal: Boolean,
    ): StillOutput {
        ensureGl()
        val w = input.width; val h = input.height
        require(w <= maxTexture && h <= maxTexture) { "Image ${w}x$h exceeds GL_MAX_TEXTURE_SIZE $maxTexture" }
        val t0 = SystemClock.elapsedRealtime()
        if (uploadedLut !== lut) { lutTex = Gl.uploadLut(lutTex, lut); uploadedLut = lut }

        val cw = (w + 1) / 2; val ch = (h + 1) / 2
        val yTex = Gl.texture2D(GLES30.GL_R8, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.y), GLES30.GL_NEAREST)
        val uTex = Gl.texture2D(GLES30.GL_R8, cw, ch, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.u))
        val vTex = Gl.texture2D(GLES30.GL_R8, cw, ch, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.v))
        val rgbTex = if (halfFloatTarget) Gl.texture2D(GLES30.GL_RGBA16F, w, h, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
        else Gl.texture2D(GLES30.GL_RGBA8, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null, GLES30.GL_NEAREST)
        val rgbFbo = Gl.framebuffer(rgbTex)

        // Pass 1: YUV -> RGB.
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(yuvProgram)
        bindTex(0, yTex); bindTex(1, uTex); bindTex(2, vTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uY"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uU"), 1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uV"), 2)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(yuvProgram, "uUvMatrix"), 1, false, IDENTITY3, 0)
        Gl.drawQuad()
        Gl.deleteTexture(yTex); Gl.deleteTexture(uTex); Gl.deleteTexture(vTex)

        val rotated = rotation == 90 || rotation == 270
        val outW = if (rotated) h else w
        val outH = if (rotated) w else h
        val processed = finishPass(rgbTex, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = false)
        val original = if (alsoOriginal) finishPass(rgbTex, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = true) else null
        Gl.deleteFramebuffer(rgbFbo); Gl.deleteTexture(rgbTex)
        val total = SystemClock.elapsedRealtime() - t0
        Gl.checkError("still")
        return StillOutput(processed.first, original?.first, total - processed.second - (original?.second ?: 0), processed.second + (original?.second ?: 0))
    }

    /** Returns the bitmap and the readback time in ms. */
    private fun finishPass(
        src: Int, srcW: Int, srcH: Int, outW: Int, outH: Int, rotation: Int, mirror: Boolean,
        spatial: SpatialParams, lut: Lut3D, seed: Int, original: Boolean,
    ): Pair<Bitmap, Long> {
        val outTex = Gl.texture2D(GLES30.GL_RGBA8, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null, GLES30.GL_NEAREST)
        val outFbo = Gl.framebuffer(outTex)
        GLES30.glViewport(0, 0, outW, outH)
        GLES30.glUseProgram(finishProgram)
        bindTex(0, src)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(finishProgram, "uSrc"), 0)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(finishProgram, "uSrcSize"), srcW, srcH)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(finishProgram, "uUvMatrix"), 1, false, uvMatrix(rotation, mirror), 0)
        look!!.set(
            spatial, if (original) ShaderLibrary.LUT_OFF else ShaderLibrary.LUT_TETRAHEDRAL, lut.size, 1,
            imageShortSide = min(outW, outH), seedValue = seed, ditherLsb = 1f,
            enableGrain = !original, enableSharpen = !original,
        )
        Gl.drawQuad()
        val t = SystemClock.elapsedRealtime()
        val buf = ByteBuffer.allocateDirect(outW * outH * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        buf.position(0)
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buf)
        val readMs = SystemClock.elapsedRealtime() - t
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        Gl.deleteFramebuffer(outFbo); Gl.deleteTexture(outTex)
        return bmp to readMs
    }

    /**
     * Applies a look to an already upright, display-referred image (a kept source): same LUT,
     * sharpening, grain and dither as a capture. Grain is sized to this image's dimensions, so a
     * downscaled preview and the full-size result look alike.
     */
    suspend fun renderBitmap(source: Bitmap, lut: Lut3D, spatial: SpatialParams, seed: Int): StillOutput =
        suspendCancellableCoroutine { cont ->
            handler.post {
                try {
                    ensureGl()
                    val w = source.width; val h = source.height
                    require(w <= maxTexture && h <= maxTexture) { "Image ${w}x$h exceeds GL_MAX_TEXTURE_SIZE $maxTexture" }
                    val t0 = SystemClock.elapsedRealtime()
                    if (uploadedLut !== lut) { lutTex = Gl.uploadLut(lutTex, lut); uploadedLut = lut }
                    val src = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
                    val tex = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
                    android.opengl.GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, src, 0)
                    if (src !== source) src.recycle()
                    val out = finishPass(tex, w, h, w, h, 0, false, spatial, lut, seed, original = false)
                    Gl.deleteTexture(tex)
                    Gl.checkError("bitmap")
                    val total = SystemClock.elapsedRealtime() - t0
                    cont.resume(StillOutput(out.first, null, total - out.second, out.second))
                } catch (t: Throwable) {
                    Log.e(TAG, "bitmap render failed", t)
                    cont.resumeWithException(t)
                }
            }
        }

    // ------------------------------------------------------------------ burst merge (HDR)

    /** YUV planes -> RGBA16F display-referred texture (pass 1 of a still). Caller deletes it. */
    private fun yuvToRgb(input: StillInput, filter: Int): Int {
        val w = input.width; val h = input.height
        val cw = (w + 1) / 2; val ch = (h + 1) / 2
        val yTex = Gl.texture2D(GLES30.GL_R8, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.y), GLES30.GL_NEAREST)
        val uTex = Gl.texture2D(GLES30.GL_R8, cw, ch, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.u))
        val vTex = Gl.texture2D(GLES30.GL_R8, cw, ch, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(input.v))
        val rgb = Gl.texture2D(GLES30.GL_RGBA16F, w, h, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, filter)
        val fbo = Gl.framebuffer(rgb)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(yuvProgram)
        bindTex(0, yTex); bindTex(1, uTex); bindTex(2, vTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uY"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uU"), 1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(yuvProgram, "uV"), 2)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(yuvProgram, "uUvMatrix"), 1, false, IDENTITY3, 0)
        Gl.drawQuad()
        Gl.deleteTexture(yTex); Gl.deleteTexture(uTex); Gl.deleteTexture(vTex); Gl.deleteFramebuffer(fbo)
        return rgb
    }

    private suspend fun <T> gl(block: () -> T): T = suspendCancellableCoroutine { cont ->
        handler.post {
            try { cont.resume(block()) } catch (t: Throwable) { Log.e(TAG, "GL task failed", t); cont.resumeWithException(t) }
        }
    }

    /** Starts a merge with [ref] as the reference frame (its geometry defines the result). */
    suspend fun mergeBegin(ref: StillInput) = gl {
        ensureGl()
        check(halfFloatTarget) { "Burst merge needs half-float render targets" }
        mergeRelease()
        if (mergeInit == 0) {
            mergeInit = Gl.program(VERTEX, MergeShaders.INIT)
            mergeAdd = Gl.program(VERTEX, MergeShaders.ADD)
            mergeResolve = Gl.program(VERTEX, MergeShaders.RESOLVE)
            toneCells = Gl.program(VERTEX, MergeShaders.CELLS)
            toneApply = Gl.program(VERTEX, MergeShaders.APPLY)
        }
        val w = ref.width; val h = ref.height
        require(w <= maxTexture && h <= maxTexture)
        val refTex = yuvToRgb(ref, GLES30.GL_NEAREST)
        val (accFmt, accType) = if (floatTarget) GLES30.GL_RGBA32F to GLES30.GL_FLOAT else GLES30.GL_RGBA16F to GLES30.GL_HALF_FLOAT
        val acc = Gl.texture2D(accFmt, w, h, GLES30.GL_RGBA, accType, null, GLES30.GL_NEAREST)
        val accFbo = Gl.framebuffer(acc)
        val spare = Gl.texture2D(accFmt, w, h, GLES30.GL_RGBA, accType, null, GLES30.GL_NEAREST)
        val spareFbo = Gl.framebuffer(spare)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, accFbo)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(mergeInit)
        bindTex(0, refTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeInit, "uRef"), 0)
        Gl.drawQuad()
        merge = Merge(w, h, refTex, acc, accFbo, spare, spareFbo, 1)
    }

    /** Aligns-and-adds one more frame using [field] (from TileAligner). */
    suspend fun mergeAdd(frame: StillInput, field: AlignmentField) = gl {
        val m = merge ?: error("mergeBegin not called")
        require(frame.width == m.w && frame.height == m.h) { "Burst frame size changed" }
        val alt = yuvToRgb(frame, GLES30.GL_LINEAR)
        // RG32F is not filterable everywhere; RG16F is, and +-150 px offsets keep ~0.06 px precision.
        val half = ByteBuffer.allocateDirect(field.tilesX * field.tilesY * 2 * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until field.tilesX * field.tilesY) { half.putShort(HalfFloat.fromFloat(field.dx[i])); half.putShort(HalfFloat.fromFloat(field.dy[i])) }
        half.position(0)
        val fieldTex = Gl.texture2D(GLES30.GL_RG16F, field.tilesX, field.tilesY, GLES30.GL_RG, GLES30.GL_HALF_FLOAT, half, GLES30.GL_LINEAR)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, m.spareFbo)
        GLES30.glViewport(0, 0, m.w, m.h)
        GLES30.glUseProgram(mergeAdd)
        bindTex(0, m.ref); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeAdd, "uRef"), 0)
        bindTex(1, alt); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeAdd, "uAlt"), 1)
        bindTex(2, m.acc); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeAdd, "uAcc"), 2)
        bindTex(3, fieldTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeAdd, "uField"), 3)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(mergeAdd, "uSize"), m.w, m.h)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(mergeAdd, "uTiles"), field.tilesX.toFloat(), field.tilesY.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(mergeAdd, "uTile"), field.tile.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(mergeAdd, "uSigma"), field.noiseSigma.toFloat())
        drawInBands(m.w, m.h)
        Gl.deleteTexture(alt); Gl.deleteTexture(fieldTex)
        // Ping-pong.
        val t = m.acc; val f = m.accFbo
        m.acc = m.spare; m.accFbo = m.spareFbo; m.spare = t; m.spareFbo = f
        m.frames++
    }

    /**
     * Resolves the merge, applies local tone mapping ([lift] for dark regions, [hold] for bright
     * ones, 0 = off) and finishes
     * like any still (LUT, sharpening, grain, orientation).
     */
    suspend fun mergeFinish(
        lift: Double, hold: Double, lut: Lut3D, spatial: SpatialParams, rotation: Int, mirror: Boolean, seed: Int, alsoOriginal: Boolean,
    ): StillOutput = gl {
        val m = merge ?: error("mergeBegin not called")
        val t0 = SystemClock.elapsedRealtime()
        if (uploadedLut !== lut) { lutTex = Gl.uploadLut(lutTex, lut); uploadedLut = lut }
        val w = m.w; val h = m.h
        val merged = Gl.texture2D(GLES30.GL_RGBA16F, w, h, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
        val mergedFbo = Gl.framebuffer(merged)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(mergeResolve)
        bindTex(0, m.acc); GLES30.glUniform1i(GLES30.glGetUniformLocation(mergeResolve, "uAcc"), 0)
        Gl.drawQuad()
        Gl.deleteFramebuffer(mergedFbo)
        mergeRelease()

        val image = if (lift > 0 || hold > 0) localTone(merged, w, h, lift, hold) else merged
        val rotated = rotation == 90 || rotation == 270
        val outW = if (rotated) h else w
        val outH = if (rotated) w else h
        val processed = finishPass(image, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = false)
        val original = if (alsoOriginal) finishPass(image, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = true) else null
        Gl.deleteTexture(image)
        Gl.checkError("merge")
        val readback = processed.second + (original?.second ?: 0)
        StillOutput(processed.first, original?.first, SystemClock.elapsedRealtime() - t0 - readback, readback)
    }

    /**
     * Local tone mapping of a display-referred RGBA16F texture: cell grid on the GPU, gain grid on
     * the CPU (LocalTone), joint-bilateral apply on the GPU. Returns a new texture; deletes [src].
     */
    private fun localTone(src: Int, w: Int, h: Int, lift: Double, hold: Double): Int {
        if (toneCells == 0) {
            toneCells = Gl.program(VERTEX, MergeShaders.CELLS)
            toneApply = Gl.program(VERTEX, MergeShaders.APPLY)
        }
        val cw = (w + LocalTone.CELL - 1) / LocalTone.CELL; val ch = (h + LocalTone.CELL - 1) / LocalTone.CELL
        val cellsTex = Gl.texture2D(GLES30.GL_RGBA8, cw, ch, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null, GLES30.GL_NEAREST)
        val cellsFbo = Gl.framebuffer(cellsTex)
        GLES30.glViewport(0, 0, cw, ch)
        GLES30.glUseProgram(toneCells)
        bindTex(0, src); GLES30.glUniform1i(GLES30.glGetUniformLocation(toneCells, "uImg"), 0)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(toneCells, "uSize"), w, h)
        Gl.drawQuad()
        val buf = ByteBuffer.allocateDirect(cw * ch * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, cw, ch, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        Gl.deleteFramebuffer(cellsFbo); Gl.deleteTexture(cellsTex)
        val cells = FloatArray(cw * ch) { i ->
            val hi = buf.get(i * 4).toInt() and 0xFF; val lo = buf.get(i * 4 + 1).toInt() and 0xFF
            ((hi * 256 + lo) / 65535.0 * 18.0 - 16.0).toFloat()
        }
        val grid = LocalTone.grid(cells, cw, ch, lift, hold)
        val gridData = ByteBuffer.allocateDirect(cw * ch * 2 * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until cw * ch) { gridData.putShort(HalfFloat.fromFloat(grid.base[i])); gridData.putShort(HalfFloat.fromFloat(grid.gainEv[i])) }
        gridData.position(0)
        val gridTex = Gl.texture2D(GLES30.GL_RG16F, cw, ch, GLES30.GL_RG, GLES30.GL_HALF_FLOAT, gridData, GLES30.GL_NEAREST)
        val toned = Gl.texture2D(GLES30.GL_RGBA16F, w, h, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
        val tonedFbo = Gl.framebuffer(toned)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(toneApply)
        bindTex(0, src); GLES30.glUniform1i(GLES30.glGetUniformLocation(toneApply, "uImg"), 0)
        bindTex(1, gridTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(toneApply, "uGrid"), 1)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(toneApply, "uGridSize"), cw, ch)
        drawInBands(w, h)
        Gl.deleteFramebuffer(tonedFbo); Gl.deleteTexture(gridTex); Gl.deleteTexture(src)
        return toned
    }

    // ------------------------------------------------------------------ RAW burst merge

    private fun ensureRawPrograms() {
        if (rawNormalize == 0) {
            rawNormalize = Gl.program(VERTEX, RawShaders.NORMALIZE)
            rawDemosaic = Gl.program(VERTEX, RawShaders.DEMOSAIC)
            rawDenoise = Gl.program(VERTEX, RawShaders.DENOISE)
            rawCurve = Gl.program(VERTEX, RawShaders.CURVE)
        }
        if (quadPack == 0) {
            quadPack = Gl.program(VERTEX, MergeShaders.QUAD_PACK)
            quadInit = Gl.program(VERTEX, MergeShaders.QUAD_INIT)
            quadAdd = Gl.program(VERTEX, MergeShaders.QUAD_ADD)
            quadResolve = Gl.program(VERTEX, MergeShaders.QUAD_RESOLVE)
            quadUnpack = Gl.program(VERTEX, MergeShaders.QUAD_UNPACK)
        }
    }

    /** Framebuffer writing to two textures at once (merge sums and weights). */
    private fun fbo2(a: Int, b: Int): Int {
        val f = IntArray(1)
        GLES30.glGenFramebuffers(1, f, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, a, 0)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT1, GLES30.GL_TEXTURE_2D, b, 0)
        GLES30.glDrawBuffers(2, intArrayOf(GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_COLOR_ATTACHMENT1), 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "Merge framebuffer incomplete: 0x${Integer.toHexString(status)}" }
        return f[0]
    }

    /** RAW frame -> quad texture (RGBA16F, half resolution, levels applied). [filter] for sampling. */
    private fun packQuad(input: RawInput, filter: Int): Int {
        val m = input.meta
        val w = m.width; val h = m.height
        require(input.data.size == w * h) { "RAW data ${input.data.size} != ${w}x$h" }
        val rawTex = Gl.texture2D(
            GLES30.GL_R16UI, w, h, GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_SHORT,
            ByteBuffer.allocateDirect(w * h * 2).order(ByteOrder.nativeOrder()).also { it.asShortBuffer().put(input.data) }, GLES30.GL_NEAREST,
        )
        val quad = Gl.texture2D(GLES30.GL_RGBA16F, w / 2, h / 2, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, filter)
        val fbo = Gl.framebuffer(quad)
        GLES30.glViewport(0, 0, w / 2, h / 2)
        GLES30.glUseProgram(quadPack)
        bindTex(0, rawTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadPack, "uRaw"), 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(quadPack, "uBlack"), m.black[0], m.black[1], m.black[2], m.black[3])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(quadPack, "uWhite"), m.white)
        Gl.drawQuad()
        Gl.deleteTexture(rawTex); Gl.deleteFramebuffer(fbo)
        return quad
    }

    /** Starts a RAW merge; [ref]'s metadata (gains, matrix, noise, shading) develops the result. */
    suspend fun rawMergeBegin(ref: RawInput) = gl {
        ensureGl()
        check(halfFloatTarget) { "RAW merge needs half-float render targets" }
        ensureRawPrograms()
        rawMergeRelease()
        val w0 = ref.meta.width / 2; val h0 = ref.meta.height / 2
        require(ref.meta.width <= maxTexture && ref.meta.height <= maxTexture)
        val refQuad = packQuad(ref, GLES30.GL_NEAREST)
        val (fmt, type) = if (floatTarget) GLES30.GL_RGBA32F to GLES30.GL_FLOAT else GLES30.GL_RGBA16F to GLES30.GL_HALF_FLOAT
        fun tex() = Gl.texture2D(fmt, w0, h0, GLES30.GL_RGBA, type, null, GLES30.GL_NEAREST)
        val acc = tex(); val wsum = tex(); val spareAcc = tex(); val spareW = tex()
        val fbo = fbo2(acc, wsum); val spareFbo = fbo2(spareAcc, spareW)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, w0, h0)
        GLES30.glUseProgram(quadInit)
        bindTex(0, refQuad); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadInit, "uRef"), 0)
        Gl.drawQuad()
        rawMerge = RawMerge(w0, h0, ref.meta, refQuad, acc, wsum, fbo, spareAcc, spareW, spareFbo, 1)
    }

    /** Adds a frame; [field] in quad units (BurstMerge.toQuadUnits). */
    suspend fun rawMergeAdd(frame: RawInput, field: AlignmentField) = gl {
        val m = rawMerge ?: error("rawMergeBegin not called")
        require(frame.meta.width / 2 == m.w0 && frame.meta.height / 2 == m.h0) { "Burst frame size changed" }
        val alt = packQuad(frame, GLES30.GL_LINEAR)
        val half = ByteBuffer.allocateDirect(field.tilesX * field.tilesY * 2 * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until field.tilesX * field.tilesY) { half.putShort(HalfFloat.fromFloat(field.dx[i])); half.putShort(HalfFloat.fromFloat(field.dy[i])) }
        half.position(0)
        val fieldTex = Gl.texture2D(GLES30.GL_RG16F, field.tilesX, field.tilesY, GLES30.GL_RG, GLES30.GL_HALF_FLOAT, half, GLES30.GL_LINEAR)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, m.spareFbo)
        GLES30.glViewport(0, 0, m.w0, m.h0)
        GLES30.glUseProgram(quadAdd)
        bindTex(0, m.ref); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadAdd, "uRef"), 0)
        bindTex(1, alt); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadAdd, "uAlt"), 1)
        bindTex(2, m.acc); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadAdd, "uAcc"), 2)
        bindTex(3, m.wsum); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadAdd, "uW"), 3)
        bindTex(4, fieldTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadAdd, "uField"), 4)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(quadAdd, "uSize"), m.w0, m.h0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(quadAdd, "uTiles"), field.tilesX.toFloat(), field.tilesY.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(quadAdd, "uTile"), field.tile.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(quadAdd, "uSigma"), field.noiseSigma.toFloat())
        drawInBands(m.w0, m.h0)
        Gl.deleteTexture(alt); Gl.deleteTexture(fieldTex)
        val a = m.acc; val w = m.wsum; val f = m.fbo
        m.acc = m.spareAcc; m.wsum = m.spareW; m.fbo = m.spareFbo
        m.spareAcc = a; m.spareW = w; m.spareFbo = f
        m.frames++
    }

    /**
     * Resolves the RAW merge and develops it once: shading + white balance, demosaic, colour,
     * noise reduction with the noise model divided by [effectiveFrames], exposure + base curve,
     * local tone mapping ([lift]/[hold]), then the common finish.
     */
    suspend fun rawMergeFinish(
        gain: Double, dn: DenoiseParams, effectiveFrames: Double, lift: Double, hold: Double,
        lut: Lut3D, spatial: SpatialParams, rotation: Int, mirror: Boolean, seed: Int, alsoOriginal: Boolean,
    ): StillOutput = gl {
        val rm = rawMerge ?: error("rawMergeBegin not called")
        val t0 = SystemClock.elapsedRealtime()
        if (uploadedLut !== lut) { lutTex = Gl.uploadLut(lutTex, lut); uploadedLut = lut }
        val m = rm.meta
        val w = m.width; val h = m.height
        // Resolve.
        val merged = Gl.texture2D(GLES30.GL_RGBA16F, rm.w0, rm.h0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
        val mFbo = Gl.framebuffer(merged)
        GLES30.glViewport(0, 0, rm.w0, rm.h0)
        GLES30.glUseProgram(quadResolve)
        bindTex(0, rm.acc); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadResolve, "uAcc"), 0)
        bindTex(1, rm.wsum); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadResolve, "uW"), 1)
        Gl.drawQuad()
        Gl.deleteFramebuffer(mFbo)
        rawMergeRelease()
        // Unpack to a full-resolution mosaic with shading and white balance.
        val shading = m.shading ?: LensShadingMap.flat()
        val lscHalf = ByteBuffer.allocateDirect(shading.gains.size * 2).order(ByteOrder.nativeOrder())
        shading.gains.forEach { lscHalf.putShort(HalfFloat.fromFloat(it)) }
        lscHalf.position(0)
        val lscTex = Gl.texture2D(GLES30.GL_RGBA16F, shading.cols, shading.rows, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, lscHalf, GLES30.GL_LINEAR)
        val nTex = Gl.texture2D(GLES30.GL_R16F, w, h, GLES30.GL_RED, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
        val nFbo = Gl.framebuffer(nTex)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(quadUnpack)
        bindTex(0, merged); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadUnpack, "uQuad"), 0)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(quadUnpack, "uSize"), w, h)
        GLES30.glUniform4i(GLES30.glGetUniformLocation(quadUnpack, "uCfa"), m.cfa.channels[0], m.cfa.channels[1], m.cfa.channels[2], m.cfa.channels[3])
        bindTex(1, lscTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(quadUnpack, "uLsc"), 1)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(quadUnpack, "uLscSize"), shading.cols.toFloat(), shading.rows.toFloat())
        GLES30.glUniform4f(GLES30.glGetUniformLocation(quadUnpack, "uWb"), m.wbGains[0], m.wbGains[1], m.wbGains[2], m.wbGains[3])
        Gl.drawQuad()
        Gl.deleteFramebuffer(nFbo); Gl.deleteTexture(merged)
        rawDevelop(nTex, lscTex, shading, m, gain, dn, 1.0 / effectiveFrames.coerceAtLeast(1.0), lift, hold, lut, spatial, rotation, mirror, seed, alsoOriginal, t0)
    }

    suspend fun rawMergeCancel() = gl { rawMergeRelease() }

    private fun rawMergeRelease() {
        val m = rawMerge ?: return
        listOf(m.ref, m.acc, m.wsum, m.spareAcc, m.spareW).forEach { Gl.deleteTexture(it) }
        Gl.deleteFramebuffer(m.fbo); Gl.deleteFramebuffer(m.spareFbo)
        rawMerge = null
    }

    /** Frees an unfinished merge (e.g. capture failed). */
    suspend fun mergeCancel() = gl { mergeRelease() }

    private fun mergeRelease() {
        val m = merge ?: return
        Gl.deleteTexture(m.ref); Gl.deleteTexture(m.acc); Gl.deleteTexture(m.spare)
        Gl.deleteFramebuffer(m.accFbo); Gl.deleteFramebuffer(m.spareFbo)
        merge = null
    }

    /** True when this GPU can run [renderRaw] (needs half-float render targets). */
    /** GL_MAX_TEXTURE_SIZE: the largest still side this GPU can process. */
    suspend fun maxTextureSize(): Int = suspendCancellableCoroutine { cont ->
        handler.post { runCatching { ensureGl(); cont.resume(maxTexture) }.onFailure { cont.resumeWithException(it) } }
    }

    suspend fun supportsRaw(): Boolean = suspendCancellableCoroutine { cont ->
        handler.post { runCatching { ensureGl(); cont.resume(halfFloatTarget) }.onFailure { cont.resumeWithException(it) } }
    }

    /**
     * Develops a RAW frame on the GPU (see RawDevelop for the steps) and finishes it exactly like
     * a YUV still: same LUT, sharpening, grain, dither and orientation handling.
     */
    suspend fun renderRaw(
        input: RawInput, exposureGain: Double, denoise: DenoiseParams, lut: Lut3D, spatial: SpatialParams,
        rotationDegrees: Int, mirror: Boolean, seed: Int, alsoOriginal: Boolean = false,
    ): StillOutput = suspendCancellableCoroutine { cont ->
        handler.post {
            try {
                cont.resume(renderRawOnGlThread(input, exposureGain, denoise, lut, spatial, rotationDegrees, mirror, seed, alsoOriginal))
            } catch (t: Throwable) {
                Log.e(TAG, "raw render failed", t)
                cont.resumeWithException(t)
            }
        }
    }

    private fun renderRawOnGlThread(
        input: RawInput, gain: Double, dn: DenoiseParams, lut: Lut3D, spatial: SpatialParams, rotation: Int, mirror: Boolean, seed: Int,
        alsoOriginal: Boolean,
    ): StillOutput {
        ensureGl()
        check(halfFloatTarget) { "RAW development needs half-float render targets" }
        if (rawNormalize == 0) {
            rawNormalize = Gl.program(VERTEX, RawShaders.NORMALIZE)
            rawDemosaic = Gl.program(VERTEX, RawShaders.DEMOSAIC)
            rawDenoise = Gl.program(VERTEX, RawShaders.DENOISE)
            rawCurve = Gl.program(VERTEX, RawShaders.CURVE)
        }
        val m = input.meta
        val w = m.width; val h = m.height
        require(input.data.size == w * h) { "RAW data ${input.data.size} != ${w}x$h" }
        require(w <= maxTexture && h <= maxTexture) { "Image ${w}x$h exceeds GL_MAX_TEXTURE_SIZE $maxTexture" }
        val t0 = SystemClock.elapsedRealtime()
        if (uploadedLut !== lut) { lutTex = Gl.uploadLut(lutTex, lut); uploadedLut = lut }

        val rawTex = Gl.texture2D(
            GLES30.GL_R16UI, w, h, GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_SHORT,
            ByteBuffer.allocateDirect(w * h * 2).order(ByteOrder.nativeOrder()).also { it.asShortBuffer().put(input.data) }, GLES30.GL_NEAREST,
        )
        val shading = m.shading ?: LensShadingMap.flat()
        val lscHalf = ByteBuffer.allocateDirect(shading.gains.size * 2).order(ByteOrder.nativeOrder())
        shading.gains.forEach { lscHalf.putShort(HalfFloat.fromFloat(it)) }
        lscHalf.position(0)
        val lscTex = Gl.texture2D(GLES30.GL_RGBA16F, shading.cols, shading.rows, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, lscHalf, GLES30.GL_LINEAR)

        fun commonCfa(prog: Int) {
            GLES30.glUniform2i(GLES30.glGetUniformLocation(prog, "uSize"), w, h)
            GLES30.glUniform4i(GLES30.glGetUniformLocation(prog, "uCfa"), m.cfa.channels[0], m.cfa.channels[1], m.cfa.channels[2], m.cfa.channels[3])
            GLES30.glUniform2f(GLES30.glGetUniformLocation(prog, "uLscSize"), shading.cols.toFloat(), shading.rows.toFloat())
            bindTex(1, lscTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uLsc"), 1)
        }
        fun target(internal: Int, format: Int): Pair<Int, Int> {
            val t = Gl.texture2D(internal, w, h, format, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
            return t to Gl.framebuffer(t)
        }
        GLES30.glViewport(0, 0, w, h)

        // 1. normalise
        val (nTex, nFbo) = target(GLES30.GL_R16F, GLES30.GL_RED)
        GLES30.glUseProgram(rawNormalize)
        commonCfa(rawNormalize)
        bindTex(0, rawTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(rawNormalize, "uRaw"), 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(rawNormalize, "uBlack"), m.black[0], m.black[1], m.black[2], m.black[3])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawNormalize, "uWhite"), m.white)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(rawNormalize, "uWb"), m.wbGains[0], m.wbGains[1], m.wbGains[2], m.wbGains[3])
        Gl.drawQuad()
        Gl.deleteTexture(rawTex); Gl.deleteFramebuffer(nFbo)

        return rawDevelop(nTex, lscTex, shading, m, gain, dn, 1.0, 0.0, 0.0, lut, spatial, rotation, mirror, seed, alsoOriginal, t0)
    }

    /**
     * RAW development from a normalised mosaic texture ([nTex], R16F, gains applied): demosaic,
     * highlights, colour matrix, noise reduction (noise model scaled by [noiseScale]), exposure +
     * base curve, optional local tone mapping, then the common finish. Deletes [nTex] and [lscTex].
     */
    private fun rawDevelop(
        nTex: Int, lscTex: Int, shading: LensShadingMap, m: RawMetadata, gain: Double, dn: DenoiseParams, noiseScale: Double,
        lift: Double, hold: Double, lut: Lut3D, spatial: SpatialParams, rotation: Int, mirror: Boolean, seed: Int, alsoOriginal: Boolean, t0: Long,
    ): StillOutput {
        val w = m.width; val h = m.height
        fun target(internal: Int, format: Int): Pair<Int, Int> {
            val t = Gl.texture2D(internal, w, h, format, GLES30.GL_HALF_FLOAT, null, GLES30.GL_NEAREST)
            return t to Gl.framebuffer(t)
        }
        GLES30.glViewport(0, 0, w, h)
        // 2. demosaic + highlights + colour matrix
        val (linTex, linFbo) = target(GLES30.GL_RGBA16F, GLES30.GL_RGBA)
        GLES30.glUseProgram(rawDemosaic)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(rawDemosaic, "uSize"), w, h)
        GLES30.glUniform4i(GLES30.glGetUniformLocation(rawDemosaic, "uCfa"), m.cfa.channels[0], m.cfa.channels[1], m.cfa.channels[2], m.cfa.channels[3])
        GLES30.glUniform2f(GLES30.glGetUniformLocation(rawDemosaic, "uLscSize"), shading.cols.toFloat(), shading.rows.toFloat())
        bindTex(1, lscTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(rawDemosaic, "uLsc"), 1)
        bindTex(0, nTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(rawDemosaic, "uN"), 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawDemosaic, "uMinWb"), m.minWbGain)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(rawDemosaic, "uCcm"), 1, true, m.ccm.toFloatArray(), 0)
        drawInBands(w, h)
        Gl.deleteTexture(nTex); Gl.deleteTexture(lscTex); Gl.deleteFramebuffer(linFbo)

        // 3. noise reduction
        val (denTex, denFbo) = target(GLES30.GL_RGBA16F, GLES30.GL_RGBA)
        GLES30.glUseProgram(rawDenoise)
        bindTex(0, linTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(rawDenoise, "uLin"), 0)
        GLES30.glUniform2i(GLES30.glGetUniformLocation(rawDenoise, "uSize"), w, h)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawDenoise, "uS"), ((m.noise?.meanS ?: RawDevelop.DEFAULT_S) * noiseScale).toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawDenoise, "uO"), ((m.noise?.meanO ?: RawDevelop.DEFAULT_O) * noiseScale).toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawDenoise, "uLuma"), dn.luma.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawDenoise, "uChroma"), dn.chroma.toFloat())
        drawInBands(w, h)
        Gl.deleteTexture(linTex); Gl.deleteFramebuffer(denFbo)

        // 4. exposure + base curve -> display-referred
        val (dispTex0, dispFbo) = target(GLES30.GL_RGBA16F, GLES30.GL_RGBA)
        GLES30.glUseProgram(rawCurve)
        bindTex(0, denTex); GLES30.glUniform1i(GLES30.glGetUniformLocation(rawCurve, "uLin"), 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(rawCurve, "uGain"), gain.toFloat())
        Gl.drawQuad()
        Gl.deleteTexture(denTex); Gl.deleteFramebuffer(dispFbo)
        val dispTex = if (lift > 0 || hold > 0) localTone(dispTex0, w, h, lift, hold) else dispTex0

        // 5. same finish as YUV stills
        val rotated = rotation == 90 || rotation == 270
        val outW = if (rotated) h else w
        val outH = if (rotated) w else h
        val processed = finishPass(dispTex, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = false)
        val original = if (alsoOriginal) finishPass(dispTex, w, h, outW, outH, rotation, mirror, spatial, lut, seed, original = true) else null
        Gl.deleteTexture(dispTex)
        Gl.checkError("raw")
        val total = SystemClock.elapsedRealtime() - t0
        val readback = processed.second + (original?.second ?: 0)
        return StillOutput(processed.first, original?.first, total - readback, readback)
    }

    /**
     * Draws the full-screen quad in horizontal bands with a flush between them, so no single GPU
     * submission of a heavy pass runs long (drivers may reset long-running work).
     */
    private fun drawInBands(w: Int, h: Int, bands: Int = 8) {
        val bandH = (h + bands - 1) / bands
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        var y = 0
        while (y < h) {
            GLES30.glScissor(0, y, w, minOf(bandH, h - y))
            Gl.drawQuad()
            GLES30.glFlush()
            y += bandH
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    /** GL driver facts that matter for still rendering (for the validation report). */
    suspend fun glInfo(): Map<String, String> = suspendCancellableCoroutine { cont ->
        handler.post {
            try {
                ensureGl()
                cont.resume(
                    mapOf(
                        "renderer" to (GLES30.glGetString(GLES30.GL_RENDERER) ?: "?"),
                        "version" to (GLES30.glGetString(GLES30.GL_VERSION) ?: "?"),
                        "halfFloatTarget" to halfFloatTarget.toString(),
                        "maxTextureSize" to maxTexture.toString(),
                    ),
                )
            } catch (t: Throwable) {
                cont.resumeWithException(t)
            }
        }
    }

    private fun bindTex(unit: Int, tex: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
    }

    fun release() = handler.post {
        runCatching { pbuffer?.let { egl?.releaseSurface(it) }; egl?.release() }
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "StillRenderer"
        private val IDENTITY3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /**
         * Maps output uv (u right, v down from the top of the upright photo) to source uv (t down
         * from the top row of the sensor image). [rotation] is the clockwise rotation that makes the
         * sensor image upright; [mirror] flips the result horizontally (front camera).
         * Returned column-major for glUniformMatrix3fv.
         */
        fun uvMatrix(rotation: Int, mirror: Boolean): FloatArray {
            val m = if (mirror) -1f else 1f
            val k = if (mirror) 1f else 0f
            // Row-major affine: s = a*u + b*v + c ; t = d*u + e*v + f, with u' = m*u + k.
            val (row1, row2) = when (rotation) {
                90 -> floatArrayOf(0f, 1f, 0f) to floatArrayOf(-m, 0f, 1f - k)
                180 -> floatArrayOf(-m, 0f, 1f - k) to floatArrayOf(0f, -1f, 1f)
                270 -> floatArrayOf(0f, -1f, 1f) to floatArrayOf(m, 0f, k)
                else -> floatArrayOf(m, 0f, k) to floatArrayOf(0f, 1f, 0f)
            }
            return floatArrayOf(row1[0], row2[0], 0f, row1[1], row2[1], 0f, row1[2], row2[2], 1f)
        }

        /** Applies [uvMatrix] on the CPU (used by tests). */
        fun mapUv(matrix: FloatArray, u: Float, v: Float): Pair<Float, Float> =
            (matrix[0] * u + matrix[3] * v + matrix[6]) to (matrix[1] * u + matrix[4] * v + matrix[7])

        private val VERTEX = """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            uniform mat3 uUvMatrix;
            out vec2 vUv;
            void main() {
                // Output uv with v = 0 at the top row of the final image (first row read back is GL y=0).
                vec2 uv = vec2(aPos.x * 0.5 + 0.5, aPos.y * 0.5 + 0.5);
                vUv = (uUvMatrix * vec3(uv, 1.0)).xy;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()

        private val YUV_FRAGMENT = """
            #version 300 es
            precision highp float;
            uniform sampler2D uY;
            uniform sampler2D uU;
            uniform sampler2D uV;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                // Camera2 YUV_420_888 for stills is JFIF: full-range BT.601.
                float y = texture(uY, vUv).r;
                float u = texture(uU, vUv).r - 0.5;
                float v = texture(uV, vUv).r - 0.5;
                vec3 rgb = vec3(y + 1.402 * v, y - 0.344136 * u - 0.714136 * v, y + 1.772 * u);
                fragColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
            }
        """.trimIndent()

        private val FINISH_FRAGMENT = "#version 300 es\n" + ShaderLibrary.COMMON + "\n" + """
            uniform sampler2D uSrc;
            uniform ivec2 uSrcSize;
            in vec2 vUv;
            out vec4 fragColor;
            vec3 px(ivec2 p) { return texelFetch(uSrc, clamp(p, ivec2(0), uSrcSize - 1), 0).rgb; }
            void main() {
                ivec2 p = clamp(ivec2(floor(vUv * vec2(uSrcSize))), ivec2(0), uSrcSize - 1);
                vec3 c = px(p);
                vec3 blur = (c * 4.0 + px(p + ivec2(1, 0)) + px(p - ivec2(1, 0)) + px(p + ivec2(0, 1)) + px(p - ivec2(0, 1))) / 8.0;
                fragColor = vec4(finish(c, blur, gl_FragCoord.xy), 1.0);
            }
        """.trimIndent()
    }
}
