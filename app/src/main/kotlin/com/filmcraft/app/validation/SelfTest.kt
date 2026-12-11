package com.filmcraft.app.validation

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import com.filmcraft.camera.perf.PerformanceMonitor
import com.filmcraft.engine.lut.Lut3D
import com.filmcraft.engine.lut.LutBaker
import com.filmcraft.engine.pipeline.GrainParams
import com.filmcraft.engine.pipeline.SpatialParams
import com.filmcraft.engine.validation.CheckResult
import com.filmcraft.engine.validation.CheckStatus
import com.filmcraft.engine.validation.ParityChart
import com.filmcraft.engine.validation.ParityLimits
import com.filmcraft.engine.validation.ParityStats
import com.filmcraft.gpu.StillInput
import com.filmcraft.gpu.StillRenderer
import com.filmcraft.gpu.RawInput
import com.filmcraft.engine.raw.CfaPattern
import com.filmcraft.engine.raw.DenoiseParams
import com.filmcraft.engine.raw.LensShadingMap
import com.filmcraft.engine.raw.NoiseModel
import com.filmcraft.engine.raw.RawDevelop
import com.filmcraft.engine.raw.RawMetadata
import com.filmcraft.engine.raw.SyntheticRaw
import com.filmcraft.engine.hdr.BurstMerge
import com.filmcraft.engine.raw.RawQuad
import com.filmcraft.engine.hdr.LocalTone
import com.filmcraft.engine.hdr.TileAligner
import kotlin.math.roundToInt
import com.filmcraft.recipe.BuiltInRecipes
import com.filmcraft.recipe.RecipeCompiler
import com.filmcraft.storage.dng.DngInspector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

/**
 * On-device validation (Phase 3). Each check measures something on the phone itself and reports
 * PASS/FAIL against stated limits, or INFO for measurements without a limit. Nothing here assumes
 * a result: a check that cannot run reports SKIPPED with the reason.
 *
 * Used by the in-app Validation screen and by the instrumented test.
 */
class SelfTest(
    private val context: Context,
    private val still: StillRenderer,
    private val perf: PerformanceMonitor?,
    private val captureLog: CaptureLog?,
) {
    private val chart by lazy { ParityChart.build() }
    private val noSpatial = SpatialParams(grain = GrainParams(strength = 0.0), sharpness = 0.0)

    suspend fun runAll(onProgress: (String) -> Unit = {}): List<CheckResult> {
        val out = ArrayList<CheckResult>()
        suspend fun step(name: String, block: suspend () -> List<CheckResult>) {
            onProgress(name)
            out += try { block() } catch (t: Throwable) {
                listOf(CheckResult("error.$name", name, CheckStatus.FAIL, "${t::class.simpleName}: ${t.message}"))
            }
        }
        step("GPU") { listOf(gpuInfo()) }
        step("colour parity") { gpuParity() }
        step("geometry") { listOf(gpuGeometry()) }
        step("RAW development") { listOf(rawParity()) + lastRawCapture() }
        step("HDR merge") { listOf(hdrParity(), rawHdrParity()) + lastHdrCapture() }
        step("LUT bake") { listOf(lutBakeTiming()) }
        step("DNG") { latestDng() }
        step("performance") { benchmarks() }
        step("capture timing") { listOf(captureTimings()) }
        return out
    }

    suspend fun gpuInfo(): CheckResult {
        val info = still.glInfo()
        val half = info["halfFloatTarget"] == "true"
        return CheckResult(
            "gpu.info", "GPU", if (half) CheckStatus.PASS else CheckStatus.WARN,
            "${info["renderer"]} · ${info["version"]} · half-float render target: ${info["halfFloatTarget"]} · max texture ${info["maxTextureSize"]}" +
                if (!half) " (8-bit intermediate: expect banding in stills)" else "",
        )
    }

    /** GPU still path vs. the double-precision engine on a synthetic chart, for several looks. */
    suspend fun gpuParity(recipeIds: List<String> = PARITY_RECIPES): List<CheckResult> = recipeIds.mapNotNull { id ->
        val recipe = BuiltInRecipes.byId(id) ?: return@mapNotNull null
        val compiled = RecipeCompiler.compile(recipe)
        val (lut, expected) = withContext(Dispatchers.Default) {
            LutBaker.bake(compiled.color, Lut3D.DEFAULT_SIZE, threads = THREADS) to chart.reference(compiled.color)
        }
        val bmp = render(lut, rotation = 0, mirror = false)
        val pixels = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        val w = bmp.width
        bmp.recycle()
        val stats = ParityStats.compare(chart, expected) { x, y, px ->
            val c = pixels[y * w + x]
            px[0] = (c shr 16) and 0xFF; px[1] = (c shr 8) and 0xFF; px[2] = c and 0xFF
        }
        CheckResult(
            "gpu.parity.${recipe.film.profileId}", "Colour parity: ${recipe.name}",
            if (stats.passed) CheckStatus.PASS else CheckStatus.FAIL,
            "GPU vs engine, 8-bit levels: mean %.2f, p99 %.2f, max %.2f (limits %.1f / %.1f / %.1f), worst patch %s, %d px".format(
                stats.mean, stats.p99, stats.max, ParityLimits.MEAN, ParityLimits.P99, ParityLimits.MAX, stats.worst, stats.samples,
            ),
            mapOf("mean" to stats.mean, "p99" to stats.p99, "max" to stats.max),
        )
    }

    /**
     * Rotation/mirroring of the still path, checked against an independent CPU definition of a
     * clockwise rotation (catches GL row-order and readback flips).
     */
    suspend fun gpuGeometry(): CheckResult {
        val recipe = BuiltInRecipes.DEFAULT
        val lut = withContext(Dispatchers.Default) { LutBaker.bake(RecipeCompiler.compile(recipe).color, Lut3D.DEFAULT_SIZE, THREADS) }
        val base = render(lut, 0, false)
        val basePx = IntArray(base.width * base.height).also { base.getPixels(it, 0, base.width, 0, 0, base.width, base.height) }
        val w = chart.width; val h = chart.height
        // Source pixels inside a patch interior (so dither and chroma filtering are not an issue).
        val interior = BooleanArray(w * h)
        chart.patches.forEach { p ->
            for (yy in p.y0 + ParityChart.INSET until p.y0 + ParityChart.PATCH - ParityChart.INSET)
                for (xx in p.x0 + ParityChart.INSET until p.x0 + ParityChart.PATCH - ParityChart.INSET) interior[yy * w + xx] = true
        }
        val cases = listOf(90 to false, 180 to false, 270 to false, 0 to true, 90 to true, 270 to true)
        val failures = ArrayList<String>()
        var compared = 0
        for ((rot, mirror) in cases) {
            val bmp = render(lut, rot, mirror)
            val expectW = if (rot % 180 == 0) w else h
            if (bmp.width != expectW) { failures += "rot $rot mirror $mirror: size ${bmp.width}x${bmp.height}"; bmp.recycle(); continue }
            val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
            var bad = 0; var n = 0
            for (oy in 0 until bmp.height step 3) for (ox in 0 until bmp.width step 3) {
                val (sx, sy) = ParityChart.expectedSourcePixel(ox, oy, w, h, rot, mirror)
                if (!interior[sy * w + sx]) continue
                n++
                if (maxChannelDiff(px[oy * bmp.width + ox], basePx[sy * w + sx]) > 3) bad++
            }
            compared += n
            if (bad > n / 100) failures += "rot $rot mirror $mirror: $bad/$n pixels misplaced"
            bmp.recycle()
        }
        base.recycle()
        return CheckResult(
            "gpu.geometry", "Rotation & mirroring", if (failures.isEmpty()) CheckStatus.PASS else CheckStatus.FAIL,
            if (failures.isEmpty()) "${cases.size} orientations, $compared pixels compared" else failures.joinToString("; "),
        )
    }

    /**
     * GPU RAW development vs. the double-precision reference on a synthetic GBRG frame with lens
     * shading, white balance, a colour matrix and sensor-like noise. LUT identity, no grain.
     */
    suspend fun rawParity(): CheckResult {
        if (!still.supportsRaw()) return CheckResult("raw.parity", "RAW development (GPU vs reference)", CheckStatus.SKIPPED, "GPU lacks half-float render targets")
        val w = 192; val h = 144
        val noise = NoiseModel(DoubleArray(4) { 2e-4 }, DoubleArray(4) { 4e-6 })
        val shading = LensShadingMap(5, 4, FloatArray(80) { i -> val cell = i / 4; val c = cell % 5; val r = cell / 5; (1.0 + 0.12 * ((c - 2) * (c - 2) + (r - 1.5) * (r - 1.5))).toFloat() })
        val meta = RawMetadata(
            w, h, CfaPattern.GBRG, floatArrayOf(64f, 64f, 64f, 64f), 1023f, floatArrayOf(2.05f, 1f, 1f, 1.62f),
            com.filmcraft.engine.math.Mat3.of(1.62, -0.48, -0.14, -0.22, 1.47, -0.25, 0.04, -0.58, 1.54), noise, shading,
        )
        val rnd = java.util.Random(11)
        val scene = SyntheticRaw.smoothScene(w, h)
        val mosaic = SyntheticRaw.mosaic(scene, meta).let { m ->
            ShortArray(m.size) { i -> (m[i] + rnd.nextGaussian() * 2.5).roundToInt().coerceIn(0, 1023).toShort() }
        }
        val gain = 1.4
        val expected = withContext(Dispatchers.Default) { RawDevelop.develop(mosaic, meta, gain) }
        val out = still.renderRaw(RawInput(mosaic, meta), gain, DenoiseParams(), identityLut, noSpatial, 0, false, 1)
        val bmp = out.processed
        val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        bmp.recycle()
        val errors = ArrayList<Double>()
        for (y in 8 until h - 8) for (x in 8 until w - 8) {
            val c = px[y * w + x]; val o = (y * w + x) * 3
            val e = maxOf(abs(((c shr 16) and 0xFF) - expected[o] * 255), abs(((c shr 8) and 0xFF) - expected[o + 1] * 255), abs((c and 0xFF) - expected[o + 2] * 255))
            errors += e
        }
        errors.sort()
        val mean = errors.average(); val p99 = errors[(errors.size - 1) * 99 / 100]; val mx = errors.last()
        val pass = mean <= 1.0 && p99 <= 3.0 && mx <= 8.0
        return CheckResult(
            "raw.parity", "RAW development (GPU vs reference)", if (pass) CheckStatus.PASS else CheckStatus.FAIL,
            "demosaic + shading + WB + matrix + noise reduction + tone, 8-bit levels: mean %.2f, p99 %.2f, max %.2f (limits 1 / 3 / 8), %d px, GPU %d ms".format(
                mean, p99, mx, errors.size, out.gpuMs,
            ),
            mapOf("mean" to mean, "p99" to p99, "max" to mx),
        )
    }

    fun lastRawCapture(): List<CheckResult> {
        val rec = captureLog?.records?.value?.lastOrNull { it.pipeline == "RAW" || it.rawFallbackReason != null } ?: return emptyList()
        return listOf(
            CheckResult(
                "raw.capture", "RAW development (last photo)",
                if (rec.pipeline == "RAW") CheckStatus.INFO else CheckStatus.WARN,
                if (rec.pipeline == "RAW") "developed from RAW, exposure match %+.2f EV%s".format(rec.rawExposureEv ?: 0.0, if (rec.ispVersion != null) ", camera-processed comparison saved" else "")
                else "fell back to camera processing: ${rec.rawFallbackReason}",
                rec.rawExposureEv?.let { mapOf("exposureEv" to it) } ?: emptyMap(),
            ),
        )
    }

    private val identityLut by lazy { Lut3D.identity(Lut3D.DEFAULT_SIZE) }

    /**
     * GPU burst merge + local tone mapping vs. the reference on synthetic grey frames: hand-shake
     * shifts, sensor-like noise and an object that appears in one frame only. Alignment is computed
     * once (TileAligner) and used by both, so this checks the merge and tone code paths.
     */
    suspend fun hdrParity(): CheckResult {
        if (!still.supportsRaw()) return CheckResult("hdr.parity", "HDR merge (GPU vs reference)", CheckStatus.SKIPPED, "GPU lacks half-float render targets")
        val w = 256; val h = 192
        fun frame(ox: Double, oy: Double, seed: Long, blob: Boolean): ByteArray {
            val rnd = java.util.Random(seed)
            return ByteArray(w * h) { i ->
                val x = i % w + ox; val y = i / w + oy
                var v = com.filmcraft.engine.hdr.SyntheticTexture.at(x, y)
                if (blob && (i % w) in 150..180 && (i / w) in 40..70) v = 0.95
                ((v + 0.015 * rnd.nextGaussian()) * 255).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        val ys = listOf(frame(0.0, 0.0, 1, false), frame(3.0, -2.0, 2, false), frame(-4.0, 1.5, 3, true), frame(1.0, 4.0, 4, false))
        val chroma = ByteArray((w / 2) * (h / 2)) { 128.toByte() }
        val aligner = TileAligner(2)
        val refPyr = aligner.pyramid(ys[0], w, h)
        val fields = ys.drop(1).map { aligner.align(refPyr, aligner.pyramid(it, w, h)) }
        fun rgb(y: ByteArray) = DoubleArray(w * h * 3) { i -> (y[i / 3].toInt() and 0xFF) / 255.0 }
        val expected = withContext(Dispatchers.Default) {
            val merged = BurstMerge.merge(rgb(ys[0]), ys.drop(1).map(::rgb).zip(fields), w, h)
            val (cells, cw, ch) = LocalTone.cells(merged, w, h)
            LocalTone.apply(merged, w, h, LocalTone.grid(cells, cw, ch, 0.4))
            merged
        }
        val t0 = android.os.SystemClock.elapsedRealtime()
        still.mergeBegin(StillInput(w, h, ys[0], chroma, chroma))
        ys.drop(1).zip(fields).forEach { (y, f) -> still.mergeAdd(StillInput(w, h, y, chroma, chroma), f) }
        val out = still.mergeFinish(0.4, 0.4, identityLut, noSpatial, 0, false, 1, alsoOriginal = false)
        val ms = android.os.SystemClock.elapsedRealtime() - t0
        val px = IntArray(w * h).also { out.processed.getPixels(it, 0, w, 0, 0, w, h) }
        out.processed.recycle()
        val errors = ArrayList<Double>()
        for (y in 8 until h - 8) for (x in 8 until w - 8) {
            val c = px[y * w + x]
            errors += abs(((c shr 8) and 0xFF) - expected[(y * w + x) * 3 + 1] * 255)
        }
        errors.sort()
        val mean = errors.average(); val p99 = errors[(errors.size - 1) * 99 / 100]; val mx = errors.last()
        val pass = mean <= 1.0 && p99 <= 3.0 && mx <= 8.0
        return CheckResult(
            "hdr.parity", "HDR merge (GPU vs reference)", if (pass) CheckStatus.PASS else CheckStatus.FAIL,
            "4 frames, align + robust merge + local tone, 8-bit levels: mean %.2f, p99 %.2f, max %.2f (limits 1 / 3 / 8); noise estimate %.4f; %d ms".format(
                mean, p99, mx, fields.first().noiseSigma, ms,
            ),
            mapOf("mean" to mean, "p99" to p99, "max" to mx),
        )
    }

    /**
     * RAW-domain merge (quads) + development + local tone on the GPU vs the reference
     * (BurstMerge.mergeChannels, RawDevelop.developMerged, LocalTone) on synthetic shifted, noisy
     * GBRG frames. Alignment fields are computed once and shared.
     */
    suspend fun rawHdrParity(): CheckResult {
        if (!still.supportsRaw()) return CheckResult("hdr.raw.parity", "RAW HDR merge (GPU vs reference)", CheckStatus.SKIPPED, "GPU lacks half-float render targets")
        val w = 192; val h = 144
        val noise = NoiseModel(DoubleArray(4) { 2e-4 }, DoubleArray(4) { 4e-6 })
        val meta = RawMetadata(
            w, h, CfaPattern.GBRG, floatArrayOf(64f, 64f, 64f, 64f), 1023f, floatArrayOf(2.05f, 1f, 1f, 1.62f),
            com.filmcraft.engine.math.Mat3.of(1.62, -0.48, -0.14, -0.22, 1.47, -0.25, 0.04, -0.58, 1.54), noise,
            LensShadingMap(5, 4, FloatArray(80) { i -> val cell = i / 4; val c = cell % 5; val r = cell / 5; (1.0 + 0.12 * ((c - 2) * (c - 2) + (r - 1.5) * (r - 1.5))).toFloat() }),
        )
        val base = SyntheticRaw.smoothScene(w + 8, h + 8)
        fun frame(ox: Int, oy: Int, seed: Long): ShortArray {
            val scene = DoubleArray(w * h * 3) { i -> val p = i / 3; val c = i % 3; base[(((p / w) + 4 + oy) * (w + 8) + (p % w) + 4 + ox) * 3 + c] }
            val rnd = java.util.Random(seed)
            return SyntheticRaw.mosaic(scene, meta).let { m -> ShortArray(m.size) { i -> (m[i] + rnd.nextGaussian() * 3.0).roundToInt().coerceIn(0, 1023).toShort() } }
        }
        val frames = listOf(frame(0, 0, 1), frame(2, -2, 2), frame(-2, 0, 3))
        val w0 = w / 2; val h0 = h / 2
        val aligner = TileAligner(2)
        val grays = frames.map { RawQuad.grayFromMosaic(it, meta) }
        val refPyr = aligner.pyramidFromLevel0(grays[0], w0, h0)
        val fields = grays.drop(1).map { BurstMerge.toQuadUnits(aligner.align(refPyr, aligner.pyramidFromLevel0(it, w0, h0))) }
        val gain = 1.3; val eff = 2.5; val lift = 0.25; val hold = 0.4
        val expected = withContext(Dispatchers.Default) {
            fun q(f: ShortArray) = RawQuad.fromMosaic(f, meta).let { a -> DoubleArray(a.size) { a[it].toDouble() } }
            val merged = BurstMerge.mergeChannels(q(frames[0]), frames.drop(1).map(::q).zip(fields), w0, h0, 4)
            val mosaic = RawQuad.toMosaic(FloatArray(merged.size) { merged[it].toFloat() }, w0, h0)
            val dev = RawDevelop.developMerged(mosaic, meta, gain, eff)
            val (cells, cw, ch) = LocalTone.cells(dev, w, h)
            LocalTone.apply(dev, w, h, LocalTone.grid(cells, cw, ch, lift, hold))
            dev
        }
        val t0 = android.os.SystemClock.elapsedRealtime()
        still.rawMergeBegin(RawInput(frames[0], meta))
        frames.drop(1).zip(fields).forEach { (f, fld) -> still.rawMergeAdd(RawInput(f, meta), fld) }
        val out = still.rawMergeFinish(gain, DenoiseParams(), eff, lift, hold, identityLut, noSpatial, 0, false, 1, alsoOriginal = false)
        val ms = android.os.SystemClock.elapsedRealtime() - t0
        val px = IntArray(w * h).also { out.processed.getPixels(it, 0, w, 0, 0, w, h) }
        out.processed.recycle()
        val errors = ArrayList<Double>()
        for (y in 8 until h - 8) for (x in 8 until w - 8) {
            val c = px[y * w + x]; val o = (y * w + x) * 3
            errors += maxOf(abs(((c shr 16) and 0xFF) - expected[o] * 255), abs(((c shr 8) and 0xFF) - expected[o + 1] * 255), abs((c and 0xFF) - expected[o + 2] * 255))
        }
        errors.sort()
        val mean = errors.average(); val p99 = errors[(errors.size - 1) * 99 / 100]; val mx = errors.last()
        val pass = mean <= 1.0 && p99 <= 3.0 && mx <= 8.0
        return CheckResult(
            "hdr.raw.parity", "RAW HDR merge (GPU vs reference)", if (pass) CheckStatus.PASS else CheckStatus.FAIL,
            "3 RAW frames, quad merge + development + local tone, 8-bit levels: mean %.2f, p99 %.2f, max %.2f (limits 1 / 3 / 8); %d ms".format(mean, p99, mx, ms),
            mapOf("mean" to mean, "p99" to p99, "max" to mx),
        )
    }

    fun lastHdrCapture(): List<CheckResult> {
        val rec = captureLog?.records?.value?.lastOrNull { it.hdr != null } ?: return emptyList()
        return listOf(CheckResult("hdr.capture", "HDR (last photo)", CheckStatus.INFO, rec.hdr!!))
    }

    suspend fun lutBakeTiming(): CheckResult = withContext(Dispatchers.Default) {
        val params = RecipeCompiler.compile(BuiltInRecipes.DEFAULT).color
        LutBaker.bake(params, 17, THREADS) // warm-up (class loading, JIT)
        val times = (1..3).map {
            val t = SystemClock.elapsedRealtime(); LutBaker.bake(params, Lut3D.DEFAULT_SIZE, THREADS); SystemClock.elapsedRealtime() - t
        }
        CheckResult(
            "lut.bake", "LUT bake (65³, $THREADS threads)", CheckStatus.INFO,
            "min ${times.min()} ms, max ${times.max()} ms (runs off the UI thread; delays only the look change)",
            mapOf("minMs" to times.min().toDouble(), "maxMs" to times.max().toDouble()),
        )
    }

    suspend fun latestDng(): List<CheckResult> {
        val rec = captureLog?.lastWithDng()
        // Prefer this session's last DNG (its RAW stream size is known); otherwise the newest
        // DNG the app saved earlier (size check skipped).
        val found = withContext(Dispatchers.IO) { locateDng(rec) } ?: return listOf(
            CheckResult(
                "dng", "RAW (DNG)", CheckStatus.SKIPPED,
                if (rec != null) "The DNG saved this session (${rec.dngName}) no longer exists — it was deleted or moved. Take a new RAW photo and run again."
                else "No DNG found in Pictures/Noira. Enable RAW, take a photo, then run again.",
            ),
        )
        val (uri, how) = found
        val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            ?: return listOf(CheckResult("dng", "RAW (DNG)", CheckStatus.FAIL, "Cannot read $uri"))
        val sameSession = how != NEWEST_DNG
        val results = withContext(Dispatchers.Default) {
            DngInspector.inspect(bytes, rec?.rawStreamSize?.width?.takeIf { sameSession }, rec?.rawStreamSize?.height?.takeIf { sameSession })
        }
        val source = if (rec != null && sameSession) "lens ${rec.lensLabel}x, camera ${rec.cameraId}${rec.physicalId?.let { "/$it" } ?: ""}, " else ""
        return listOf(CheckResult("dng.source", "DNG under test", CheckStatus.INFO, "$source${bytes.size / 1024} KB, found via $how")) + results
    }

    /** Finds the DNG to test: recorded URI, then by file name, then the newest one the app saved. */
    private fun locateDng(rec: CaptureRecord?): Pair<android.net.Uri, String>? {
        val resolver = context.contentResolver
        fun readable(uri: android.net.Uri) = runCatching { resolver.openFileDescriptor(uri, "r")?.use { true } ?: false }.getOrDefault(false)
        rec?.dng?.let { if (readable(it)) return it to "recorded URI" }
        val collection = android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun query(selection: String, args: Array<String>): android.net.Uri? =
            resolver.query(
                collection, arrayOf(android.provider.MediaStore.MediaColumns._ID), selection, args,
                "${android.provider.MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(collection, c.getLong(0)) else null }
        rec?.dngName?.let { name ->
            query("${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name))?.let { if (readable(it)) return it to "file name (the recorded MediaStore id had changed)" }
        }
        query(
            "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)",
            arrayOf("%.dng", "%/Noira/%", "%/FilmCraft/%"),
        )?.let { if (readable(it)) return it to NEWEST_DNG }
        return null
    }

    fun benchmarks(): List<CheckResult> {
        val list = perf?.benchmarks?.value.orEmpty()
        if (list.isEmpty()) return listOf(
            CheckResult("perf", "Preview frame rate", CheckStatus.SKIPPED,
                "No measurement yet. Turn on the performance overlay and tap MEASURE 10 s in the viewfinder (once at 30 and once at 60 fps)."),
        )
        return list.mapIndexed { i, b ->
            CheckResult(
                "perf.$i", "Preview: ${b.label}", if (b.sustained) CheckStatus.PASS else CheckStatus.WARN,
                "requested ${b.requestedFps} fps over ${b.seconds} s: camera avg %.1f / min %.1f, preview avg %.1f / p5 %.1f / min %.1f; render CPU %.2f ms (p95 %.2f); GPU %s; thermal %d→%d".format(
                    b.cameraFpsAvg, b.cameraFpsMin, b.previewFpsAvg, b.previewFpsP5, b.previewFpsMin, b.renderCpuMsAvg, b.renderCpuMsP95,
                    b.gpuMsAvg?.let { "%.2f ms (p95 %.2f)".format(it, b.gpuMsP95 ?: 0f) } ?: "n/a", b.thermalStart, b.thermalEnd,
                ) + if (b.sustained) "" else " — the requested rate was not sustained",
                listOfNotNull("previewFpsAvg" to b.previewFpsAvg.toDouble(), "previewFpsP5" to b.previewFpsP5.toDouble(),
                    b.gpuMsAvg?.let { "gpuMsAvg" to it.toDouble() }).toMap(),
            )
        }
    }

    fun captureTimings(): CheckResult {
        val h = perf?.captureHistory().orEmpty()
        if (h.isEmpty()) return CheckResult("capture", "Capture timing", CheckStatus.SKIPPED, "No photos taken this session.")
        val last = h.last()
        return CheckResult(
            "capture", "Capture timing", CheckStatus.INFO,
            "${h.size} shots, total avg %.0f ms / max %d ms; last ${last.width}x${last.height}: acquire ${last.acquisitionMs}, GPU+readback ${last.processingMs}, encode+save ${last.encodeAndSaveMs} ms".format(
                h.map { it.totalMs }.average(), h.maxOf { it.totalMs },
            ),
            mapOf("avgTotalMs" to h.map { it.totalMs }.average(), "maxTotalMs" to h.maxOf { it.totalMs }.toDouble()),
        )
    }

    private suspend fun render(lut: Lut3D, rotation: Int, mirror: Boolean): Bitmap =
        still.render(
            StillInput(chart.width, chart.height, chart.y, chart.u, chart.v), lut, noSpatial, rotation, mirror,
            seed = 1, alsoOriginal = false,
        ).processed

    private fun maxChannelDiff(a: Int, b: Int): Int =
        max(abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)), max(abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)), abs((a and 0xFF) - (b and 0xFF))))

    companion object {
        val PARITY_RECIPES = listOf("builtin.standard", "builtin.vivid", "builtin.negative", "builtin.cine", "builtin.mono_hard")
        val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)

        fun deviceSummary(): String =
            "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}, ${if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE}"
    }
}

private const val NEWEST_DNG = "newest DNG in Pictures/Noira"
