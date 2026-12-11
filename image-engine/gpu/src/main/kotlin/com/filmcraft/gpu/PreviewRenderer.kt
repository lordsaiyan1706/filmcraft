package com.filmcraft.gpu

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.pipeline.SpatialParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

data class OverlayOptions(
    val focusPeaking: Boolean = false,
    val zebra: Boolean = false,
    val peakingColor: FloatArray = floatArrayOf(0.95f, 0.25f, 0.2f),
)

data class RenderStats(
    val fps: Float = 0f,
    /** CPU time on the GL thread per frame (latch + draw + swap submit). */
    val cpuMs: Float = 0f,
    /** GPU time from EXT_disjoint_timer_query, null if unavailable. */
    val gpuMs: Float? = null,
    val framesRendered: Long = 0,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
)

/** Luminance histogram and clipping fractions of the *rendered* (recipe-applied) preview. */
class Histogram(val luma: IntArray, val highlightClip: Float, val shadowClip: Float, val total: Int)

/**
 * Live preview renderer. Owns a GL thread, the camera's [SurfaceTexture] (external OES texture),
 * and draws every camera frame through the same colour LUT / sharpening / grain code as the final
 * photograph, plus viewfinder overlays (peaking, zebra). The camera never waits for this thread:
 * SurfaceTexture always latches the newest frame and older ones are released.
 */
class PreviewRenderer {
    private val thread = HandlerThread("PreviewGL").apply { start() }
    private val handler = Handler(thread.looper)

    private lateinit var egl: EglCore
    private lateinit var pbuffer: EGLSurface
    private var window: EGLSurface? = null
    private var outW = 0
    private var outH = 0
    private var oesTex = 0
    private var lutTex = 0
    private var lutSize = 2
    private var program = 0
    private lateinit var look: ShaderLibrary.LookUniforms
    private var uTexMatrix = 0; private var uCrop = 0; private var uDx = 0; private var uDy = 0
    private var uPeaking = 0; private var uZebra = 0; private var uPeakColor = 0; private var uTime = 0; private var uPeakThreshold = 0
    private var uOverlays = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val stMatrix = FloatArray(16)

    private var inputW = 1440; private var inputH = 1080; private var inputRotated = true
    @Volatile private var spatial = SpatialParams()
    @Volatile private var overlays = OverlayOptions()
    @Volatile private var analysisEnabled = true
    private var pendingLut: Lut3D? = null

    // Analysis (histogram) target.
    private var anaTex = 0; private var anaFbo = 0
    private val anaW = 96; private val anaH = 128
    private val anaBuf: ByteBuffer = ByteBuffer.allocateDirect(anaW * anaH * 4).order(ByteOrder.nativeOrder())

    // Timing.
    private var frames = 0L
    private var windowStart = 0L
    private var windowFrames = 0
    private var cpuAccum = 0.0
    private var timerQueries: IntArray? = null
    private var queryIndex = 0
    private var gpuMsLast: Float? = null

    private val _stats = MutableStateFlow(RenderStats())
    val stats: StateFlow<RenderStats> = _stats.asStateFlow()
    private val _histogram = MutableStateFlow<Histogram?>(null)
    val histogram: StateFlow<Histogram?> = _histogram.asStateFlow()
    private val ready = CompletableDeferred<SurfaceTexture>()

    init {
        handler.post { initGl() }
    }

    /** The SurfaceTexture to hand to the camera as the preview output. */
    suspend fun cameraTexture(): SurfaceTexture = ready.await()

    private fun initGl() {
        try {
            egl = EglCore()
            pbuffer = egl.createPbuffer(1, 1)
            egl.makeCurrent(pbuffer)
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            oesTex = t[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            program = Gl.program(VERTEX, FRAGMENT)
            look = ShaderLibrary.LookUniforms(program)
            uTexMatrix = GLES30.glGetUniformLocation(program, "uTexMatrix")
            uCrop = GLES30.glGetUniformLocation(program, "uCrop")
            uDx = GLES30.glGetUniformLocation(program, "uDx")
            uDy = GLES30.glGetUniformLocation(program, "uDy")
            uPeaking = GLES30.glGetUniformLocation(program, "uPeaking")
            uZebra = GLES30.glGetUniformLocation(program, "uZebra")
            uPeakColor = GLES30.glGetUniformLocation(program, "uPeakColor")
            uPeakThreshold = GLES30.glGetUniformLocation(program, "uPeakThreshold")
            uTime = GLES30.glGetUniformLocation(program, "uTime")
            uOverlays = GLES30.glGetUniformLocation(program, "uOverlays")
            lutTex = Gl.uploadLut(0, Lut3D.identity(2)); lutSize = 2
            pendingLut?.let { applyLut(it) }
            anaTex = Gl.texture2D(GLES30.GL_RGBA8, anaW, anaH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            anaFbo = Gl.framebuffer(anaTex)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            if (egl.hasExtension("GL_EXT_disjoint_timer_query")) {
                timerQueries = IntArray(3).also { GLES30.glGenQueries(3, it, 0) }
            }
            val st = SurfaceTexture(oesTex)
            st.setOnFrameAvailableListener({ drawFrame() }, handler)
            surfaceTexture = st
            ready.complete(st)
        } catch (t: Throwable) {
            Log.e(TAG, "GL init failed", t)
            ready.completeExceptionally(t)
        }
    }

    /**
     * Sets the camera buffer size. [rotated] is true when the buffer is landscape on a portrait
     * display (sensor orientation 90/270), so the upright aspect is h:w.
     */
    fun setInput(width: Int, height: Int, rotated: Boolean) = handler.post {
        inputW = width; inputH = height; inputRotated = rotated
        surfaceTexture?.setDefaultBufferSize(width, height)
    }

    fun setOutput(surface: Surface?, width: Int, height: Int) = handler.post {
        window?.let { egl.releaseSurface(it); egl.makeCurrent(pbuffer) }
        window = null
        if (surface != null && surface.isValid) {
            try {
                window = egl.createWindowSurface(surface)
                outW = width; outH = height
            } catch (t: Throwable) {
                Log.e(TAG, "window surface failed", t)
            }
        }
    }

    fun setLut(lut: Lut3D) = handler.post { if (::egl.isInitialized) applyLut(lut) else pendingLut = lut }

    private fun applyLut(lut: Lut3D) {
        egl.makeCurrent(window ?: pbuffer)
        lutTex = Gl.uploadLut(lutTex, lut)
        lutSize = lut.size
    }

    fun setSpatial(p: SpatialParams) { spatial = p }
    fun setOverlays(o: OverlayOptions) { overlays = o }
    fun setAnalysisEnabled(enabled: Boolean) { analysisEnabled = enabled }

    private fun drawFrame() {
        val st = surfaceTexture ?: return
        val win = window
        val t0 = SystemClock.elapsedRealtimeNanos()
        egl.makeCurrent(win ?: pbuffer)
        try {
            st.updateTexImage()
        } catch (t: Throwable) {
            Log.w(TAG, "updateTexImage: ${t.message}"); return
        }
        if (win == null) return // keep latching so the camera never stalls
        st.getTransformMatrix(stMatrix)

        // Visible crop of the upright buffer so the image fills the view without distortion.
        val upW = if (inputRotated) inputH else inputW
        val upH = if (inputRotated) inputW else inputH
        val bufAspect = upW.toFloat() / upH
        val viewAspect = outW.toFloat() / max(outH, 1)
        var sx = 1f; var sy = 1f
        if (bufAspect > viewAspect) sx = viewAspect / bufAspect else sy = bufAspect / viewAspect
        val crop = floatArrayOf((1 - sx) / 2, (1 - sy) / 2, sx, sy)

        val queries = timerQueries
        if (queries != null) GLES30.glBeginQuery(GL_TIME_ELAPSED_EXT, queries[queryIndex])

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, outW, outH)
        bindCommon(crop, outW, outH, overlaysOn = true)
        Gl.drawQuad()

        if (queries != null) {
            GLES30.glEndQuery(GL_TIME_ELAPSED_EXT)
            readTimer(queries)
        }
        egl.swap(win)
        frames++

        if (analysisEnabled && frames % ANALYSIS_EVERY == 0L) analyse(crop)

        val cpuMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        cpuAccum += cpuMs
        windowFrames++
        val now = SystemClock.elapsedRealtime()
        if (windowStart == 0L) windowStart = now
        if (now - windowStart >= 1000) {
            _stats.value = RenderStats(
                fps = windowFrames * 1000f / (now - windowStart),
                cpuMs = (cpuAccum / windowFrames).toFloat(),
                gpuMs = gpuMsLast,
                framesRendered = frames,
                outputWidth = outW, outputHeight = outH,
            )
            windowStart = now; windowFrames = 0; cpuAccum = 0.0
        }
    }

    private fun bindCommon(crop: FloatArray, w: Int, h: Int, overlaysOn: Boolean, lutOff: Boolean = false) {
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uCam"), 0)
        GLES30.glUniformMatrix4fv(uTexMatrix, 1, false, stMatrix, 0)
        GLES30.glUniform4f(uCrop, crop[0], crop[1], crop[2], crop[3])
        // One output pixel expressed in texture space (through the transform matrix).
        val dx = crop[2] / max(w, 1); val dy = crop[3] / max(h, 1)
        GLES30.glUniform2f(uDx, stMatrix[0] * dx, stMatrix[1] * dx)
        GLES30.glUniform2f(uDy, stMatrix[4] * dy, stMatrix[5] * dy)
        val o = overlays
        GLES30.glUniform1i(uOverlays, if (overlaysOn) 1 else 0)
        GLES30.glUniform1i(uPeaking, if (o.focusPeaking) 1 else 0)
        GLES30.glUniform1i(uZebra, if (o.zebra) 1 else 0)
        GLES30.glUniform3f(uPeakColor, o.peakingColor[0], o.peakingColor[1], o.peakingColor[2])
        GLES30.glUniform1f(uPeakThreshold, 0.11f)
        GLES30.glUniform1f(uTime, (SystemClock.elapsedRealtime() % 100_000) / 1000f)
        look.set(
            if (lutOff) SpatialParams() else spatial, if (lutSize > 2 && !lutOff) ShaderLibrary.LUT_TRILINEAR else ShaderLibrary.LUT_OFF, lutSize, 1,
            imageShortSide = min(w, h), seedValue = (frames * 2654435761L).toInt(), ditherLsb = 1f,
            enableGrain = overlaysOn,
        )
    }

    private fun analyse(crop: FloatArray) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, anaFbo)
        GLES30.glViewport(0, 0, anaW, anaH)
        bindCommon(crop, anaW, anaH, overlaysOn = false)
        Gl.drawQuad()
        anaBuf.position(0)
        GLES30.glReadPixels(0, 0, anaW, anaH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, anaBuf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val bins = IntArray(HISTOGRAM_BINS)
        var hi = 0; var lo = 0
        val n = anaW * anaH
        for (i in 0 until n) {
            val r = anaBuf.get(i * 4).toInt() and 0xFF
            val g = anaBuf.get(i * 4 + 1).toInt() and 0xFF
            val b = anaBuf.get(i * 4 + 2).toInt() and 0xFF
            val y = (r * 54 + g * 183 + b * 19) shr 8
            bins[y * HISTOGRAM_BINS / 256]++
            if (max(r, max(g, b)) >= 252) hi++
            if (max(r, max(g, b)) <= 3) lo++
        }
        _histogram.value = Histogram(bins, hi.toFloat() / n, lo.toFloat() / n, n)

        // Same frame without the look: the camera's own brightness (target for RAW exposure matching).
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, anaFbo)
        bindCommon(crop, anaW, anaH, overlaysOn = false, lutOff = true)
        Gl.drawQuad()
        anaBuf.position(0)
        GLES30.glReadPixels(0, 0, anaW, anaH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, anaBuf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val lumaBins = IntArray(256)
        for (i in 0 until n) {
            val r = anaBuf.get(i * 4).toInt() and 0xFF
            val g = anaBuf.get(i * 4 + 1).toInt() and 0xFF
            val b = anaBuf.get(i * 4 + 2).toInt() and 0xFF
            lumaBins[(r * 77 + g * 150 + b * 29) shr 8]++ // BT.601 luma, as in camera YUV
        }
        var acc = 0; var median = 0
        for (v in 0..255) { acc += lumaBins[v]; if (acc * 2 >= n) { median = v; break } }
        _cameraLumaMedian.value = median / 255f
    }

    private val _cameraLumaMedian = MutableStateFlow<Float?>(null)
    /** Median luma (0..1) of the camera's preview image before the look is applied. */
    val cameraLumaMedian: StateFlow<Float?> = _cameraLumaMedian.asStateFlow()

    private fun readTimer(q: IntArray) {
        // Read the oldest query in the ring (non-blocking if available).
        val readIdx = (queryIndex + 1) % q.size
        val avail = IntArray(1)
        GLES30.glGetQueryObjectuiv(q[readIdx], GLES30.GL_QUERY_RESULT_AVAILABLE, avail, 0)
        if (avail[0] != 0 && frames >= q.size) {
            val disjoint = IntArray(1)
            GLES30.glGetIntegerv(GL_GPU_DISJOINT_EXT, disjoint, 0)
            val ns = IntArray(1)
            GLES30.glGetQueryObjectuiv(q[readIdx], GLES30.GL_QUERY_RESULT, ns, 0)
            if (disjoint[0] == 0) gpuMsLast = (ns[0].toLong() and 0xFFFFFFFFL) / 1e6f
        }
        queryIndex = (queryIndex + 1) % q.size
    }

    fun release() {
        handler.post {
            runCatching {
                surfaceTexture?.release()
                window?.let { egl.releaseSurface(it) }
                egl.releaseSurface(pbuffer)
                egl.release()
            }
            thread.quitSafely()
        }
    }

    companion object {
        private const val TAG = "PreviewRenderer"
        private const val ANALYSIS_EVERY = 6L
        const val HISTOGRAM_BINS = 64
        private const val GL_TIME_ELAPSED_EXT = 0x88BF
        private const val GL_GPU_DISJOINT_EXT = 0x8FBB

        private val VERTEX = """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            uniform mat4 uTexMatrix;
            uniform vec4 uCrop;
            out vec2 vTex;
            void main() {
                vec2 v = aPos * 0.5 + 0.5;
                vec2 t = uCrop.xy + v * uCrop.zw;
                vTex = (uTexMatrix * vec4(t, 0.0, 1.0)).xy;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()

        private val FRAGMENT = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
        """.trimIndent() + "\n" + ShaderLibrary.COMMON + "\n" + """
            uniform samplerExternalOES uCam;
            uniform vec2 uDx;
            uniform vec2 uDy;
            uniform int uOverlays;
            uniform int uPeaking;
            uniform int uZebra;
            uniform vec3 uPeakColor;
            uniform float uPeakThreshold;
            uniform float uTime;
            in vec2 vTex;
            out vec4 fragColor;

            void main() {
                vec3 c = texture(uCam, vTex).rgb;
                vec3 e = texture(uCam, vTex + uDx).rgb;
                vec3 w = texture(uCam, vTex - uDx).rgb;
                vec3 n = texture(uCam, vTex + uDy).rgb;
                vec3 s = texture(uCam, vTex - uDy).rgb;
                vec3 blur = (c * 4.0 + e + w + n + s) / 8.0;
                vec3 o = finish(c, blur, gl_FragCoord.xy);
                if (uOverlays == 1) {
                    if (uPeaking == 1) {
                        float g = abs(luma(e) - luma(w)) + abs(luma(n) - luma(s));
                        float k = smoothstep(uPeakThreshold, uPeakThreshold * 1.8, g);
                        o = mix(o, uPeakColor, k * 0.9);
                    }
                    if (uZebra == 1) {
                        float stripe = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y) / 14.0 + uTime));
                        if (max(o.r, max(o.g, o.b)) >= 0.985) o = mix(o, vec3(stripe), 0.65);
                        else if (max(o.r, max(o.g, o.b)) <= 0.012) o = mix(o, vec3(0.1, 0.3, 1.0) * stripe, 0.65);
                    }
                }
                fragColor = vec4(o, 1.0);
            }
        """.trimIndent()
    }
}
