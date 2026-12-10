package com.filmcraft.gpu

import android.opengl.GLES30
import com.filmcraft.engine.grain.GrainModel
import com.filmcraft.engine.pipeline.SpatialParams

/**
 * GLSL shared by the preview and the final-photo shaders. Both paths call the same `finish()`
 * function with the same uniforms, so sharpening, the colour LUT and grain are identical code.
 * The grain functions mirror [GrainModel] bit-for-bit (PCG hash, value noise, response curve).
 */
object ShaderLibrary {
    const val LUT_OFF = 0
    const val LUT_TRILINEAR = 1
    const val LUT_TETRAHEDRAL = 2

    val COMMON = """
        precision highp float;
        precision highp int;
        precision highp sampler3D;

        uniform sampler3D uLut;
        uniform float uLutSize;
        uniform int uLutMode;
        uniform float uSharp;
        uniform float uGrainAmp;
        uniform float uGrainCell;
        uniform float uGrainRough;
        uniform float uGrainChroma;
        uniform vec3 uGrainChar;
        uniform uint uSeed;
        uniform float uDither;

        float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

        vec3 lutTrilinear(vec3 c) {
            vec3 uvw = (clamp(c, 0.0, 1.0) * (uLutSize - 1.0) + 0.5) / uLutSize;
            return texture(uLut, uvw).rgb;
        }

        // Tetrahedral interpolation; mirrors Lut3D.sampleTetrahedral.
        vec3 lutTetrahedral(vec3 c) {
            float n = uLutSize - 1.0;
            vec3 f = clamp(c, 0.0, 1.0) * n;
            vec3 b = min(floor(f), vec3(n - 1.0));
            vec3 d = f - b;
            ivec3 i0 = ivec3(b);
            vec3 c000 = texelFetch(uLut, i0, 0).rgb;
            vec3 c111 = texelFetch(uLut, i0 + ivec3(1, 1, 1), 0).rgb;
            if (d.r >= d.g && d.g >= d.b) {
                vec3 c100 = texelFetch(uLut, i0 + ivec3(1, 0, 0), 0).rgb; vec3 c110 = texelFetch(uLut, i0 + ivec3(1, 1, 0), 0).rgb;
                return c000 + (c100 - c000) * d.r + (c110 - c100) * d.g + (c111 - c110) * d.b;
            } else if (d.r >= d.b && d.b >= d.g) {
                vec3 c100 = texelFetch(uLut, i0 + ivec3(1, 0, 0), 0).rgb; vec3 c101 = texelFetch(uLut, i0 + ivec3(1, 0, 1), 0).rgb;
                return c000 + (c100 - c000) * d.r + (c101 - c100) * d.b + (c111 - c101) * d.g;
            } else if (d.b >= d.r && d.r >= d.g) {
                vec3 c001 = texelFetch(uLut, i0 + ivec3(0, 0, 1), 0).rgb; vec3 c101 = texelFetch(uLut, i0 + ivec3(1, 0, 1), 0).rgb;
                return c000 + (c001 - c000) * d.b + (c101 - c001) * d.r + (c111 - c101) * d.g;
            } else if (d.g >= d.r && d.r >= d.b) {
                vec3 c010 = texelFetch(uLut, i0 + ivec3(0, 1, 0), 0).rgb; vec3 c110 = texelFetch(uLut, i0 + ivec3(1, 1, 0), 0).rgb;
                return c000 + (c010 - c000) * d.g + (c110 - c010) * d.r + (c111 - c110) * d.b;
            } else if (d.g >= d.b && d.b >= d.r) {
                vec3 c010 = texelFetch(uLut, i0 + ivec3(0, 1, 0), 0).rgb; vec3 c011 = texelFetch(uLut, i0 + ivec3(0, 1, 1), 0).rgb;
                return c000 + (c010 - c000) * d.g + (c011 - c010) * d.b + (c111 - c011) * d.r;
            }
            vec3 c001 = texelFetch(uLut, i0 + ivec3(0, 0, 1), 0).rgb; vec3 c011 = texelFetch(uLut, i0 + ivec3(0, 1, 1), 0).rgb;
            return c000 + (c001 - c000) * d.b + (c011 - c001) * d.g + (c111 - c011) * d.r;
        }

        // PCG hash (Jarzynski & Olano 2020); mirrors GrainModel.pcg.
        uint pcg(uint v) {
            uint state = v * 747796405u + 2891336453u;
            uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
            return (word >> 22u) ^ word;
        }

        float lattice(ivec2 p, uint seed, uint ch) {
            uint h = pcg(uint(p.x) + pcg(uint(p.y) + pcg(seed + ch * 0x9E3779B9u)));
            return float((h >> 8u) & 0xFFFFFFu) / 16777215.0 * 2.0 - 1.0;
        }

        float valueNoise(vec2 x, uint seed, uint ch) {
            vec2 i = floor(x);
            vec2 f = x - i;
            vec2 u = f * f * (3.0 - 2.0 * f);
            ivec2 ii = ivec2(i);
            float a = lattice(ii, seed, ch);
            float b = lattice(ii + ivec2(1, 0), seed, ch);
            float c = lattice(ii + ivec2(0, 1), seed, ch);
            float d = lattice(ii + ivec2(1, 1), seed, ch);
            return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
        }

        float grainNoise(vec2 px, uint ch) {
            float cell = max(uGrainCell, 1.0);
            float n1 = valueNoise(px / cell, uSeed, ch);
            float n2 = valueNoise(px / (cell * 0.5) + vec2(17.3, 41.7), uSeed, ch + 7u);
            float r = clamp(uGrainRough, 0.0, 1.0);
            float w1 = 1.0 - 0.5 * r;
            float w2 = 0.5 * r;
            return (n1 * w1 + n2 * w2) / (sqrt(w1 * w1 + w2 * w2) * 0.38);
        }

        float grainResponse(float y) {
            float shadow = 1.0 - smoothstep(0.05, 0.4, y);
            float high = smoothstep(0.6, 0.98, y);
            float mid = max(1.0 - shadow - high, 0.0);
            float base = uGrainChar.x * shadow + uGrainChar.y * mid + uGrainChar.z * high;
            return base * smoothstep(0.0, 0.04, y) * (1.0 - smoothstep(0.985, 1.0, y));
        }

        float ditherNoise(vec2 px) {
            uint h = pcg(uint(px.x) + pcg(uint(px.y) + 0x51ED270Bu));
            return float(h & 0xFFFFu) / 65535.0;
        }

        // Sharpen/soften (input space) -> colour LUT -> grain -> dither.
        vec3 finish(vec3 c, vec3 blur, vec2 px) {
            c = clamp(c + uSharp * (c - blur), 0.0, 1.0);
            vec3 o = c;
            if (uLutMode == 2) o = lutTetrahedral(c);
            else if (uLutMode == 1) o = lutTrilinear(c);
            if (uGrainAmp > 0.0) {
                float a = uGrainAmp * grainResponse(luma(o));
                o += a * grainNoise(px, 0u);
                if (uGrainChroma > 0.0) {
                    float ca = a * uGrainChroma * 0.6;
                    o.r += ca * grainNoise(px, 1u);
                    o.b += ca * grainNoise(px, 2u);
                }
            }
            o += (ditherNoise(px) - 0.5) * uDither / 255.0;
            return clamp(o, 0.0, 1.0);
        }
    """.trimIndent()

    /** Uniform locations of [COMMON] in one program. */
    class LookUniforms(program: Int) {
        private val lut = GLES30.glGetUniformLocation(program, "uLut")
        private val lutSize = GLES30.glGetUniformLocation(program, "uLutSize")
        private val lutMode = GLES30.glGetUniformLocation(program, "uLutMode")
        private val sharp = GLES30.glGetUniformLocation(program, "uSharp")
        private val grainAmp = GLES30.glGetUniformLocation(program, "uGrainAmp")
        private val grainCell = GLES30.glGetUniformLocation(program, "uGrainCell")
        private val grainRough = GLES30.glGetUniformLocation(program, "uGrainRough")
        private val grainChroma = GLES30.glGetUniformLocation(program, "uGrainChroma")
        private val grainChar = GLES30.glGetUniformLocation(program, "uGrainChar")
        private val seed = GLES30.glGetUniformLocation(program, "uSeed")
        private val dither = GLES30.glGetUniformLocation(program, "uDither")

        /**
         * @param imageShortSide short side in pixels of the image being rendered (grain scale).
         * @param lutUnit texture unit holding the 3D LUT.
         */
        fun set(
            spatial: SpatialParams, lutMode: Int, lutSizeValue: Int, lutUnit: Int, imageShortSide: Int,
            seedValue: Int, ditherLsb: Float, enableGrain: Boolean = true, enableSharpen: Boolean = true,
        ) {
            GLES30.glUniform1i(lut, lutUnit)
            GLES30.glUniform1f(lutSize, lutSizeValue.toFloat())
            GLES30.glUniform1i(this.lutMode, lutMode)
            GLES30.glUniform1f(sharp, if (enableSharpen) sharpAmount(spatial.sharpness) else 0f)
            val g = spatial.grain
            val cellPx = (g.size * imageShortSide / 1000.0)
            val amp = if (enableGrain && g.strength > 0) g.strength * GrainModel.MAX_SIGMA * GrainModel.downsampleAttenuation(cellPx) else 0.0
            GLES30.glUniform1f(grainAmp, amp.toFloat())
            GLES30.glUniform1f(grainCell, cellPx.toFloat())
            GLES30.glUniform1f(grainRough, g.roughness.toFloat())
            GLES30.glUniform1f(grainChroma, g.chroma.toFloat())
            GLES30.glUniform3f(grainChar, g.character.shadowWeight.toFloat(), g.character.midWeight.toFloat(), g.character.highlightWeight.toFloat())
            GLES30.glUniform1ui(seed, seedValue)
            GLES30.glUniform1f(dither, ditherLsb)
        }
    }

    /** sharpness -1..+1 -> unsharp amount (positive) or blend toward the blur (negative). */
    fun sharpAmount(sharpness: Double): Float = if (sharpness >= 0) (sharpness * 0.9).toFloat() else (sharpness * 0.8).toFloat()
}
