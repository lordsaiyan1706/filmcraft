package com.filmcraft.gpu

import com.filmcraft.engine.hdr.BurstMerge
import com.filmcraft.engine.hdr.LocalTone

/** GLSL for burst merging and local tone mapping; mirrors BurstMerge and LocalTone. */
internal object MergeShaders {
    private const val HEADER = "#version 300 es\nprecision highp float;\nprecision highp int;\n"

    /** acc = (ref, 1). */
    val INIT = HEADER + """
uniform sampler2D uRef;
out vec4 o;
void main() { o = vec4(texelFetch(uRef, ivec2(gl_FragCoord.xy), 0).rgb, 1.0); }
"""

    /** acc' = acc + w * alt(p + d(p)), with robustness weight from local luma agreement. */
    val ADD = HEADER + """
uniform sampler2D uRef;
uniform sampler2D uAlt;     // bilinear
uniform sampler2D uAcc;
uniform sampler2D uField;   // RG = displacement (px) at tile centres, bilinear
uniform ivec2 uSize;
uniform vec2 uTiles;
uniform float uTile;
uniform float uSigma;
out vec4 o;
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
vec3 alt(vec2 p) { return texture(uAlt, (p + 0.5) / vec2(uSize)).rgb; }
void main() {
    ivec2 ip = ivec2(gl_FragCoord.xy);
    vec2 p = vec2(ip);
    vec2 u = clamp((p + 0.5) / uTile - 0.5, vec2(0.0), uTiles - 1.0);
    vec2 d = texture(uField, (u + 0.5) / uTiles).rg;
    vec2 q = p + d;
    float refL = 0.0; float altL = 0.0;
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        refL += luma(texelFetch(uRef, clamp(ip + ivec2(i, j), ivec2(0), uSize - 1), 0).rgb);
        altL += luma(alt(q + vec2(float(i), float(j))));
    }
    refL /= 9.0; altL /= 9.0;
    float t = ${BurstMerge.K_T} * uSigma / 3.0 * 1.4142135623730951;
    float e = max(abs(altL - refL) - t, 0.0);
    float w = exp(-e * e / (2.0 * t * t));
    o = texelFetch(uAcc, ip, 0) + vec4(w * alt(q), w);
}
"""

    /** merged = acc.rgb / acc.a */
    val RESOLVE = HEADER + """
uniform sampler2D uAcc;
out vec4 o;
void main() { vec4 a = texelFetch(uAcc, ivec2(gl_FragCoord.xy), 0); o = vec4(a.rgb / max(a.a, 1e-6), 1.0); }
"""

    private const val LINEAR = """
float lin(float v) { return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4); }
float enc(float v) { return v <= 0.0031308 ? 12.92 * v : 1.055 * pow(v, 1.0 / 2.4) - 0.055; }
float lumLog(vec3 c) { float l = 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b); return log2(max(l, 1.0 / 4096.0)); }
"""

    /** Cell means of log2 luminance, packed as 16 bits in RG of an RGBA8 target (log2 in [-16, 2]). */
    val CELLS = HEADER + LINEAR + """
uniform sampler2D uImg;
uniform ivec2 uSize;
out vec4 o;
void main() {
    ivec2 c = ivec2(gl_FragCoord.xy);
    float s = 0.0; float n = 0.0;
    for (int j = 0; j < ${LocalTone.CELL}; j++) for (int i = 0; i < ${LocalTone.CELL}; i++) {
        ivec2 p = c * ${LocalTone.CELL} + ivec2(i, j);
        if (p.x < uSize.x && p.y < uSize.y) { s += lumLog(texelFetch(uImg, p, 0).rgb); n += 1.0; }
    }
    float v = clamp((s / max(n, 1.0) + 16.0) / 18.0, 0.0, 1.0) * 65535.0;
    float hi = floor(v / 256.0);
    o = vec4(hi / 255.0, (v - hi * 256.0) / 255.0, 0.0, 1.0);
}
"""

    /** Joint-bilateral upsampled gains applied in linear light. Grid texture RG = (base, gainEv). */
    val APPLY = HEADER + LINEAR + """
uniform sampler2D uImg;
uniform sampler2D uGrid;
uniform ivec2 uGridSize;
out vec4 o;
void main() {
    ivec2 ip = ivec2(gl_FragCoord.xy);
    vec3 c = texelFetch(uImg, ip, 0).rgb;
    float l = lumLog(c);
    vec2 uv = (vec2(ip) + 0.5) / ${LocalTone.CELL}.0 - 0.5;
    ivec2 cc = ivec2(floor(uv + 0.5));
    float sw = 0.0; float s = 0.0;
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        ivec2 q = clamp(cc + ivec2(i, j), ivec2(0), uGridSize - 1);
        vec2 dd = uv - vec2(q);
        float spatial = max(0.0, 1.5 - abs(dd.x)) * max(0.0, 1.5 - abs(dd.y));
        vec2 g = texelFetch(uGrid, q, 0).rg;
        float w = spatial * exp(-(l - g.x) * (l - g.x) / ${2 * LocalTone.UPSAMPLE_RANGE_SIGMA * LocalTone.UPSAMPLE_RANGE_SIGMA}) + 1e-6 * spatial;
        sw += w; s += w * g.y;
    }
    float gain = exp2(sw > 0.0 ? s / sw : 0.0);
    o = vec4(enc(clamp(lin(c.r) * gain, 0.0, 1.0)), enc(clamp(lin(c.g) * gain, 0.0, 1.0)), enc(clamp(lin(c.b) * gain, 0.0, 1.0)), 1.0);
}
"""

    // ------------------------------------------------------------------ RAW (Bayer quad) merge

    /** R16UI mosaic -> RGBA16F quads (one 2x2 CFA tile per texel), black-subtracted, /range. */
    val QUAD_PACK = "#version 300 es\nprecision highp float;\nprecision highp int;\nprecision highp usampler2D;\n" + """
uniform usampler2D uRaw;
uniform vec4 uBlack;
uniform float uWhite;
out vec4 o;
void main() {
    ivec2 q = ivec2(gl_FragCoord.xy) * 2;
    vec4 v = vec4(
        float(texelFetch(uRaw, q, 0).r), float(texelFetch(uRaw, q + ivec2(1, 0), 0).r),
        float(texelFetch(uRaw, q + ivec2(0, 1), 0).r), float(texelFetch(uRaw, q + ivec2(1, 1), 0).r));
    o = (v - uBlack) / (vec4(uWhite) - uBlack);
}
"""

    /** acc = ref, weight = 1 (two render targets). */
    val QUAD_INIT = HEADER + """
uniform sampler2D uRef;
layout(location = 0) out vec4 acc;
layout(location = 1) out vec4 wsum;
void main() { acc = texelFetch(uRef, ivec2(gl_FragCoord.xy), 0); wsum = vec4(1.0); }
"""

    /** Same robust weighting as ADD, with luma = mean of the 4 CFA samples. */
    val QUAD_ADD = HEADER + """
uniform sampler2D uRef;
uniform sampler2D uAlt;     // bilinear in quad space (keeps CFA planes separate)
uniform sampler2D uAcc;
uniform sampler2D uW;
uniform sampler2D uField;
uniform ivec2 uSize;
uniform vec2 uTiles;
uniform float uTile;
uniform float uSigma;
layout(location = 0) out vec4 acc;
layout(location = 1) out vec4 wsum;
float luma(vec4 c) { return dot(c, vec4(0.25)); }
vec4 alt(vec2 p) { return texture(uAlt, (p + 0.5) / vec2(uSize)); }
void main() {
    ivec2 ip = ivec2(gl_FragCoord.xy);
    vec2 p = vec2(ip);
    vec2 u = clamp((p + 0.5) / uTile - 0.5, vec2(0.0), uTiles - 1.0);
    vec2 d = texture(uField, (u + 0.5) / uTiles).rg;
    vec2 q = p + d;
    float refL = 0.0; float altL = 0.0;
    for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
        refL += luma(texelFetch(uRef, clamp(ip + ivec2(i, j), ivec2(0), uSize - 1), 0));
        altL += luma(alt(q + vec2(float(i), float(j))));
    }
    refL /= 9.0; altL /= 9.0;
    float t = ${BurstMerge.K_T} * uSigma / 3.0 * 1.4142135623730951;
    float e = max(abs(altL - refL) - t, 0.0);
    float w = exp(-e * e / (2.0 * t * t));
    acc = texelFetch(uAcc, ip, 0) + w * alt(q);
    wsum = texelFetch(uW, ip, 0) + vec4(w);
}
"""

    val QUAD_RESOLVE = HEADER + """
uniform sampler2D uAcc;
uniform sampler2D uW;
out vec4 o;
void main() { ivec2 ip = ivec2(gl_FragCoord.xy); o = texelFetch(uAcc, ip, 0) / max(texelFetch(uW, ip, 0).r, 1e-6); }
"""

    /** Quads -> full-resolution normalised mosaic (R16F) with lens shading and white balance. */
    val QUAD_UNPACK = HEADER + """
uniform sampler2D uQuad;
uniform ivec2 uSize;
uniform ivec4 uCfa;
uniform sampler2D uLsc;
uniform vec2 uLscSize;
uniform vec4 uWb;
out vec4 o;
int gainIdx(ivec2 p) { int c = uCfa[(p.y & 1) * 2 + (p.x & 1)]; if (c == 0) return 0; if (c == 2) return 3; return (p.y & 1) == 0 ? 1 : 2; }
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 qv = texelFetch(uQuad, p / 2, 0);
    float v = qv[(p.y & 1) * 2 + (p.x & 1)];
    vec2 uv = ((vec2(p) / vec2(max(uSize - 1, ivec2(1)))) * (uLscSize - 1.0) + 0.5) / uLscSize;
    int gi = gainIdx(p);
    o = vec4(v * texture(uLsc, uv)[gi] * uWb[gi], 0.0, 0.0, 1.0);
}
"""
}
