package com.filmcraft.engine.pipeline

import com.filmcraft.engine.film.HueAnchor
import com.filmcraft.engine.tone.ToneCurve

/**
 * The point-wise colour pipeline: an ordered list of [PixelStage]s compiled from [ColorParams].
 *
 * Order (justified in docs/ARCHITECTURE.md §6):
 *  1-2 input decode + primaries -> linear Rec.2020 working space
 *  3   white balance (Bradford + R/B shift)        – scene-linear, before any non-linearity
 *  4   exposure / DR gain                           – scene-linear
 *  5   film crosstalk matrix                        – scene-linear (dye-coupling analogue)
 *  6   monochrome conversion (mono profiles)        – before tone, like panchromatic film
 *  7   hue-specific rendering + skin protection    – scene-linear chroma, before tone compression
 *  8   tone curve (contrast, H/S, black, roll-off, DR) – scene -> display
 *  9-11 split tone, colour chrome, blue chrome, saturation – display-referred
 *  12-13 gamut map to output space + encode
 *
 * The pipeline is not thread-safe (stages keep scratch buffers); create one per thread.
 */
class ColorPipeline(val params: ColorParams) {
    val stages: List<PixelStage>

    init {
        val p = params
        val list = mutableListOf<PixelStage>()
        list += InputStage(p.inputEncoding, p.inputSpace)
        val wb = WhiteBalanceStage(p.whiteBalance)
        if (!wb.isIdentity) list += wb
        if (p.exposureEv != 0.0) list += ExposureStage(p.exposureEv)
        val mono = p.profile.monochrome
        if (mono != null) {
            list += MonochromeStage(mono.normalized())
        } else {
            list += CrosstalkStage(p.profile.crosstalk)
            val hasHue = HueAnchor.entries.any { p.combinedHue(it) != com.filmcraft.engine.film.HueAdjust.NEUTRAL }
            if (hasHue) list += HueStage(HueField({ p.combinedHue(it) }), p.skinProtection)
        }
        list += ToneStage(ToneCurve(p.tone), p.profile.hueFidelity)
        val toningA = if (mono != null) p.monoToning.a else 0.0
        val toningB = if (mono != null) p.monoToning.b else 0.0
        list += FinishingStage(
            highlightA = p.profile.highlightTint.a + toningA,
            highlightB = p.profile.highlightTint.b + toningB,
            shadowA = p.profile.shadowTint.a + toningA * 0.6,
            shadowB = p.profile.shadowTint.b + toningB * 0.6,
            colorChrome = p.colorChrome,
            blueChrome = p.blueChrome,
            saturation = if (mono != null) 1.0 else p.profile.saturation * p.saturation,
            skinProtection = p.skinProtection,
            monochrome = mono != null,
        )
        list += OutputStage(p.outputSpace)
        stages = list
    }

    /** Processes one encoded input pixel (values 0..1) into an encoded output pixel, in place. */
    fun process(px: DoubleArray) {
        for (s in stages) s.apply(px)
    }

    fun process(r: Double, g: Double, b: Double): DoubleArray = doubleArrayOf(r, g, b).also { process(it) }

    /** Returns a processed copy of [px]. */
    fun run(px: DoubleArray): DoubleArray = px.copyOf().also { process(it) }
}
