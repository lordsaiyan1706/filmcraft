package com.filmcraft.gpu

import com.filmcraft.engine.raw.BaseCurve
import com.filmcraft.engine.raw.RawDevelop

/**
 * GLSL for RAW development. Each pass mirrors a step of [RawDevelop] (the double-precision
 * reference); constants are taken from it so the two cannot drift apart silently.
 */
internal object RawShaders {
    private const val HEADER = """#version 300 es
precision highp float;
precision highp int;
precision highp usampler2D;
"""

    private const val CFA = """
uniform ivec2 uSize;
uniform ivec4 uCfa;          // colour (0 R, 1 G, 2 B) per 2x2 position
uniform sampler2D uLsc;      // [R, G_even, G_odd, B] gains, RGBA16F, bilinear
uniform vec2 uLscSize;
int chanAt(ivec2 p) { return uCfa[(p.y & 1) * 2 + (p.x & 1)]; }
int gainIdx(ivec2 p) { int c = chanAt(p); if (c == 0) return 0; if (c == 2) return 3; return (p.y & 1) == 0 ? 1 : 2; }
vec4 lscAt(ivec2 p) {
    vec2 uv = ((vec2(p) / vec2(max(uSize - 1, ivec2(1)))) * (uLscSize - 1.0) + 0.5) / uLscSize;
    return texture(uLsc, uv);
}
"""

    /** Pass 1: black/white levels, lens shading and white balance on the mosaic. Output R16F. */
    val NORMALIZE = HEADER + CFA + """
uniform usampler2D uRaw;
uniform vec4 uBlack;
uniform float uWhite;
uniform vec4 uWb;
out vec4 o;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    float raw = float(texelFetch(uRaw, p, 0).r);
    float b = uBlack[(p.y & 1) * 2 + (p.x & 1)];
    int gi = gainIdx(p);
    float v = (raw - b) / (uWhite - b) * lscAt(p)[gi] * uWb[gi];
    o = vec4(v, 0.0, 0.0, 1.0);
}
"""

    /** Pass 2: Malvar-He-Cutler demosaic, highlight clamp, colour matrix. Output RGBA16F linear sRGB. */
    val DEMOSAIC = HEADER + CFA + """
uniform sampler2D uN;
uniform float uMinWb;
uniform mat3 uCcm;
out vec4 o;
float px(int x, int y) { return texelFetch(uN, clamp(ivec2(x, y), ivec2(0), uSize - 1), 0).r; }
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    int x = p.x; int y = p.y;
    int c = chanAt(p);
    float center = px(x, y);
    float cross1 = px(x - 1, y) + px(x + 1, y) + px(x, y - 1) + px(x, y + 1);
    float cross2 = px(x - 2, y) + px(x + 2, y) + px(x, y - 2) + px(x, y + 2);
    float diag1 = px(x - 1, y - 1) + px(x + 1, y - 1) + px(x - 1, y + 1) + px(x + 1, y + 1);
    float h1 = px(x - 1, y) + px(x + 1, y);
    float v1 = px(x, y - 1) + px(x, y + 1);
    float h2 = px(x - 2, y) + px(x + 2, y);
    float v2 = px(x, y - 2) + px(x, y + 2);
    vec3 rgb;
    if (c == 1) {
        float alongRow = (5.0 * center - diag1 - h2 + 0.5 * v2 + 4.0 * h1) / 8.0;
        float alongCol = (5.0 * center - diag1 - v2 + 0.5 * h2 + 4.0 * v1) / 8.0;
        if (chanAt(ivec2(x + 1, y)) == 0) rgb = vec3(alongRow, center, alongCol);
        else rgb = vec3(alongCol, center, alongRow);
    } else {
        float g = (4.0 * center + 2.0 * cross1 - cross2) / 8.0;
        float other = (6.0 * center + 2.0 * diag1 - 1.5 * cross2) / 8.0;
        rgb = c == 0 ? vec3(center, g, other) : vec3(other, g, center);
    }
    vec4 l = lscAt(p);
    float clipLevel = uMinWb * min(min(l.r, l.g), min(l.b, l.a));
    rgb = min(rgb, vec3(clipLevel));
    o = vec4(uCcm * rgb, 1.0);
}
"""

    /** Pass 3: joint-bilateral luma (5x5) and chroma (7x7 taps, stride 2) noise reduction. */
    val DENOISE = HEADER + """
uniform sampler2D uLin;
uniform ivec2 uSize;
uniform float uS;
uniform float uO;
uniform float uLuma;
uniform float uChroma;
out vec4 o;
vec3 at(int x, int y) { return texelFetch(uLin, clamp(ivec2(x, y), ivec2(0), uSize - 1), 0).rgb; }
float lum(vec3 c) { return (c.r + 2.0 * c.g + c.b) * 0.25; }
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 cp = at(p.x, p.y);
    float yp = lum(cp);
    float sigma = sqrt(max(uS * max(yp, 0.0) + uO, 1e-12));
    float yOut = yp;
    if (uLuma > 0.0) {
        float rs = ${RawDevelop.LUMA_RANGE_K} * uLuma * sigma;
        float inv2rs = 1.0 / (2.0 * rs * rs);
        float sw = 0.0; float sy = 0.0;
        for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
            float q = lum(at(p.x + dx, p.y + dy));
            float w = exp(-float(dx * dx + dy * dy) / ${2.0 * RawDevelop.LUMA_SPATIAL_SIGMA * RawDevelop.LUMA_SPATIAL_SIGMA}) * exp(-(q - yp) * (q - yp) * inv2rs);
            sw += w; sy += w * q;
        }
        yOut = sy / sw;
    }
    float cr = cp.r - cp.g; float cb = cp.b - cp.g;
    if (uChroma > 0.0) {
        float rs = ${RawDevelop.CHROMA_RANGE_K} * uChroma * sigma;
        float inv2rs = 1.0 / (2.0 * rs * rs);
        float sw = 0.0; float sr = 0.0; float sb = 0.0;
        for (int j = -3; j <= 3; j++) for (int i = -3; i <= 3; i++) {
            int dx = 2 * i; int dy = 2 * j;
            vec3 cq = at(p.x + dx, p.y + dy);
            float q = lum(cq);
            float w = exp(-float(dx * dx + dy * dy) / ${2.0 * RawDevelop.CHROMA_SPATIAL_SIGMA * RawDevelop.CHROMA_SPATIAL_SIGMA}) * exp(-(q - yp) * (q - yp) * inv2rs);
            sw += w; sr += w * (cq.r - cq.g); sb += w * (cq.b - cq.g);
        }
        cr = sr / sw; cb = sb / sw;
    }
    float g = yOut - (cr + cb) * 0.25;
    o = vec4(cr + g, g, cb + g, 1.0);
}
"""

    /** Pass 4: exposure gain, filmic base curve, sRGB encoding -> display-referred image. */
    val CURVE = HEADER + """
uniform sampler2D uLin;
uniform float uGain;
out vec4 o;
float f(float x) { return x <= 0.0 ? 0.0 : (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14); }
vec3 fv(vec3 c) { return vec3(f(c.r), f(c.g), f(c.b)); }
float enc(float v) { return v <= 0.0031308 ? 12.92 * v : 1.055 * pow(v, 1.0 / 2.4) - 0.055; }
void main() {
    vec3 c = texelFetch(uLin, ivec2(gl_FragCoord.xy), 0).rgb * uGain;
    float m = max(c.r, max(c.g, c.b));
    vec3 t = vec3(0.0);
    if (m > 1e-9) t = (1.0 - ${BaseCurve.PER_CHANNEL}) * c * (f(m) / m) + ${BaseCurve.PER_CHANNEL} * fv(c);
    t = clamp(t, 0.0, 1.0);
    o = vec4(enc(t.r), enc(t.g), enc(t.b), 1.0);
}
"""
}
