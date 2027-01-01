#include "renderer.h"

#include "papers.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "fill.h"

namespace cappuccino {
namespace {

constexpr size_t kHistoryBudgetBytes = 512 * 1024 * 1024;
constexpr int kGpuHistoryPixels = 1024 * 1024;
constexpr int kCarrySize = 128;
constexpr float kTint[4] = {0.17f, 0.07f, 0.04f, 0.3f};
constexpr float kPaper[3] = {1.0f, 1.0f, 1.0f};
constexpr float kBackground[3] = {0.16f, 0.15f, 0.15f};
constexpr int kStampFloats = 8;  // x, y, local x, local y, alpha, shade, hue, and pressure per vertex.
constexpr int kLiquifyCells = 256;  // Grid cells along the canvas's longer side.
constexpr int kIsometricGuide = 4;
constexpr int kViewsGuide = 5;
constexpr int kFramesGuide = 6;
constexpr int kHideUnit = 4;
constexpr int kClipHideUnit = 5;
// Holds what's already drawn under a layer whose blend reads it.
constexpr int kDestUnit = 6;
constexpr int kCurvesUnit = 7;  // The Curves filter's lookup table.
constexpr int kCloneUnit = 8;   // The layer as it was before a clone stroke.
constexpr int kCarryUnit = 9;   // The paint a wet brush has picked up.
constexpr int kPaperUnit = 10;      // The paper heights, one kind of paper in each channel.
constexpr int kPaperMoreUnit = 11;  // Four more kinds of paper.

constexpr char kStampVertex[] = R"(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aLocal;
layout(location = 2) in float aAlpha;
layout(location = 3) in float aShade;
layout(location = 4) in float aHue;
layout(location = 5) in float aPressure;
uniform mat4 uMatrix;
out vec2 vLocal;
out vec2 vCanvas;
out float vPressure;
out float vAlpha;
out float vShade;
out float vHue;
void main() {
    vLocal = aLocal;
    vAlpha = aAlpha;
    vShade = aShade;
    vHue = aHue;
    vPressure = aPressure;
    vCanvas = aPosition;
    gl_Position = uMatrix * vec4(aPosition, 0.0, 1.0);
})";

constexpr char kStampFragment[] = R"(#version 300 es
precision highp float;
in vec2 vLocal;
in float vAlpha;
in float vShade;
in float vHue;
in vec2 vCanvas;
in float vPressure;
uniform vec3 uColor;
uniform float uHardness;
uniform float uGrain;
uniform sampler2D uMask;
uniform float uUseMask;
uniform sampler2D uTip;
uniform float uUseTip;
uniform float uSpacing;
// Clone paints what was on the layer at an offset, before this stroke, instead of a color.
uniform sampler2D uClone;
uniform float uUseClone;
uniform vec2 uCloneOffset;
uniform vec2 uCloneSize;
// A wet brush mixes its color with the paint it has picked up, uWet of the way at most.
uniform float uWet;
uniform sampler2D uCarry;
uniform vec3 uCarryPlace;  // The stamp's middle, and how far the picked up paint reaches.
// Paper: which kind, and how much of its grain shows. Pressing harder fills the valleys.
uniform sampler2D uPaper;
uniform vec4 uPaperKind;
uniform float uPaperDepth;
out vec4 fragColor;
uniform sampler2D uPaperMore;
uniform float uPaperSet;    // 1 for the papers in uPaperMore.
uniform float uPaperScale;  // How big the grain is, where 1 is the paper's own size.
uniform float uRough;       // How far the edge breaks up, from 0, clean, to 1.
uniform float uRoughSize;   // How many pixels the edge's unevenness repeats over.
vec4 sheet(vec2 at, float more) { return more > 0.5 ? texture(uPaperMore, at) : texture(uPaper, at); }
// The tooth a brush catches on, from 0 to 1. Two parts of the tile take turns, slightly bent, over
// a sheet that runs a little higher in some places, so the paper doesn't visibly repeat.
float tooth(vec4 kind, float more, float size, float fine) {
    vec2 at = vCanvas / size;
    float across = sin(at.x * 1.9 + 1.7 * sin(at.y * 1.3)), down = sin(at.y * 2.3 + 1.4 * sin(at.x * 1.1 + 2.0));
    float turn = smoothstep(-0.25, 0.25, sin(at.x * 3.7 + down * 1.5) + sin(at.y * 3.1 + across * 1.5));
    at += 0.03 * vec2(down, across);
    // Moved by a whole number of threads, so canvas stays woven where the parts meet.
    float height = dot(mix(sheet(at, more), sheet(at + vec2(0.375, 0.625), more), turn), kind);
    height += across * down * 0.07;
    return height + (texture(uPaper, vCanvas.yx / 512.0).r - 0.5) * fine;
}
// Pigments: a color becomes how much it reflects in eight bands of light, the bands mix as paint
// does (Kubelka-Munk), and the result turns back into a color. Same numbers as Pigment.kt.
void toBands(vec3 c, out vec4 low, out vec4 high) {
    const vec4 cyanLow = vec4(0.944, 0.965, 1.0, 1.0), cyanHigh = vec4(1.0, 0.605, 0.019, 0.012);
    const vec4 magentaLow = vec4(1.0, 1.0, 0.743, 0.012), magentaHigh = vec4(0.012, 0.418, 0.982, 1.0);
    const vec4 yellowLow = vec4(0.012, 0.012, 0.281, 0.894), yellowHigh = vec4(1.0, 1.0, 0.956, 0.943);
    const vec4 redLow = vec4(0.053, 0.031, 0.012, 0.012), redHigh = vec4(0.012, 0.377, 1.0, 1.0);
    const vec4 greenLow = vec4(0.012, 0.012, 0.234, 1.0), greenHigh = vec4(1.0, 0.566, 0.03, 0.012);
    const vec4 blueLow = vec4(1.0, 1.0, 0.699, 0.092), blueHigh = vec4(0.012, 0.012, 0.028, 0.036);
    float least = min(c.r, min(c.g, c.b));
    vec3 rest = c - least;
    // What two channels share is cyan, magenta, or yellow; what's left over is red, green, or blue.
    float c2 = min(rest.g, rest.b), m2 = min(rest.r, rest.b), y2 = min(rest.r, rest.g);
    vec3 pure = rest - vec3(m2 + y2, c2 + y2, c2 + m2);
    low = least + c2 * cyanLow + m2 * magentaLow + y2 * yellowLow + pure.r * redLow + pure.g * greenLow + pure.b * blueLow;
    high = least + c2 * cyanHigh + m2 * magentaHigh + y2 * yellowHigh + pure.r * redHigh + pure.g * greenHigh + pure.b * blueHigh;
    low = clamp(low, 0.004, 1.0);
    high = clamp(high, 0.004, 1.0);
}
vec3 fromBands(vec4 low, vec4 high) {
    return vec3(
        dot(low, vec4(0.0191, 0.0573, -0.1138, -0.2797)) + dot(high, vec4(-0.0253, 0.5604, 0.6472, 0.1348)),
        dot(low, vec4(-0.0161, -0.0672, 0.08, 0.3797)) + dot(high, vec4(0.4739, 0.1889, -0.0289, -0.0103)),
        dot(low, vec4(0.1153, 0.6345, 0.3413, 0.0085)) + dot(high, vec4(-0.0539, -0.0347, -0.0096, -0.0015)));
}
vec4 absorb(vec4 r) { return (1.0 - r) * (1.0 - r) / (2.0 * r); }
vec4 reflectBack(vec4 k) { return 1.0 + k - sqrt(k * k + 2.0 * k); }
vec3 mixPigment(vec3 from, vec3 to, float t) {
    vec3 a = pow(from, vec3(2.2)), b = pow(to, vec3(2.2));
    const vec3 weights = vec3(0.2126, 0.7152, 0.0722);
    // Unlike a single mix in Pigment.kt, stamps mix again and again, so the amounts stay as they are.
    float wa = (1.0 - t) * sqrt(max(dot(a, weights), 0.01));
    float wb = t * sqrt(max(dot(b, weights), 0.01));
    float share = wb / max(wa + wb, 1e-6);
    vec4 aLow, aHigh, bLow, bHigh;
    toBands(a, aLow, aHigh);
    toBands(b, bLow, bHigh);
    vec3 mixed = fromBands(reflectBack(mix(absorb(aLow), absorb(bLow), share)), reflectBack(mix(absorb(aHigh), absorb(bHigh), share)));
    // The bands can't hold every screen color exactly, so what each one lost is put back.
    mixed += mix(a - fromBands(aLow, aHigh), b - fromBands(bLow, bHigh), share);
    return pow(clamp(mixed, 0.0, 1.0), vec3(1.0 / 2.2));
}
void main() {
    vec2 local = vLocal;
    if (uRough > 0.0) {
        // The paper decides where the brush falls short, so stamps that overlap agree on one torn
        // edge instead of smoothing it out.
        float bite = texture(uPaper, vCanvas / uRoughSize).a * 0.8 + texture(uPaper, vCanvas.yx * 3.1 / uRoughSize).a * 0.2;
        local *= 1.0 + uRough * (0.3 + 0.9 * uRough) * bite * bite * 1.3;
    }
    float distance = length(local);
    float edge = max(fwidth(length(vLocal)), 0.001);
    float coverage = 1.0 - smoothstep(min(uHardness, 1.0 - edge), 1.0, distance);
    float grain = 1.0;
    if (uGrain > 0.0) {
        // Stamps build up, so the slope is gentle to keep tones between bare paper and full color.
        float height = tooth(vec4(0.72, 0.28, 0.0, 0.0), 0.0, 512.0, 0.0) + (vPressure - 0.5) * 0.18;
        grain = mix(1.0, pow(smoothstep(0.2, 0.84, height), 1.6), uGrain);
    }
    float alpha = vAlpha * coverage * grain;
    if (uUseTip > 0.5) {
        alpha = vAlpha * grain * texture(uTip, local * 0.42 + 0.5).r * step(distance, 1.2);
    }
    if (uPaperDepth > 0.0) {
        float height = tooth(uPaperKind, uPaperSet, 768.0 * uPaperScale, 0.3);
        float filled = mix(1.2, 0.12 + 0.95 * vPressure, uPaperDepth);
        float caught = smoothstep(height - 0.13, height + 0.13, filled);
        // Overlapping stamps would fill the valleys, so each one lays only its share there.
        alpha *= caught >= 0.999 ? 1.0 : 1.0 - pow(1.0 - caught, clamp(uSpacing * 3.0, 0.05, 1.0));
    }
    if (uUseMask > 0.5) {
        // About 1 / uSpacing stamps overlap each spot, so each one takes a share that adds up to
        // the selection's strength there instead of building up to solid paint.
        float selected = texelFetch(uMask, ivec2(gl_FragCoord.xy), 0).r;
        alpha *= selected >= 1.0 ? 1.0 : 1.0 - pow(1.0 - selected, uSpacing);
    }
    vec3 base = uColor;
    if (vHue != 0.0) {
        // Turns the color around the gray axis, which keeps its lightness close.
        const vec3 gray = vec3(0.57735);
        float turn = vHue * 6.2831853;
        base = clamp(base * cos(turn) + cross(gray, base) * sin(turn) + gray * dot(gray, base) * (1.0 - cos(turn)), 0.0, 1.0);
    }
    vec3 color = vShade < 1.0 ? base * vShade : mix(base, vec3(1.0), vShade - 1.0);
    if (uWet > 0.0) {
        vec4 carried = texture(uCarry, (vCanvas - uCarryPlace.xy) / uCarryPlace.z * 0.5 + 0.5);
        // How much paint is left after a whole brush width, shared among the stamps that cross it.
        float kept = pow(uWet, max(uSpacing * 2.0, 0.02));
        if (carried.a > 0.02) color = mixPigment(color, clamp(carried.rgb / carried.a, 0.0, 1.0), kept * carried.a);
    }
    fragColor = vec4(color * alpha, alpha);
    if (uUseClone > 0.5) fragColor = texture(uClone, (gl_FragCoord.xy + uCloneOffset) / uCloneSize) * alpha;
})";

constexpr char kSmudgeFragment[] = R"(#version 300 es
precision highp float;
in vec2 vLocal;
in float vAlpha;
uniform sampler2D uCarry;
uniform float uErase;
uniform sampler2D uMask;
uniform float uUseMask;
// Smudging with a brush's tip drags paint in that tip's shape.
uniform sampler2D uTip;
uniform float uUseTip;
out vec4 fragColor;
void main() {
    float coverage = 1.0 - smoothstep(0.35, 1.0, length(vLocal));
    if (uUseTip > 0.5) coverage = texture(uTip, vLocal * 0.42 + 0.5).r * step(length(vLocal), 1.2);
    float amount = vAlpha * coverage;
    if (uUseMask > 0.5) amount *= texelFetch(uMask, ivec2(gl_FragCoord.xy), 0).r;
    if (uErase > 0.5) {
        fragColor = vec4(0.0, 0.0, 0.0, amount);
    } else {
        fragColor = texture(uCarry, vLocal * 0.5 + 0.5) * amount;
    }
})";

constexpr char kGradientVertex[] = R"(#version 300 es
uniform mat4 uMatrix;
uniform vec2 uSize;
out vec2 vPosition;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1));
    vPosition = corner * uSize;
    gl_Position = uMatrix * vec4(vPosition, 0.0, 1.0);
})";

constexpr char kGradientFragment[] = R"(#version 300 es
precision highp float;
in vec2 vPosition;
uniform vec4 uPoints;
uniform vec3 uColor;
uniform sampler2D uMask;
uniform float uUseMask;
out vec4 fragColor;
void main() {
    vec2 axis = uPoints.zw - uPoints.xy;
    float t = clamp(dot(vPosition - uPoints.xy, axis) / max(dot(axis, axis), 1.0), 0.0, 1.0);
    float alpha = 1.0 - t;
    if (uUseMask > 0.5) alpha *= texelFetch(uMask, ivec2(vPosition), 0).r;
    fragColor = vec4(uColor * alpha, alpha);
})";

constexpr char kAdjustFragment[] = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTexture;
uniform sampler2D uMask;
uniform float uUseMask;
uniform sampler2D uHide;
uniform float uUseHide;
uniform vec3 uValues;
uniform vec3 uCurve;
out vec4 fragColor;
vec3 toHsv(vec3 c) {
    vec4 k = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, k.wz), vec4(c.gb, k.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + 0.0001)), d / (q.x + 0.0001), q.x);
}
vec3 toRgb(vec3 c) {
    vec3 p = abs(fract(c.xxx + vec3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
    return c.z * mix(vec3(1.0), clamp(p - 1.0, 0.0, 1.0), c.y);
}
float curve(float v) {
    v += uCurve.x * (1.0 - v) * (1.0 - v);
    v += uCurve.y * 4.0 * v * (1.0 - v) * 0.5;
    v += uCurve.z * v * v;
    return clamp(v, 0.0, 1.0);
}
void main() {
    vec4 source = texture(uTexture, vUv);
    if (source.a <= 0.0) {
        fragColor = source;
        return;
    }
    vec3 hsv = toHsv(source.rgb / source.a);
    hsv.x = fract(hsv.x + uValues.x);
    hsv.y = clamp(hsv.y * uValues.y, 0.0, 1.0);
    hsv.z = clamp(hsv.z + uValues.z, 0.0, 1.0);
    vec3 rgb = toRgb(hsv);
    rgb = vec3(curve(rgb.r), curve(rgb.g), curve(rgb.b));
    vec4 result = vec4(rgb * source.a, source.a);
    float amount = 1.0;
    if (uUseMask > 0.5) amount = texelFetch(uMask, ivec2(gl_FragCoord.xy), 0).r;
    fragColor = mix(source, result, amount) * (1.0 - uUseHide * texture(uHide, vUv).a);
})";

// Kinds: 1 blur, 2 motion blur, 3 sharpen, 4 noise, 5 gradient map, 6 levels, 7 depth fade, 8 light,
// 9 curves, 10 color balance, 11 recolor, 12 bloom, 13 halftone, 14 chromatic, 15 glitch, 16 zoom,
// 17 lamp, 18 rim light, 19 light rays, 20 cast shadow, 21 time of day, 22 paper, 23 impasto,
// 24 watercolor, 25 hue and saturation.
constexpr char kEffectFragment[] = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTexture;
uniform sampler2D uMask;
uniform float uUseMask;
uniform sampler2D uHide;
uniform float uUseHide;
uniform vec2 uSize;
uniform int uKind;
uniform vec4 uValues;
uniform vec4 uMore;  // The fifth slider on.
uniform sampler2D uPaper;
uniform vec3 uColor;
// Curves: red, green, and blue each map one channel; alpha maps all three first.
uniform sampler2D uCurves;
// 0 filters the layer. The rest are for an adjustment layer: 1 recolors what's drawn under it, 2 the
// layer it merges into, and 3 gives the recolored picture as paint. uHide is then its own pixels.
uniform int uStage;
uniform float uOpacity;
uniform sampler2D uDest;
uniform vec2 uDestOrigin;
uniform sampler2D uClip;
uniform float uUseClip;
uniform sampler2D uClipHide;
uniform float uUseClipHide;
out vec4 fragColor;
const int kSamples = 48;
float curve(sampler2D table, float value, int channel) {
    vec4 entry = texture(table, vec2((clamp(value, 0.0, 1.0) * 255.0 + 0.5) / 256.0, 0.5));
    return channel == 0 ? entry.r : channel == 1 ? entry.g : channel == 2 ? entry.b : entry.a;
}
vec4 blur(float radius) {
    vec2 texel = radius / uSize;
    vec4 total = texture(uTexture, vUv);
    float weight = 1.0;
    for (int i = 1; i < kSamples; ++i) {
        float share = sqrt(float(i) / float(kSamples));
        float turn = float(i) * 2.39996;
        float amount = exp(-3.0 * share * share);
        total += texture(uTexture, vUv + vec2(cos(turn), sin(turn)) * share * texel) * amount;
        weight += amount;
    }
    return total / weight;
}
vec4 motion(float reach, float angle) {
    vec2 stride = vec2(cos(angle), sin(angle)) * reach / uSize / float(kSamples);
    vec4 total = vec4(0.0);
    for (int i = 0; i < kSamples; ++i) {
        total += texture(uTexture, vUv + stride * (float(i) - float(kSamples) / 2.0));
    }
    return total / float(kSamples);
}
float noise(vec2 cell) {
    return fract(sin(dot(cell, vec2(12.9898, 78.233))) * 43758.5453);
}
// Shades the layer's shapes as if they were puffed up into soft reliefs. Values: how far in from
// the edge the roundness reaches, in pixels; the light's height in radians; strength; and where
// the light comes from on screen, in radians: 0 from the right, a quarter turn from the top.
// uColor.y at 1 gives only the shading, for a layer of its own.
vec3 puffed(float radius) {
    vec2 texel = max(radius, 1.0) / uSize;
    vec2 inward = vec2(0.0);
    for (int i = 1; i < kSamples; ++i) {
        float share = sqrt(float(i) / float(kSamples));
        float turn = float(i) * 2.39996;
        vec2 way = vec2(cos(turn), sin(turn));
        inward += way * share * texture(uTexture, vUv + way * share * texel).a;
    }
    inward *= 3.0 / float(kSamples);
    // The surface leans away from the inside, most at the edges, flat in the middle.
    return normalize(vec3(-inward.x * 2.2, -inward.y * 2.2, 1.0));
}
vec4 light(vec4 source) {
    if (source.a <= 0.0) return source;
    vec3 normal = puffed(uValues.x);
    // Layer rows run from the top of the canvas, so up on screen is down in the texture.
    vec2 from = vec2(cos(uValues.w), -sin(uValues.w));
    vec3 toward = vec3(from * cos(uValues.y), sin(uValues.y));
    float lit = max(dot(normal, toward), 0.0);
    vec3 warm = vec3(0.78, 0.74, 0.66);
    vec3 cool = vec3(0.34, 0.36, 0.44);
    vec3 shade = lit > 0.5 ? mix(vec3(0.5), warm, (lit - 0.5) * 2.0) : mix(cool, vec3(0.5), lit * 2.0);
    shade = mix(vec3(0.5), shade, uValues.z);
    if (uColor.y > 0.5) return vec4(shade * source.a, source.a);
    // As the Soft light blend composites it, so the preview matches the layer it becomes.
    return vec4(clamp(2.0 * source.rgb / source.a * shade, 0.0, 1.0) * source.a, source.a);
}
float luma(vec3 color) {
    return dot(color, vec3(0.2126, 0.7152, 0.0722));
}
// Bloom: the bright parts, blurred, added back on top. Values: radius in pixels, the brightness
// it starts from, and strength.
vec4 bloom(vec4 source) {
    vec4 soft = blur(uValues.x);
    vec3 glow = max(soft.rgb - vec3(uValues.y) * soft.a, 0.0) / max(1.0 - uValues.y, 0.05) * uValues.z;
    float alpha = clamp(max(source.a, max(glow.r, max(glow.g, glow.b))), 0.0, 1.0);
    return vec4(min(source.rgb + glow, vec3(alpha)), alpha);
}
// Halftone: tone becomes printed dots. Values: dot spacing in pixels, the screen's angle, and how
// much of the layer's own color the dots keep, from black ink to full color.
float dots(vec2 at, float angle, float cell, float ink) {
    mat2 turn = mat2(cos(angle), -sin(angle), sin(angle), cos(angle));
    vec2 local = turn * at / cell;
    vec2 center = (floor(local) + 0.5);
    float radius = sqrt(clamp(ink, 0.0, 1.0)) * 0.72;
    float distance = length(local - center);
    float edge = max(fwidth(distance), 0.01);
    return 1.0 - smoothstep(radius - edge, radius + edge, distance);
}
vec4 halftone(vec4 source) {
    if (source.a <= 0.0) return source;
    float cell = max(uValues.x, 2.0);
    vec2 at = vUv * uSize;
    vec3 color = source.rgb / source.a;
    vec3 inked = vec3(1.0 - dots(at, uValues.y, cell, 1.0 - luma(color)));
    vec3 cmy = vec3(
        1.0 - dots(at, uValues.y + 0.262, cell, 1.0 - color.r),
        1.0 - dots(at, uValues.y + 1.309, cell, 1.0 - color.g),
        1.0 - dots(at, uValues.y, cell, 1.0 - color.b));
    return vec4(mix(inked, cmy, uValues.z) * source.a, source.a);
}
// Chromatic aberration: red slips outward from the middle and blue inward, as a cheap lens does.
// Values: how far, in pixels, at the edge, and how the shift grows toward the edge.
vec4 chromatic() {
    vec2 out_ = (vUv - 0.5);
    float reach = pow(clamp(length(out_) * 2.0, 0.0, 1.0), uValues.y) * uValues.x;
    vec2 step_ = normalize(out_ + 1e-6) * reach / uSize;
    vec4 red = texture(uTexture, vUv - step_);
    vec4 green = texture(uTexture, vUv);
    vec4 blue = texture(uTexture, vUv + step_);
    float alpha = max(red.a, max(green.a, blue.a));
    return vec4(red.r, green.g, blue.b, alpha);
}
// Glitch: bands of the layer slip sideways and split their colors. Values: how far in pixels,
// band height in pixels, and how many bands move.
vec4 glitch() {
    float band = floor(vUv.y * uSize.y / max(uValues.y, 1.0));
    float moves = step(1.0 - uValues.z, noise(vec2(band, 7.0)));
    float shift = (noise(vec2(band, 3.0)) - 0.5) * 2.0 * uValues.x * moves / uSize.x;
    float split = abs(shift) * 0.35;
    vec4 red = texture(uTexture, vUv + vec2(shift + split, 0.0));
    vec4 green = texture(uTexture, vUv + vec2(shift, 0.0));
    vec4 blue = texture(uTexture, vUv + vec2(shift - split, 0.0));
    return vec4(red.r, green.g, blue.b, max(red.a, max(green.a, blue.a)));
}
// Perspective blur: streaks toward a point, as when a camera zooms. Values: how far in pixels,
// and the point across and down the canvas, from 0 to 1.
vec4 zoom() {
    // Layer rows run from the top of the canvas, so the texture's y matches "down" directly.
    vec2 center = vec2(uValues.y, uValues.z);
    vec2 toward = (center - vUv);
    float distance = length(toward * uSize);
    vec2 stride = distance > 0.0 ? toward / distance * min(uValues.x, distance) / float(kSamples) : vec2(0.0);
    vec4 total = vec4(0.0);
    for (int i = 0; i < kSamples; ++i) total += texture(uTexture, vUv + stride * float(i));
    return total / float(kSamples);
}
vec3 hsvOf(vec3 c) {
    vec4 k = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, k.wz), vec4(c.gb, k.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + 1e-10)), d / (q.x + 1e-10), q.x);
}
vec3 rgbOf(vec3 c) {
    vec3 p = abs(fract(c.xxx + vec3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
    return c.z * mix(vec3(1.0), clamp(p - 1.0, 0.0, 1.0), c.y);
}
vec3 screen(vec3 a, vec3 b) { return 1.0 - (1.0 - clamp(a, 0.0, 1.0)) * (1.0 - clamp(b, 0.0, 1.0)); }
// Where light comes from on screen, as a step in the texture, whose rows run from the top.
vec2 toLight(float angle) { return vec2(cos(angle), -sin(angle)); }
// Lamp: a colored light you place on the canvas. Values: across, down, reach as a share of the
// canvas's width, and brightness; then its height, how round shapes are, and how dark the rest gets.
vec4 lamp(vec4 source) {
    if (source.a <= 0.0) return source;
    vec3 color = source.rgb / source.a;
    float reach = max(uValues.z, 0.02) * uSize.x;
    vec2 away = (uValues.xy - vUv) * uSize;
    vec3 toward = normalize(vec3(away, max(uMore.x, 0.02) * reach));
    float fall = length(away) / reach;
    fall = 1.0 / (1.0 + 3.0 * fall * fall);
    vec3 normal = puffed(uMore.y);
    float lit = max(dot(normal, toward), 0.0) * fall;
    vec3 night = mix(vec3(luma(color)), color, 0.8) * vec3(0.62, 0.7, 0.92);
    vec3 dark = mix(color, night * 0.45, uMore.z * (1.0 - clamp(lit * 1.3, 0.0, 1.0)));
    vec3 glow = uColor * lit * uValues.w * mix(color, vec3(1.0), 0.3);
    float shine = pow(max(normalize(toward + vec3(0.0, 0.0, 1.0)).z * dot(normal, normalize(toward + vec3(0.0, 0.0, 1.0))), 0.0), 24.0);
    glow += uColor * shine * fall * uValues.w * 0.12;
    return vec4(screen(dark, glow) * source.a, source.a);
}
// Rim light: the edges that face the light catch your color. Values: direction, width in pixels,
// strength, and softness.
vec4 rim(vec4 source) {
    if (source.a <= 0.0) return source;
    vec2 stride = toLight(uValues.x) * uValues.y / uSize / 24.0;
    float open = 0.0;
    for (int i = 1; i <= 24; ++i) open += 1.0 - texture(uTexture, vUv + stride * float(i)).a;
    open /= 24.0;
    float caught = pow(clamp(open, 0.0, 1.0), mix(0.45, 2.2, uValues.w));
    vec3 color = source.rgb / source.a;
    return vec4(screen(color, uColor * caught * uValues.z * mix(vec3(1.0), color, 0.25)) * source.a, source.a);
}
// Light rays: the bright parts stream away from a point. Values: across, down, length, strength;
// then how bright a spot must be to send rays.
vec4 rays(vec4 source) {
    vec2 stride = (uValues.xy - vUv) * uValues.z / float(kSamples);
    // A different start for each pixel hides the steps between samples.
    vec2 at = vUv + stride * noise(gl_FragCoord.xy);
    float total = 0.0;
    float strength = 1.0;
    for (int i = 0; i < kSamples; ++i) {
        vec4 here = texture(uTexture, at);
        total += max(luma(here.rgb) - uMore.x * here.a, 0.0) * strength;
        strength *= 0.965;
        at += stride;
    }
    vec3 glow = uColor * total / float(kSamples) * uValues.w * 3.0;
    float alpha = clamp(max(source.a, max(glow.r, max(glow.g, glow.b))), 0.0, 1.0);
    return vec4(source.rgb + glow * (1.0 - source.rgb), alpha);
}
// Cast shadow: the layer's shape falls away from the light, behind it, in a dark version of your
// color. Values: direction, length in pixels, softness in pixels, and strength.
vec4 castShadow(vec4 source) {
    vec2 back = vUv + toLight(uValues.x) * uValues.y / uSize;
    float total = 0.0;
    float weight = 0.0;
    for (int i = 0; i < kSamples; ++i) {
        float share = sqrt(float(i) / float(kSamples));
        float turn = float(i) * 2.39996;
        float amount = exp(-2.0 * share * share);
        total += texture(uTexture, back + vec2(cos(turn), sin(turn)) * share * uValues.z / uSize).a * amount;
        weight += amount;
    }
    float shade = total / weight * uValues.w * (1.0 - source.a);
    vec3 dark = mix(vec3(0.08, 0.09, 0.16), uColor, 0.35) * 0.6;
    return vec4(source.rgb + dark * shade, source.a + shade);
}
// Time of day: warm or cool light on the brights, its opposite in the darks, and haze that thickens
// toward the top of the picture, where far things sit. Values: the hour, haze, and strength.
vec4 daylight(vec4 source) {
    if (source.a <= 0.0) return source;
    const vec3 lights[7] = vec3[7](vec3(1.12, 0.86, 0.82), vec3(1.12, 1.02, 0.86), vec3(1.05, 1.03, 0.98),
        vec3(1.24, 0.98, 0.66), vec3(1.2, 0.72, 0.55), vec3(0.66, 0.74, 1.08), vec3(0.42, 0.52, 0.82));
    const vec3 shades[7] = vec3[7](vec3(0.72, 0.7, 0.98), vec3(0.82, 0.9, 1.06), vec3(0.92, 0.96, 1.04),
        vec3(0.7, 0.62, 0.88), vec3(0.5, 0.42, 0.74), vec3(0.34, 0.4, 0.72), vec3(0.2, 0.26, 0.5));
    const vec3 skies[7] = vec3[7](vec3(0.95, 0.76, 0.76), vec3(0.93, 0.92, 0.88), vec3(0.8, 0.89, 0.97),
        vec3(0.99, 0.82, 0.55), vec3(0.86, 0.5, 0.47), vec3(0.36, 0.43, 0.66), vec3(0.13, 0.17, 0.32));
    float hour = clamp(uValues.x, 0.0, 1.0) * 6.0;
    int from = int(min(floor(hour), 5.0));
    float t = smoothstep(0.0, 1.0, hour - float(from));
    vec3 color = source.rgb / source.a;
    float value = luma(color);
    vec3 tint = mix(mix(shades[from], shades[from + 1], t), mix(lights[from], lights[from + 1], t), smoothstep(0.1, 0.8, value));
    vec3 graded = clamp(color * tint, 0.0, 1.0);
    graded = mix(graded, mix(skies[from], skies[from + 1], t), uValues.y * (0.2 + 0.7 * (1.0 - vUv.y)));
    return vec4(mix(color, graded, uValues.z) * source.a, source.a);
}
float paperHeight(vec2 at, float kind) {
    vec4 heights = texture(uPaper, at);
    return kind < 0.5 ? heights.r : kind < 1.5 ? heights.g : kind < 2.5 ? heights.b : heights.a;
}
// Paper: the layer sits on a lit surface. Values: which paper, grain size, depth, light direction.
vec4 paper(vec4 source) {
    if (source.a <= 0.0) return source;
    float scale = 512.0 * max(uValues.y, 0.25);
    vec2 at = vUv * uSize / scale;
    vec2 way = toLight(uValues.w) * 2.0 / 512.0;
    float slope = paperHeight(at - way, uValues.x) - paperHeight(at + way, uValues.x);
    float height = paperHeight(at, uValues.x);
    vec3 color = source.rgb / source.a;
    color *= 1.0 + slope * uValues.z * 0.9;
    color = mix(color, color * (0.8 + 0.3 * height), uValues.z * 0.6);
    return vec4(clamp(color, 0.0, 1.0) * source.a, source.a);
}
// Impasto: brush marks stand up from the canvas and catch the light. Values: thickness, how wide a
// ridge is in pixels, light direction, and gloss.
float ridge(vec2 at) {
    vec4 here = texture(uTexture, at);
    return luma(here.rgb) + here.a * 0.35;
}
vec4 impasto(vec4 source) {
    if (source.a <= 0.0) return source;
    vec2 texel = max(uValues.y, 0.5) / uSize;
    vec2 slope = vec2(ridge(vUv + vec2(texel.x, 0.0)) - ridge(vUv - vec2(texel.x, 0.0)),
                      ridge(vUv + vec2(0.0, texel.y)) - ridge(vUv - vec2(0.0, texel.y)));
    vec3 normal = normalize(vec3(-slope * uValues.x * 4.0, 1.0));
    vec3 toward = normalize(vec3(toLight(uValues.z), 0.9));
    float flatLit = toward.z;
    float lit = max(dot(normal, toward), 0.0);
    vec3 color = source.rgb / source.a * (1.0 + (lit - flatLit) * 1.1);
    vec3 halfway = normalize(toward + vec3(0.0, 0.0, 1.0));
    float shine = pow(max(dot(normal, halfway), 0.0), 40.0) - pow(halfway.z, 40.0);
    color += max(shine, 0.0) * uValues.w * 0.8;
    return vec4(clamp(color, 0.0, 1.0) * source.a, source.a);
}
// Watercolor: pigment gathers at the edges and settles into the paper. Values: how wide the edge is
// in pixels, how dark, granulation, and how far the edges wander.
vec4 watercolor() {
    vec2 at = vUv * uSize / 900.0;
    vec2 wander = vec2(texture(uPaper, at * 0.35).g, texture(uPaper, at * 0.35 + 0.37).g) - 0.5;
    vec2 place = vUv + wander * uValues.w / uSize;
    vec4 source = texture(uTexture, place);
    if (source.a <= 0.0) return source;
    float inside = 0.0;
    for (int i = 1; i < kSamples; ++i) {
        float share = sqrt(float(i) / float(kSamples));
        float turn = float(i) * 2.39996;
        inside += texture(uTexture, place + vec2(cos(turn), sin(turn)) * share * uValues.x / uSize).a;
    }
    float edge = clamp(1.0 - inside / float(kSamples - 1), 0.0, 1.0);
    float pooled = smoothstep(0.1, 0.55, edge) * uValues.y;
    float grain = (texture(uPaper, at * 1.4).g - 0.5) * uValues.z;
    vec3 color = source.rgb / source.a;
    // More pigment multiplies the color by itself, so it deepens instead of turning gray.
    color = pow(max(color, vec3(0.002)), vec3(1.0 + pooled * 1.6 - grain * 1.2));
    float alpha = source.a * clamp(mix(1.0, 0.82, uValues.y) + pooled * 0.18 - max(grain, 0.0) * 0.25, 0.0, 1.0);
    return vec4(clamp(color, 0.0, 1.0) * alpha, alpha);
}
vec4 effect(vec4 source) {
    if (uKind == 17) return lamp(source);
    if (uKind == 18) return rim(source);
    if (uKind == 19) return rays(source);
    if (uKind == 20) return castShadow(source);
    if (uKind == 21) return daylight(source);
    if (uKind == 22) return paper(source);
    if (uKind == 23) return impasto(source);
    if (uKind == 24) return watercolor();
    if (uKind == 8) return light(source);
    if (uKind == 12) return bloom(source);
    if (uKind == 13) return halftone(source);
    if (uKind == 14) return chromatic();
    if (uKind == 15) return glitch();
    if (uKind == 16) return zoom();
    if (uKind == 1) return blur(uValues.x);
    if (uKind == 2) return motion(uValues.x, uValues.y);
    if (uKind == 3) {
        vec4 soft = blur(3.0);
        vec4 sharp = source + (source - soft) * uValues.x;
        return vec4(clamp(sharp.rgb, vec3(0.0), vec3(sharp.a)), sharp.a);
    }
    if (source.a <= 0.0) return source;
    vec3 color = source.rgb / source.a;
    float value = dot(color, vec3(0.2126, 0.7152, 0.0722));
    if (uKind == 4) {
        color += (noise(gl_FragCoord.xy) - 0.5) * uValues.x;
    } else if (uKind == 5) {
        vec3 mapped = value < 0.5 ? mix(vec3(0.0), uColor, value * 2.0)
                                  : mix(uColor, vec3(1.0), value * 2.0 - 1.0);
        color = mix(color, mapped, uValues.x);
    } else if (uKind == 6) {
        vec3 level = clamp((color - uValues.x) / max(uValues.z - uValues.x, 0.01), 0.0, 1.0);
        color = pow(level, vec3(1.0 / uValues.y));
    } else if (uKind == 7) {
        color = mix(color, uColor, uValues.x);
    } else if (uKind == 10) {
        // Color balance: pushes the shadows, midtones, or highlights toward red, green, or blue
        // (or away, toward cyan, magenta, or yellow). uValues.w picks the tones, 0 the darks.
        float near = exp(-pow((value - uValues.w) / 0.3, 2.0));
        color += uValues.xyz * near * 0.5;
    } else if (uKind == 11) {
        // Recolor: colors close in hue to uValues.x take your color's hue and saturation, keeping
        // their own lightness. uValues.y is how wide a range of hues, uValues.z how much.
        vec3 hsv = hsvOf(color);
        float apart = abs(hsv.x - uValues.x);
        apart = min(apart, 1.0 - apart);
        float picked = (1.0 - smoothstep(uValues.y * 0.5, uValues.y * 0.5 + 0.04, apart)) * smoothstep(0.04, 0.2, hsv.y);
        vec3 target = hsvOf(uColor);
        vec3 swapped = rgbOf(vec3(target.x, mix(hsv.y, target.y, 0.7), hsv.z));
        color = mix(color, swapped, picked * uValues.z);
    } else if (uKind == 25) {
        // Hue and saturation: a turn of the wheel, a multiplier, and a push of brightness.
        vec3 hsv = hsvOf(color);
        color = rgbOf(vec3(fract(hsv.x + uValues.x), clamp(hsv.y * uValues.y, 0.0, 1.0), clamp(hsv.z + uValues.z, 0.0, 1.0)));
    } else if (uKind == 9) {
        vec3 all = vec3(curve(uCurves, color.r, 3), curve(uCurves, color.g, 3), curve(uCurves, color.b, 3));
        color = vec3(curve(uCurves, all.r, 0), curve(uCurves, all.g, 1), curve(uCurves, all.b, 2));
    }
    return vec4(clamp(color, 0.0, 1.0) * source.a, source.a);
}
void main() {
    if (uStage > 0) {
        vec4 below = uStage == 2 ? texture(uTexture, vUv) : vec4(texelFetch(uDest, ivec2(gl_FragCoord.xy - uDestOrigin), 0).rgb, 1.0);
        float strength = uOpacity * (1.0 - texture(uHide, vUv).a);
        strength *= mix(1.0, texture(uClip, vUv).a, uUseClip) * (1.0 - uUseClipHide * texture(uClipHide, vUv).a);
        vec4 changed = effect(below);
        fragColor = uStage == 3 ? vec4(changed.rgb * strength, strength) : mix(below, changed, strength);
        return;
    }
    vec4 source = texture(uTexture, vUv);
    float amount = 1.0;
    if (uUseMask > 0.5) amount = texelFetch(uMask, ivec2(gl_FragCoord.xy), 0).r;
    fragColor = mix(source, effect(source), amount) * (1.0 - uUseHide * texture(uHide, vUv).a);
})";

constexpr char kCanvasVertex[] = R"(#version 300 es
uniform mat4 uMatrix;
uniform vec2 uSize;
out vec2 vUv;
out vec2 vPlace;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1));
    vUv = corner;
    vPlace = corner;
    gl_Position = uMatrix * vec4(corner * uSize, 0.0, 1.0);
})";

constexpr char kFillFragment[] = R"(#version 300 es
precision highp float;
uniform sampler2D uCoverage;
uniform vec3 uColor;
out vec4 fragColor;
void main() {
    if (texelFetch(uCoverage, ivec2(gl_FragCoord.xy), 0).r < 0.5) discard;
    fragColor = vec4(uColor, 1.0);
})";

constexpr char kMeshVertex[] = R"(#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aSource;
uniform mat4 uMatrix;
uniform vec2 uSize;
out vec2 vUv;
out vec2 vPlace;
void main() {
    vUv = aSource;
    vPlace = aPosition / uSize;
    gl_Position = uMatrix * vec4(aPosition, 0.0, 1.0);
})";

constexpr char kCanvasFragment[] = R"(#version 300 es
precision mediump float;
in vec2 vUv;
in vec2 vPlace;
uniform sampler2D uTexture;
uniform vec4 uSolid;
uniform sampler2D uClip;
uniform float uUseClip;
uniform sampler2D uHide;
uniform float uUseHide;
uniform sampler2D uClipHide;
uniform float uUseClipHide;
uniform float uOpacity;
uniform float uMatte;
uniform sampler2D uTintMask;
uniform vec4 uTint;
// 0 blends in fixed function. Higher values are BlendMode values that read uDest.
uniform int uMode;
uniform sampler2D uDest;
uniform vec2 uDestOrigin;
out vec4 fragColor;

// The W3C compositing formulas, with b the color underneath and s the layer's color.
float lum(vec3 c) { return dot(c, vec3(0.3, 0.59, 0.11)); }
vec3 clipColor(vec3 c) {
    float l = lum(c);
    float n = min(c.r, min(c.g, c.b));
    float x = max(c.r, max(c.g, c.b));
    if (n < 0.0) c = l + (c - l) * l / max(l - n, 1e-5);
    if (x > 1.0) c = l + (c - l) * (1.0 - l) / max(x - l, 1e-5);
    return c;
}
vec3 setLum(vec3 c, float l) { return clipColor(c + (l - lum(c))); }
float sat(vec3 c) { return max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)); }
vec3 setSat(vec3 c, float s) {
    float n = min(c.r, min(c.g, c.b));
    float range = max(c.r, max(c.g, c.b)) - n;
    return range > 1e-5 ? (c - n) * s / range : vec3(0.0);
}
vec3 hardLight(vec3 b, vec3 s) {
    vec3 multiply = b * 2.0 * s;
    vec3 screen = b + (2.0 * s - 1.0) - b * (2.0 * s - 1.0);
    return mix(multiply, screen, step(0.5, s));
}
vec3 blendColor(vec3 b, vec3 s) {
    if (uMode == 9) return hardLight(s, b);
    if (uMode == 10) return hardLight(b, s);
    if (uMode == 11) return mix(min(vec3(1.0), b / max(1.0 - s, 1e-5)), vec3(0.0), step(b, vec3(0.0)));
    if (uMode == 12) return mix(1.0 - min(vec3(1.0), (1.0 - b) / max(s, 1e-5)), vec3(1.0), step(1.0, b));
    if (uMode == 13) return abs(b - s);
    if (uMode == 14) return setLum(setSat(s, sat(b)), lum(b));
    if (uMode == 15) return setLum(setSat(b, sat(s)), lum(b));
    if (uMode == 16) return setLum(s, lum(b));
    if (uMode == 18) return max(b + s - 1.0, vec3(0.0));
    if (uMode == 19) return lum(s) < lum(b) ? s : b;
    if (uMode == 20) return lum(s) > lum(b) ? s : b;
    if (uMode == 21 || uMode == 24) {
        // Color burn below the middle, color dodge above it, with the layer's color doubled.
        vec3 burn = 1.0 - min(vec3(1.0), (1.0 - b) / max(2.0 * s, 1e-5));
        vec3 dodge = min(vec3(1.0), b / max(2.0 - 2.0 * s, 1e-5));
        vec3 vivid = mix(burn, dodge, step(0.5, s));
        return uMode == 21 ? vivid : step(0.5, vivid);
    }
    if (uMode == 22) return clamp(b + 2.0 * s - 1.0, 0.0, 1.0);
    if (uMode == 23) return mix(min(b, 2.0 * s), max(b, 2.0 * s - 1.0), step(0.5, s));
    if (uMode == 25) return min(vec3(1.0), b / max(s, 1e-5));
    return setLum(b, lum(s));
}

void main() {
    if (uTint.a > 0.0) {
        fragColor = uTint * (1.0 - texture(uTintMask, vUv).r);
        return;
    }
    float clip = mix(1.0, texture(uClip, vPlace).a, uUseClip);
    clip *= 1.0 - uUseClipHide * texture(uClipHide, vPlace).a;
    float shown = 1.0 - uUseHide * texture(uHide, vUv).a;
    fragColor = uSolid.a > 0.0 ? uSolid : texture(uTexture, vUv) * uOpacity * clip * shown;
    if (uMode > 0) {
        // The canvas underneath is opaque, so only the layer's own coverage mixes the result in.
        vec3 below = texelFetch(uDest, ivec2(gl_FragCoord.xy - uDestOrigin), 0).rgb;
        float cover = fragColor.a;
        vec3 color = cover > 0.0 ? fragColor.rgb / cover : vec3(0.0);
        fragColor = vec4(mix(below, clamp(blendColor(below, color), 0.0, 1.0), cover), 1.0);
        return;
    }
    // Some blends need clear pixels to read as a color that leaves the canvas unchanged.
    fragColor.rgb += (1.0 - fragColor.a) * uMatte;
})";

constexpr char kFilterVertex[] = R"(#version 300 es
out vec2 vUv;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1));
    vUv = corner;
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
})";

constexpr char kFilterFragment[] = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTexture;
uniform int uMode;
// Takes a place on screen to the canvas, where 0 to 1 is the paper: only the paper is changed.
uniform mat3 uToCanvas;
out vec4 fragColor;
float onPaper(vec2 at) {
    vec2 place = (uToCanvas * vec3(at * 2.0 - 1.0, 1.0)).xy;
    return place.x >= 0.0 && place.x <= 1.0 && place.y >= 0.0 && place.y <= 1.0 ? 1.0 : 0.0;
}
void main() {
    vec3 color = texture(uTexture, vUv).rgb;
    if (onPaper(vUv) < 0.5) {
        fragColor = vec4(color, 1.0);
        return;
    }
    if (uMode == 5) {
        // Squint: only the big shapes and values are left, as when you half close your eyes.
        vec2 size = vec2(textureSize(uTexture, 0));
        vec2 texel = min(size.x, size.y) * 0.022 / size;
        vec3 total = color;
        float weight = 1.0;
        for (int i = 1; i < 64; ++i) {
            float share = sqrt(float(i) / 64.0);
            float turn = float(i) * 2.39996;
            vec2 at = vUv + vec2(cos(turn), sin(turn)) * share * texel;
            float amount = exp(-2.5 * share * share) * onPaper(at);
            total += texture(uTexture, at).rgb * amount;
            weight += amount;
        }
        fragColor = vec4(total / weight, 1.0);
        return;
    }
    if (uMode == 6) {
        // Value zones: eight even steps of value, each in its own color, from deep blue to white.
        const vec3 zones[8] = vec3[8](vec3(0.1, 0.08, 0.25), vec3(0.16, 0.2, 0.55), vec3(0.1, 0.42, 0.6), vec3(0.12, 0.58, 0.48),
            vec3(0.45, 0.7, 0.3), vec3(0.9, 0.76, 0.25), vec3(0.95, 0.55, 0.3), vec3(1.0, 0.95, 0.88));
        float level = dot(color, vec3(0.2126, 0.7152, 0.0722));
        fragColor = vec4(zones[int(min(level * 8.0, 7.0))], 1.0);
        return;
    }
    if (uMode == 7) {
        // Temperature: orange where a color leans warm, blue where it leans cool, at its own value.
        float level = dot(color, vec3(0.2126, 0.7152, 0.0722));
        float warm = clamp((color.r - color.b) * 1.8, -1.0, 1.0);
        vec3 lean = warm > 0.0 ? vec3(1.0, 0.5, 0.15) : vec3(0.15, 0.5, 1.0);
        fragColor = vec4(mix(vec3(level), lean * (0.35 + 0.75 * level), abs(warm)), 1.0);
        return;
    }
    if (uMode == 8) {
        // Saturation: white where color is strongest, black where it's gray.
        float high = max(color.r, max(color.g, color.b));
        float low = min(color.r, min(color.g, color.b));
        fragColor = vec4(vec3(high > 0.0 ? (high - low) / high * smoothstep(0.02, 0.2, high) : 0.0), 1.0);
        return;
    }
    if (uMode == 4) {
        // Mixes the typical colors of printed inks, the same as printedColor in Cmyk.kt.
        float k = 1.0 - max(color.r, max(color.g, color.b));
        vec3 ink = k < 1.0 ? (1.0 - color - k) / (1.0 - k) : vec3(0.0);
        vec3 noYellow = mix(mix(vec3(1.0), vec3(0.0, 0.68, 0.94), ink.r),
                            mix(vec3(0.93, 0.0, 0.55), vec3(0.18, 0.19, 0.57), ink.r), ink.g);
        vec3 yellow = mix(mix(vec3(1.0, 0.95, 0.0), vec3(0.0, 0.65, 0.32), ink.r),
                          mix(vec3(0.93, 0.11, 0.14), vec3(0.23, 0.21, 0.21), ink.r), ink.g);
        fragColor = vec4(mix(noYellow, yellow, ink.b) * mix(1.0, 0.13, k), 1.0);
        return;
    }
    float value = dot(color, vec3(0.2126, 0.7152, 0.0722));
    if (uMode == 2) value = step(0.5, value);
    if (uMode == 3) value = floor(min(value, 0.999) * 3.0) / 2.0;
    fragColor = vec4(vec3(value), 1.0);
})";

constexpr int kSketchTile = 1024;
// The first look at a 3D layer, turned a little so its sheet shows it stands in space.
constexpr float kSketchYaw = -0.42f;
constexpr float kSketchPitch = 0.26f;

constexpr char kSketchVertex[] = R"(#version 300 es
layout(location = 0) in vec3 aPlace;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec3 aUv;
layout(location = 3) in vec4 aColor;
layout(location = 4) in vec4 aKind;
layout(location = 5) in vec4 aSurface;
uniform mat3 uTurn;
uniform vec4 uPlace;
uniform vec4 uTile;
uniform float uRaise;
out vec3 vNormal;
out vec3 vEye;
out vec2 vUv;
out vec4 vColor;
out float vAcross;
flat out float vKind;
flat out vec4 vSurface;
void main() {
    vec3 at = uTurn * aPlace;
    float w = (uPlace.w - at.z) / uPlace.w;
    vec2 canvas = uPlace.xy * w + vec2(at.x, -at.y) * uPlace.z;
    // Depth runs evenly with distance, and lines take it from their middle.
    float depth = (uTurn * (aPlace - aNormal * aUv.z)).z + uRaise;
    gl_Position = vec4((canvas - uTile.xy * w) * uTile.zw - w, -depth / 9.0 * w, w);
    vNormal = uTurn * aNormal;
    vEye = vec3(-at.xy, uPlace.w - at.z);
    vUv = aUv.xy;
    vColor = aColor;
    vAcross = aKind.y * 2.0 - 1.0;
    vKind = floor(aKind.x * 255.0 + 0.5);
    vSurface = aSurface;
})";

constexpr char kSketchFragment[] = R"(#version 300 es
precision highp float;
in vec3 vNormal;
in vec3 vEye;
in vec2 vUv;
in vec4 vColor;
in float vAcross;
flat in float vKind;
flat in vec4 vSurface;
uniform sampler2D uPaper;
uniform sampler2D uPaperMore;
uniform float uGrain;  // Paper tiles in one unit of space.
out vec4 fragColor;
float height(float paper, vec2 at) {
    int kind = int(paper) - 1;
    vec4 tiles = kind < 4 ? texture(uPaper, at) : texture(uPaperMore, at);
    return tiles[kind % 4];
}
void main() {
    vec3 eye = normalize(vEye);
    vec3 normal = normalize(vNormal);
    float facing = dot(normal, eye);
    bool band = vKind == 2.0 || vKind == 6.0;
    // The far side of a round stroke is never seen.
    if (!band && facing < 0.0) discard;
    float across = band ? abs(vAcross) : sqrt(max(0.0, 1.0 - facing * facing));
    float pressure = vColor.a;
    float paper = floor(vSurface.x * 255.0 + 0.5);
    float grain = vSurface.y;
    float scale = max(vSurface.z * 4.0, 0.1);
    float rough = vSurface.w;
    float cover = 1.0;
    vec2 at = vUv * uGrain;
    if (rough > 0.0) {
        // The edge breaks in bays of different sizes, as on flat strokes.
        float bite = texture(uPaper, vUv * uGrain * 0.45).a * 0.75 + texture(uPaper, vUv.yx * uGrain * 1.7).a * 0.25;
        float edge = 1.0 / (1.0 + rough * (0.3 + 0.9 * rough) * bite * bite * 1.9);
        cover *= 1.0 - smoothstep(edge - 0.08, edge + 0.02, across);
    }
    if (paper > 0.0 && grain > 0.0) {
        float tall = height(paper, at / scale);
        // Light pressure and a line's sides only touch the tops of the paper.
        float filled = mix(1.2, 0.12 + 0.95 * pressure - (band ? 0.0 : 0.3 * across * across), grain);
        cover *= smoothstep(tall - 0.13, tall + 0.13, filled);
    }
    if (cover < 0.04) discard;
    vec3 color = vColor.rgb;
    const vec3 kLight = normalize(vec3(-0.5, 0.75, 0.62));
    if (vKind == 3.0) {
        float lit = dot(normal, kLight);
        color *= mix(0.42, 1.0, smoothstep(-0.55, 0.45, lit));
        float shine = pow(max(dot(normal, normalize(kLight + eye)), 0.0), 26.0);
        color = mix(color, vec3(1.0, 0.98, 0.94), shine * 0.42);
    } else if (band) {
        float lit = abs(dot(normal, kLight));
        color *= mix(0.74, 1.0, smoothstep(0.0, 0.75, lit)) * (facing < 0.0 ? 0.84 : 1.0);
    }
    fragColor = vec4(color, cover);
})";

// Marks every sample a stroke reached as solid, once coverage has already thinned them out.
constexpr char kCoverVertex[] = R"(#version 300 es
void main() {
    gl_Position = vec4(vec2(gl_VertexID & 1, gl_VertexID >> 1) * 4.0 - 1.0, 0.99999, 1.0);
})";
constexpr char kCoverFragment[] = R"(#version 300 es
precision mediump float;
out vec4 fragColor;
void main() { fragColor = vec4(1.0); })";

GLuint compile(GLenum type, const char* source) {
    const GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    return shader;
}

GLuint link(const char* vertexSource, const char* fragmentSource) {
    const GLuint program = glCreateProgram();
    const GLuint vertex = compile(GL_VERTEX_SHADER, vertexSource);
    const GLuint fragment = compile(GL_FRAGMENT_SHADER, fragmentSource);
    glAttachShader(program, vertex);
    glAttachShader(program, fragment);
    glLinkProgram(program);
    glDeleteShader(vertex);
    glDeleteShader(fragment);
    return program;
}

void blitToHistory(GLuint layerFbo, GLuint historyFbo, const Rect& rect) {
    glDisable(GL_SCISSOR_TEST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, layerFbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, historyFbo);
    glBlitFramebuffer(rect.left, rect.top, rect.right, rect.bottom, 0, 0, rect.width(),
                      rect.height(), GL_COLOR_BUFFER_BIT, GL_NEAREST);
}

void blitFromHistory(GLuint historyFbo, GLuint layerFbo, const Rect& rect) {
    glDisable(GL_SCISSOR_TEST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, historyFbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, layerFbo);
    glBlitFramebuffer(0, 0, rect.width(), rect.height(), rect.left, rect.top, rect.right,
                      rect.bottom, GL_COLOR_BUFFER_BIT, GL_NEAREST);
}

void createTarget(int width, int height, GLuint& texture, GLuint& fbo) {
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    glClear(GL_COLOR_BUFFER_BIT);
#ifdef __EMSCRIPTEN__
    // WebGL refuses any draw into a framebuffer while its texture stays bound to a texture unit,
    // even one no sampler reads, so the new target's first draw would go missing.
    glBindTexture(GL_TEXTURE_2D, 0);
#endif
}

void multiply(const float* a, const float* b, float* out) {
    for (int column = 0; column < 4; ++column) {
        for (int row = 0; row < 4; ++row) {
            float value = 0.0f;
            for (int k = 0; k < 4; ++k) value += a[k * 4 + row] * b[column * 4 + k];
            out[column * 4 + row] = value;
        }
    }
}

// Expands a row-major 3x3 view matrix into a column-major 4x4 one.
void viewToMatrix(const float* view, float* out) {
    const float matrix[16] = {view[0], view[3], 0, view[6], view[1], view[4], 0, view[7],
                              0,       0,       1, 0,       view[2], view[5], 0, view[8]};
    std::memcpy(out, matrix, sizeof(matrix));
}

Rect unite(const Rect& a, const Rect& b) {
    if (a.empty()) return b;
    if (b.empty()) return a;
    return {std::min(a.left, b.left), std::min(a.top, b.top), std::max(a.right, b.right),
            std::max(a.bottom, b.bottom)};
}

// Finds the buffer pixels covered by a canvas rectangle, grown by one pixel for filtering.
Rect toBufferRect(const Rect& rect, const float* matrix, int bufferWidth, int bufferHeight) {
    float minX = bufferWidth, minY = bufferHeight, maxX = 0.0f, maxY = 0.0f;
    const float xs[2] = {static_cast<float>(rect.left), static_cast<float>(rect.right)};
    const float ys[2] = {static_cast<float>(rect.top), static_cast<float>(rect.bottom)};
    for (const float x : xs) {
        for (const float y : ys) {
            const float px = matrix[0] * x + matrix[4] * y + matrix[12];
            const float py = matrix[1] * x + matrix[5] * y + matrix[13];
            const float bufferX = (px + 1.0f) * 0.5f * bufferWidth;
            const float bufferY = (py + 1.0f) * 0.5f * bufferHeight;
            minX = std::min(minX, bufferX);
            minY = std::min(minY, bufferY);
            maxX = std::max(maxX, bufferX);
            maxY = std::max(maxY, bufferY);
        }
    }
    return {std::max(0, static_cast<int>(std::floor(minX)) - 1),
            std::max(0, static_cast<int>(std::floor(minY)) - 1),
            std::min(bufferWidth, static_cast<int>(std::ceil(maxX)) + 1),
            std::min(bufferHeight, static_cast<int>(std::ceil(maxY)) + 1)};
}

GLint currentFramebuffer() {
    GLint fbo = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
    return fbo;
}

void resetState() {
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
}

}  // namespace

Renderer::Renderer(int canvasWidth, int canvasHeight) : width_(canvasWidth), height_(canvasHeight) {
    const GLint previous = currentFramebuffer();
    resetState();
    createTarget(width_, height_, shadowTexture_, shadowFbo_);

    stampProgram_ = link(kStampVertex, kStampFragment);
    stampMatrix_ = glGetUniformLocation(stampProgram_, "uMatrix");
    stampColor_ = glGetUniformLocation(stampProgram_, "uColor");
    stampHardness_ = glGetUniformLocation(stampProgram_, "uHardness");
    stampGrain_ = glGetUniformLocation(stampProgram_, "uGrain");
    glUseProgram(stampProgram_);
    glUniform1i(glGetUniformLocation(stampProgram_, "uClone"), kCloneUnit);
    glUniform2f(glGetUniformLocation(stampProgram_, "uCloneSize"), static_cast<float>(width_),
                static_cast<float>(height_));
    glUniform1i(glGetUniformLocation(stampProgram_, "uCarry"), kCarryUnit);
    glUniform1i(glGetUniformLocation(stampProgram_, "uPaper"), kPaperUnit);
    glUniform1i(glGetUniformLocation(stampProgram_, "uPaperMore"), kPaperMoreUnit);
    stampPaperSet_ = glGetUniformLocation(stampProgram_, "uPaperSet");
    stampPaperScale_ = glGetUniformLocation(stampProgram_, "uPaperScale");
    stampRough_ = glGetUniformLocation(stampProgram_, "uRough");
    stampRoughSize_ = glGetUniformLocation(stampProgram_, "uRoughSize");
    stampWet_ = glGetUniformLocation(stampProgram_, "uWet");
    stampCarryPlace_ = glGetUniformLocation(stampProgram_, "uCarryPlace");
    stampPaperKind_ = glGetUniformLocation(stampProgram_, "uPaperKind");
    stampPaperDepth_ = glGetUniformLocation(stampProgram_, "uPaperDepth");
    stampUseClone_ = glGetUniformLocation(stampProgram_, "uUseClone");
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    for (int set = 0; set < 2; ++set) {
        const std::vector<uint8_t> heights = paperHeights(set);
        GLuint& texture = set == 0 ? paperTexture_ : paperMoreTexture_;
        glGenTextures(1, &texture);
        glActiveTexture(GL_TEXTURE0 + (set == 0 ? kPaperUnit : kPaperMoreUnit));
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, kPaperSize, kPaperSize, 0, GL_RGBA, GL_UNSIGNED_BYTE, heights.data());
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
    }
    glActiveTexture(GL_TEXTURE0);
    canvasProgram_ = link(kCanvasVertex, kCanvasFragment);
    canvasMatrix_ = glGetUniformLocation(canvasProgram_, "uMatrix");
    canvasSize_ = glGetUniformLocation(canvasProgram_, "uSize");
    canvasSolid_ = glGetUniformLocation(canvasProgram_, "uSolid");
    canvasOpacity_ = glGetUniformLocation(canvasProgram_, "uOpacity");
    canvasMatte_ = glGetUniformLocation(canvasProgram_, "uMatte");
    canvasClip_ = glGetUniformLocation(canvasProgram_, "uClip");
    canvasUseClip_ = glGetUniformLocation(canvasProgram_, "uUseClip");
    canvasUseHide_ = glGetUniformLocation(canvasProgram_, "uUseHide");
    canvasUseClipHide_ = glGetUniformLocation(canvasProgram_, "uUseClipHide");
    glUseProgram(canvasProgram_);
    glUniform1i(canvasClip_, 1);
    glUniform1f(canvasUseClip_, 0.0f);
    glUniform1i(glGetUniformLocation(canvasProgram_, "uHide"), kHideUnit);
    glUniform1i(glGetUniformLocation(canvasProgram_, "uClipHide"), kClipHideUnit);
    glUniform1f(canvasUseHide_, 0.0f);
    glUniform1f(canvasUseClipHide_, 0.0f);
    glUniform1i(glGetUniformLocation(canvasProgram_, "uTintMask"), 2);
    canvasTint_ = glGetUniformLocation(canvasProgram_, "uTint");
    glUniform4f(canvasTint_, 0.0f, 0.0f, 0.0f, 0.0f);
    canvasMode_ = glGetUniformLocation(canvasProgram_, "uMode");
    canvasDestOrigin_ = glGetUniformLocation(canvasProgram_, "uDestOrigin");
    glUniform1i(canvasMode_, 0);
    glUniform1i(glGetUniformLocation(canvasProgram_, "uDest"), kDestUnit);
    glGenTextures(1, &destTexture_);
    glBindTexture(GL_TEXTURE_2D, destTexture_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D, 0);

    stampUseMask_ = glGetUniformLocation(stampProgram_, "uUseMask");
    stampUseTip_ = glGetUniformLocation(stampProgram_, "uUseTip");
    stampSpacing_ = glGetUniformLocation(stampProgram_, "uSpacing");
    glUseProgram(stampProgram_);
    glUniform1i(glGetUniformLocation(stampProgram_, "uMask"), 2);
    glUniform1i(glGetUniformLocation(stampProgram_, "uTip"), 3);

    smudgeProgram_ = link(kStampVertex, kSmudgeFragment);
    smudgeMatrix_ = glGetUniformLocation(smudgeProgram_, "uMatrix");
    glUseProgram(smudgeProgram_);
    glUniform1i(glGetUniformLocation(smudgeProgram_, "uCarry"), 0);
    glUniform1i(glGetUniformLocation(smudgeProgram_, "uMask"), 2);
    glUniform1i(glGetUniformLocation(smudgeProgram_, "uTip"), 3);

    gradientProgram_ = link(kGradientVertex, kGradientFragment);
    gradientMatrix_ = glGetUniformLocation(gradientProgram_, "uMatrix");
    gradientSize_ = glGetUniformLocation(gradientProgram_, "uSize");
    gradientPoints_ = glGetUniformLocation(gradientProgram_, "uPoints");
    gradientColor_ = glGetUniformLocation(gradientProgram_, "uColor");
    gradientUseMask_ = glGetUniformLocation(gradientProgram_, "uUseMask");
    glUseProgram(gradientProgram_);
    glUniform1i(glGetUniformLocation(gradientProgram_, "uMask"), 2);

    adjustProgram_ = link(kCanvasVertex, kAdjustFragment);
    adjustMatrix_ = glGetUniformLocation(adjustProgram_, "uMatrix");
    adjustSize_ = glGetUniformLocation(adjustProgram_, "uSize");
    adjustValues_ = glGetUniformLocation(adjustProgram_, "uValues");
    adjustCurve_ = glGetUniformLocation(adjustProgram_, "uCurve");
    adjustUseMask_ = glGetUniformLocation(adjustProgram_, "uUseMask");
    adjustUseHide_ = glGetUniformLocation(adjustProgram_, "uUseHide");
    glUseProgram(adjustProgram_);
    glUniform1i(glGetUniformLocation(adjustProgram_, "uMask"), 2);
    glUniform1i(glGetUniformLocation(adjustProgram_, "uHide"), kHideUnit);
    glUniform1f(adjustUseHide_, 0.0f);

    effectProgram_ = link(kCanvasVertex, kEffectFragment);
    fillProgram_ = link(kCanvasVertex, kFillFragment);
    fillMatrix_ = glGetUniformLocation(fillProgram_, "uMatrix");
    fillSize_ = glGetUniformLocation(fillProgram_, "uSize");
    fillColor_ = glGetUniformLocation(fillProgram_, "uColor");
    effectMatrix_ = glGetUniformLocation(effectProgram_, "uMatrix");
    effectSize_ = glGetUniformLocation(effectProgram_, "uSize");
    effectKind_ = glGetUniformLocation(effectProgram_, "uKind");
    effectValues_ = glGetUniformLocation(effectProgram_, "uValues");
    effectColor_ = glGetUniformLocation(effectProgram_, "uColor");
    effectMore_ = glGetUniformLocation(effectProgram_, "uMore");
    effectUseMask_ = glGetUniformLocation(effectProgram_, "uUseMask");
    effectUseHide_ = glGetUniformLocation(effectProgram_, "uUseHide");
    glUseProgram(effectProgram_);
    glUniform1i(glGetUniformLocation(effectProgram_, "uMask"), 2);
    glUniform1i(glGetUniformLocation(effectProgram_, "uHide"), kHideUnit);
    glUniform1i(glGetUniformLocation(effectProgram_, "uCurves"), kCurvesUnit);
    glUniform1i(glGetUniformLocation(effectProgram_, "uPaper"), kPaperUnit);
    glUniform1i(glGetUniformLocation(effectProgram_, "uDest"), kDestUnit);
    glUniform1i(glGetUniformLocation(effectProgram_, "uClip"), 1);
    glUniform1i(glGetUniformLocation(effectProgram_, "uClipHide"), kClipHideUnit);
    effectStage_ = glGetUniformLocation(effectProgram_, "uStage");
    effectOpacity_ = glGetUniformLocation(effectProgram_, "uOpacity");
    effectDestOrigin_ = glGetUniformLocation(effectProgram_, "uDestOrigin");
    effectUseClip_ = glGetUniformLocation(effectProgram_, "uUseClip");
    effectUseClipHide_ = glGetUniformLocation(effectProgram_, "uUseClipHide");
    {
        // Starts straight: every value maps to itself.
        uint8_t straight[256 * 4];
        for (int i = 0; i < 256; ++i) std::fill(straight + i * 4, straight + i * 4 + 4, static_cast<uint8_t>(i));
        glGenTextures(1, &curvesTexture_);
        glActiveTexture(GL_TEXTURE0 + kCurvesUnit);
        glBindTexture(GL_TEXTURE_2D, curvesTexture_);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 256, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, straight);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glActiveTexture(GL_TEXTURE0);
    }

    liquifyProgram_ = link(kMeshVertex, kCanvasFragment);
    liquifyMatrix_ = glGetUniformLocation(liquifyProgram_, "uMatrix");
    liquifyOpacity_ = glGetUniformLocation(liquifyProgram_, "uOpacity");
    liquifyMatte_ = glGetUniformLocation(liquifyProgram_, "uMatte");
    liquifyUseClip_ = glGetUniformLocation(liquifyProgram_, "uUseClip");
    liquifyUseHide_ = glGetUniformLocation(liquifyProgram_, "uUseHide");
    liquifyUseClipHide_ = glGetUniformLocation(liquifyProgram_, "uUseClipHide");
    glUseProgram(liquifyProgram_);
    glUniform2f(glGetUniformLocation(liquifyProgram_, "uSize"), static_cast<float>(width_),
                static_cast<float>(height_));
    glUniform4f(glGetUniformLocation(liquifyProgram_, "uSolid"), 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform4f(glGetUniformLocation(liquifyProgram_, "uTint"), 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform1i(glGetUniformLocation(liquifyProgram_, "uClip"), 1);
    glUniform1i(glGetUniformLocation(liquifyProgram_, "uHide"), kHideUnit);
    glUniform1i(glGetUniformLocation(liquifyProgram_, "uClipHide"), kClipHideUnit);
    glUniform1i(glGetUniformLocation(liquifyProgram_, "uTintMask"), 2);

    glGenTextures(1, &stampMaskTexture_);
    glBindTexture(GL_TEXTURE_2D, stampMaskTexture_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, width_, height_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glGenTextures(1, &tipTexture_);
    glBindTexture(GL_TEXTURE_2D, tipTexture_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, kTipSize, kTipSize);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    for (int copy = 0; copy < kSmudgeCopies; ++copy) {
        createTarget(kCarrySize, kCarrySize, carryTexture_[copy], carryFbo_[copy]);
    }

    filterProgram_ = link(kFilterVertex, kFilterFragment);
    filterMode_ = glGetUniformLocation(filterProgram_, "uMode");
    filterToCanvas_ = glGetUniformLocation(filterProgram_, "uToCanvas");

    sketchView_.centerX = width_ * 0.5f;
    sketchView_.centerY = height_ * 0.5f;
    sketchView_.unit = std::min(width_, height_) * 0.36f;
    surface_.set(SketchShape::kSheet, sketchView_, std::clamp(static_cast<float>(width_) / height_, 0.7f, 1.6f));
    sketchView_.yaw = kSketchYaw;
    sketchView_.pitch = kSketchPitch;

    glGenVertexArrays(1, &vao_);
    glGenBuffers(1, &vbo_);
    glBindVertexArray(vao_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glEnableVertexAttribArray(2);
    glEnableVertexAttribArray(3);
    glEnableVertexAttribArray(4);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float), nullptr);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float),
                          reinterpret_cast<const void*>(2 * sizeof(float)));
    glVertexAttribPointer(2, 1, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float),
                          reinterpret_cast<const void*>(4 * sizeof(float)));
    glVertexAttribPointer(3, 1, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float),
                          reinterpret_cast<const void*>(5 * sizeof(float)));
    glVertexAttribPointer(4, 1, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float),
                          reinterpret_cast<const void*>(6 * sizeof(float)));
    glEnableVertexAttribArray(5);
    glVertexAttribPointer(5, 1, GL_FLOAT, GL_FALSE, kStampFloats * sizeof(float),
                          reinterpret_cast<const void*>(7 * sizeof(float)));
    glGenVertexArrays(1, &canvasVao_);
    glGenVertexArrays(1, &liquifyVao_);
    glGenBuffers(1, &liquifyVertices_);
    glGenBuffers(1, &liquifyIndices_);
    glBindVertexArray(liquifyVao_);
    glBindBuffer(GL_ARRAY_BUFFER, liquifyVertices_);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, liquifyIndices_);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), nullptr);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float),
                          reinterpret_cast<const void*>(2 * sizeof(float)));
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, previous);
}

Renderer::~Renderer() {
    glDeleteVertexArrays(1, &vao_);
    glDeleteVertexArrays(1, &canvasVao_);
    glDeleteVertexArrays(1, &liquifyVao_);
    glDeleteBuffers(1, &vbo_);
    glDeleteBuffers(1, &liquifyVertices_);
    glDeleteBuffers(1, &liquifyIndices_);
    glDeleteProgram(liquifyProgram_);
    dropSketch(liveStroke_);
    if (sketchProgram_ != 0) {
        glDeleteProgram(sketchProgram_);
        glDeleteProgram(coverProgram_);
        glDeleteFramebuffers(1, &sketchFbo_);
        glDeleteRenderbuffers(1, &sketchColor_);
        glDeleteRenderbuffers(1, &sketchDepth_);
        glDeleteFramebuffers(1, &sketchTileFbo_);
        glDeleteTextures(1, &sketchTileTexture_);
    }
    glDeleteProgram(effectProgram_);
    glDeleteProgram(stampProgram_);
    glDeleteProgram(canvasProgram_);
    glDeleteTextures(1, &destTexture_);
    glDeleteProgram(filterProgram_);
    glDeleteProgram(smudgeProgram_);
    glDeleteProgram(gradientProgram_);
    glDeleteProgram(adjustProgram_);
    glDeleteTextures(1, &stampMaskTexture_);
    glDeleteTextures(1, &tipTexture_);
    glDeleteTextures(1, &paperTexture_);
    glDeleteTextures(1, &paperMoreTexture_);
    glDeleteTextures(1, &ownPaperTexture_);
    glDeleteTextures(1, &curvesTexture_);
    glDeleteFramebuffers(kSmudgeCopies, carryFbo_);
    glDeleteTextures(kSmudgeCopies, carryTexture_);
    if (viewFbo_ != 0) {
        glDeleteFramebuffers(1, &viewFbo_);
        glDeleteTextures(1, &viewTexture_);
    }
    for (Layer& layer : layers_) {
        glDeleteFramebuffers(1, &layer.fbo);
        glDeleteTextures(1, &layer.texture);
        glDeleteTextures(1, &layer.adjustCurves);
        dropSketch(layer.buffers);
    }
    glDeleteFramebuffers(1, &shadowFbo_);
    glDeleteTextures(1, &shadowTexture_);
    for (auto* history : {&undo_, &redo_}) {
        for (HistoryEntry& entry : *history) dropHistory(entry);
    }
}

Renderer::Layer* Renderer::findLayer(int id) {
    for (Layer& layer : layers_) {
        if (layer.id == id) return &layer;
    }
    return nullptr;
}

void Renderer::createLayer(int id) {
    const GLint target = currentFramebuffer();
    resetState();
    Layer layer;
    layer.id = id;
    createTarget(width_, height_, layer.texture, layer.fbo);
    layers_.push_back(layer);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::createMask(int layerId, int maskId) {
    if (!findLayer(layerId)) return;
    const GLint target = currentFramebuffer();
    createLayer(maskId);
    setLayerMask(layerId, maskId, true);
    hideOutsideSelection(maskId);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::hideOutsideSelection(int id) {
    Layer* layer = findLayer(id);
    if (!layer || !selectionActive_) return;
    std::vector<uint8_t> pixels(static_cast<size_t>(width_) * height_ * 4, 0);
    for (size_t index = 0; index < selection_.size(); ++index) {
        pixels[index * 4 + 3] = 255 - selection_[index];
    }
    writeLayer(id, pixels.data());
    layer->dirtyArea = {0, 0, width_, height_};
}

void Renderer::setLayerMask(int id, int maskId, bool enabled) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    layer->maskId = maskId;
    layer->maskEnabled = enabled;
    if (Layer* mask = findLayer(maskId)) {
        mask->isMask = true;
        mask->visible = false;
    }
}

void Renderer::useHide(const Layer* layer, int unit, GLint useLocation) {
    Layer* mask = layer && layer->maskEnabled ? findLayer(layer->maskId) : nullptr;
    glUniform1f(useLocation, mask ? 1.0f : 0.0f);
    if (!mask) return;
    glActiveTexture(GL_TEXTURE0 + unit);
    glBindTexture(GL_TEXTURE_2D, mask->texture);
    glActiveTexture(GL_TEXTURE0);
}

void Renderer::bakeMask(Layer& layer) {
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
    glViewport(0, 0, width_, height_);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    glUseProgram(canvasProgram_);
    glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform4f(canvasSolid_, 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform1f(canvasOpacity_, 1.0f);
    useHide(&layer, kHideUnit, canvasUseHide_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, layer.texture);
    glBindVertexArray(canvasVao_);
    drawQuad(toCanvas);
    glBindVertexArray(0);
    glUniform1f(canvasUseHide_, 0.0f);
    replaceLayerFromShadow(layer);
    layer.maskId = 0;
}

void Renderer::applyMask(int id) {
    Layer* layer = findLayer(id);
    if (!layer || !findLayer(layer->maskId)) return;
    const GLint target = currentFramebuffer();
    resetState();
    pushFullHistory(*layer);
    layer->maskEnabled = true;
    bakeMask(*layer);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::deleteLayer(int id) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    glDeleteFramebuffers(1, &layer->fbo);
    glDeleteTextures(1, &layer->texture);
    glDeleteTextures(1, &layer->adjustCurves);
    dropSketch(layer->buffers);
    layers_.erase(layers_.begin() + (layer - layers_.data()));
    clearLayerHistory(id);
    if (activeLayer_ == id) activeLayer_ = 0;
}

void Renderer::clearLayerHistory(int id) {
    for (auto* history : {&undo_, &redo_}) {
        std::erase_if(*history, [&](HistoryEntry& entry) {
            if (entry.layer != id) return false;
            historyBytes_ -= entry.bytes();
            dropHistory(entry);
            return true;
        });
    }
}

void Renderer::duplicateLayer(int id, int newId) {
    Layer* source = findLayer(id);
    if (!source) return;
    const Layer settings = *source;
    const int index = static_cast<int>(source - layers_.data());
    const GLint target = currentFramebuffer();
    createLayer(newId);
    Layer* copy = findLayer(newId);
    copy->opacity = settings.opacity;
    copy->visible = settings.visible;
    copy->blend = settings.blend;
    copy->clip = settings.clip;
    copy->isMask = settings.isMask;
    copy->dirtyArea = {0, 0, width_, height_};
    copyRegion(settings.fbo, copy->fbo, {0, 0, width_, height_});
    if (settings.sketch) {
        copy->sketch = settings.sketch;
        refreshSketch(*copy);
    }
    moveLayer(newId, index + 1);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::mergeLayerDown(int id, int belowId) {
    Layer* upper = findLayer(id);
    Layer* lower = findLayer(belowId);
    if (!upper || !lower) return;
    const GLint target = currentFramebuffer();
    resetState();

    pushFullHistory(*lower);
    if (lower->sketch) {
        // What's merged is paint, so the layer under it becomes paint too, until undone.
        undo_.back().hasSketch = true;
        undo_.back().sketch = lower->sketch;
        lower->sketch.reset();
        dropSketch(lower->buffers);
    }
    if (lower->maskEnabled && findLayer(lower->maskId)) bakeMask(*lower);

    if (upper->adjustKind > 0) {
        const float wholeCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                       0,             0, 1, 0, -1, -1,            0, 1};
        glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
        glViewport(0, 0, width_, height_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, lower->texture);
        glBindVertexArray(canvasVao_);
        drawAdjustment(wholeCanvas, *upper, nullptr, AdjustStage::kMerge);
        glBindVertexArray(0);
        replaceLayerFromShadow(*lower);
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        return;
    }

    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    if (upper->clip) copyRegion(lower->fbo, shadowFbo_, {0, 0, width_, height_});
    glBindFramebuffer(GL_FRAMEBUFFER, lower->fbo);
    glViewport(0, 0, width_, height_);
    glUseProgram(canvasProgram_);
    glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform4f(canvasSolid_, 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform1f(canvasOpacity_, upper->opacity);
    glUniform1f(canvasUseClip_, upper->clip ? 1.0f : 0.0f);
    useHide(upper, kHideUnit, canvasUseHide_);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, shadowTexture_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, upper->texture);
    glBindVertexArray(canvasVao_);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    drawQuad(toCanvas);
    glDisable(GL_BLEND);
    glUniform1f(canvasUseClip_, 0.0f);
    glUniform1f(canvasUseHide_, 0.0f);
    glBindVertexArray(0);
    lower->dirtyArea = {0, 0, width_, height_};
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::readLayerThumbnail(int id, int width, int height, void* pixels) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    resetState();
    GLuint texture = 0;
    GLuint fbo = 0;
    createTarget(width, height, texture, fbo);
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glViewport(0, 0, width, height);
    glUseProgram(canvasProgram_);
    glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform4f(canvasSolid_, 0.0f, 0.0f, 0.0f, 0.0f);
    glUniform1f(canvasOpacity_, 1.0f);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glBindVertexArray(canvasVao_);
    drawQuad(toCanvas);
    glBindVertexArray(0);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glDeleteFramebuffers(1, &fbo);
    glDeleteTextures(1, &texture);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::pushHistory(HistoryEntry entry) {
    historyBytes_ += entry.bytes();
    undo_.push_back(std::move(entry));
    for (HistoryEntry& stale : redo_) {
        historyBytes_ -= stale.bytes();
        dropHistory(stale);
    }
    redo_.clear();
    while (historyBytes_ > kHistoryBudgetBytes && undo_.size() > 1) {
        historyBytes_ -= undo_.front().bytes();
        dropHistory(undo_.front());
        undo_.erase(undo_.begin());
    }
}

void Renderer::captureHistory(HistoryEntry& entry, GLuint fromFbo) {
    const Rect& rect = entry.rect;
    if (static_cast<int64_t>(rect.width()) * rect.height() >= kGpuHistoryPixels) {
        createTarget(rect.width(), rect.height(), entry.texture, entry.fbo);
        blitToHistory(fromFbo, entry.fbo, rect);
        return;
    }
    entry.pixels.resize(static_cast<size_t>(rect.width()) * rect.height() * 4);
    glBindFramebuffer(GL_FRAMEBUFFER, fromFbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(rect.left, rect.top, rect.width(), rect.height(), GL_RGBA, GL_UNSIGNED_BYTE,
                 entry.pixels.data());
}

void Renderer::dropHistory(HistoryEntry& entry) {
    if (entry.fbo == 0) return;
    glDeleteFramebuffers(1, &entry.fbo);
    glDeleteTextures(1, &entry.texture);
    entry.fbo = 0;
    entry.texture = 0;
}

bool Renderer::fillAt(int x, int y, const float* color) {
    if (isSketch(activeLayer_)) return false;
    Layer* layer = findLayer(activeLayer_);
    if (!layer || x < 0 || y < 0 || x >= width_ || y >= height_) return false;
    const GLint target = currentFramebuffer();
    const size_t size = static_cast<size_t>(width_) * height_;
    if (selectionActive_ && selection_[static_cast<size_t>(y) * width_ + x] == 0) return false;

    std::vector<uint8_t> reference(size * 4);
    readReference(reference);
    std::vector<uint8_t> mask;
    FillBounds box;
    if (!floodMask(reference.data(), width_, height_, x, y, 40, mask, &box)) return false;
    reference = {};

    box.left = std::max(0, box.left - 1);
    box.top = std::max(0, box.top - 1);
    box.right = std::min(width_, box.right + 1);
    box.bottom = std::min(height_, box.bottom + 1);

    // Grows one pixel so the fill reaches under a line's soft edge.
    for (int row = box.top; row < box.bottom; ++row) {
        for (int column = box.left; column < box.right; ++column) {
            const size_t index = static_cast<size_t>(row) * width_ + column;
            if (mask[index] != 0) continue;
            if ((column > 0 && mask[index - 1] == 1) || (column + 1 < width_ && mask[index + 1] == 1) ||
                (row > 0 && mask[index - width_] == 1) || (row + 1 < height_ && mask[index + width_] == 1)) {
                mask[index] = 2;
            }
        }
    }
    for (size_t index = 0; index < size; ++index) {
        mask[index] = mask[index] == 0 ? 0 : selectionActive_ ? selection_[index] : 255;
    }

    HistoryEntry entry;
    entry.layer = layer->id;
    entry.rect = {box.left, box.top, box.right, box.bottom};
    captureHistory(entry, layer->fbo);
    const Rect filled = entry.rect;
    pushHistory(std::move(entry));

    GLuint coverage = 0;
    glGenTextures(1, &coverage);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, coverage);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, width_, height_, 0, GL_RED, GL_UNSIGNED_BYTE, mask.data());

    resetState();
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glViewport(0, 0, width_, height_);
    glEnable(GL_SCISSOR_TEST);
    glScissor(filled.left, filled.top, filled.width(), filled.height());
    glUseProgram(fillProgram_);
    glUniformMatrix4fv(fillMatrix_, 1, GL_FALSE, toCanvas);
    glUniform2f(fillSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform3fv(fillColor_, 1, color);
    glBindVertexArray(canvasVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    glDisable(GL_SCISSOR_TEST);
    glDeleteTextures(1, &coverage);

    copyRegion(layer->fbo, shadowFbo_, filled);
    layer->dirtyArea = unite(layer->dirtyArea, filled);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

void Renderer::uploadSelection() {
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, stampMaskTexture_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width_, height_, GL_RED, GL_UNSIGNED_BYTE,
                    selection_.data());
    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, stampMaskTexture_);
    glActiveTexture(GL_TEXTURE0);
    selectionActive_ = true;
}

void Renderer::setSelectionPolygon(const float* points, int count, int mode) {
    if (count < 3) {
        if (mode == 0) clearSelection();
        return;
    }
    std::vector<uint8_t> shape;
    rasterizePolygon(points, count, width_, height_, shape);
    if (!selectionActive_) hardSelection_.clear();
    combineSelection(hardSelection_, shape, mode);
    refreshSelection();
}

void Renderer::readReference(std::vector<uint8_t>& pixels) {
    const Layer* source = referenceLayer_ != 0 ? findLayer(referenceLayer_) : nullptr;
    if (!source) {
        readComposite(width_, height_, pixels.data());
        return;
    }
    readLayer(source->id, pixels.data());
    // Premultiplied over white, so clear parts read as paper like the rest of the canvas.
    for (size_t i = 0; i + 3 < pixels.size(); i += 4) {
        const int clear = 255 - pixels[i + 3];
        for (int k = 0; k < 3; ++k) pixels[i + k] = static_cast<uint8_t>(std::min(255, pixels[i + k] + clear));
        pixels[i + 3] = 255;
    }
}

void Renderer::selectColorAt(int x, int y, int tolerance, int mode) {
    std::vector<uint8_t> reference(static_cast<size_t>(width_) * height_ * 4);
    readReference(reference);
    std::vector<uint8_t> shape;
    if (!floodMask(reference.data(), width_, height_, x, y, tolerance, shape, nullptr)) return;
    for (uint8_t& value : shape) value = value != 0 ? 255 : 0;
    if (!selectionActive_) hardSelection_.clear();
    combineSelection(hardSelection_, shape, mode);
    refreshSelection();
}

bool Renderer::selectionBounds(int* bounds) const {
    if (!selectionActive_ || hardSelection_.empty()) return false;
    int left = width_, top = height_, right = -1, bottom = -1;
    for (int y = 0; y < height_; ++y) {
        const uint8_t* row = hardSelection_.data() + static_cast<size_t>(y) * width_;
        for (int x = 0; x < width_; ++x) {
            if (row[x] == 0) continue;
            left = std::min(left, x);
            right = std::max(right, x + 1);
            top = std::min(top, y);
            bottom = std::max(bottom, y + 1);
        }
    }
    if (right < 0) return false;
    bounds[0] = left;
    bounds[1] = top;
    bounds[2] = right;
    bounds[3] = bottom;
    return true;
}

bool Renderer::selectLayer(int id, int mode) {
    if (!findLayer(id)) return false;
    const size_t count = static_cast<size_t>(width_) * height_;
    std::vector<uint8_t> pixels(count * 4);
    readLayer(id, pixels.data());
    std::vector<uint8_t> shape(count);
    bool drawn = false;
    for (size_t index = 0; index < count; ++index) {
        shape[index] = pixels[index * 4 + 3];
        drawn = drawn || shape[index] != 0;
    }
    if (!drawn) return false;
    if (!selectionActive_) hardSelection_.clear();
    combineSelection(hardSelection_, shape, mode);
    refreshSelection();
    return true;
}

void Renderer::refreshSelection() {
    if (hardSelection_.empty()) return;
    selection_ = hardSelection_;
    featherMask(selection_, width_, height_, selectionFeather_);
    uploadSelection();
}

void Renderer::clearSelection() {
    selectionActive_ = false;
    selection_.clear();
    hardSelection_.clear();
}

void Renderer::invertSelection() {
    if (!selectionActive_) return;
    for (uint8_t& value : hardSelection_) value = 255 - value;
    refreshSelection();
}

void Renderer::setSelectionFeather(int radius) {
    radius = std::clamp(radius, 0, 256);
    if (radius == selectionFeather_) return;
    selectionFeather_ = radius;
    if (selectionActive_) refreshSelection();
}

void Renderer::pushFullHistory(const Layer& layer, bool chained) {
    HistoryEntry entry;
    entry.layer = layer.id;
    entry.chained = chained;
    entry.rect = {0, 0, width_, height_};
    captureHistory(entry, layer.fbo);
    pushHistory(std::move(entry));
}

void Renderer::replaceLayerFromShadow(Layer& layer) {
    copyRegion(shadowFbo_, layer.fbo, {0, 0, width_, height_});
    if (layer.id != activeLayer_) {
        if (Layer* active = findLayer(activeLayer_)) {
            copyRegion(active->fbo, shadowFbo_, {0, 0, width_, height_});
        }
    }
    layer.dirtyArea = {0, 0, width_, height_};
}

void Renderer::copySelectionToLayer(int newId, bool cut) {
    Layer* source = findLayer(activeLayer_);
    if (!source) return;
    const int sourceId = source->id;
    const GLint target = currentFramebuffer();
    std::vector<uint8_t> pixels(static_cast<size_t>(width_) * height_ * 4);
    readLayer(sourceId, pixels.data());
    if (cut) pushFullHistory(*source);

    std::vector<uint8_t> copy(pixels.size());
    // Colors are premultiplied, so a soft edge scales all four channels.
    for (size_t index = 0; index < selection_.size(); ++index) {
        const int share = selection_[index];
        if (share == 0) continue;
        for (size_t channel = index * 4; channel < index * 4 + 4; ++channel) {
            const int value = pixels[channel];
            copy[channel] = static_cast<uint8_t>((value * share + 127) / 255);
            if (cut) pixels[channel] = static_cast<uint8_t>(value - copy[channel]);
        }
    }
    if (cut) {
        writeLayer(sourceId, pixels.data());
        findLayer(sourceId)->dirtyArea = {0, 0, width_, height_};
    }
    createLayer(newId);
    writeLayer(newId, copy.data());
    findLayer(newId)->dirtyArea = {0, 0, width_, height_};
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

bool Renderer::copyToClipboard(bool cut, bool merged) {
    Layer* source = findLayer(activeLayer_);
    if (!source || (cut && merged)) return false;
    const GLint target = currentFramebuffer();
    std::vector<uint8_t> pixels(static_cast<size_t>(width_) * height_ * 4);
    if (merged) {
        readComposite(width_, height_, pixels.data());
    } else {
        readLayer(source->id, pixels.data());
    }
    const bool selecting = selectionActive_ && selection_.size() == static_cast<size_t>(width_) * height_;
    Rect found{width_, height_, 0, 0};
    std::vector<uint8_t> copy(pixels.size());
    for (int y = 0; y < height_; ++y) {
        for (int x = 0; x < width_; ++x) {
            const size_t index = static_cast<size_t>(y) * width_ + x;
            const int share = selecting ? selection_[index] : 255;
            if (share == 0) continue;
            // Colors are premultiplied, so a soft edge scales all four channels.
            for (size_t channel = index * 4; channel < index * 4 + 4; ++channel) {
                copy[channel] = static_cast<uint8_t>((pixels[channel] * share + 127) / 255);
                if (cut) pixels[channel] = static_cast<uint8_t>(pixels[channel] - copy[channel]);
            }
            if (copy[index * 4 + 3] == 0) continue;
            found.left = std::min(found.left, x);
            found.top = std::min(found.top, y);
            found.right = std::max(found.right, x + 1);
            found.bottom = std::max(found.bottom, y + 1);
        }
    }
    if (found.empty()) {
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        return false;
    }
    if (cut) {
        pushFullHistory(*source);
        writeLayer(source->id, pixels.data());
        source->dirtyArea = {0, 0, width_, height_};
        if (source->id == activeLayer_) setActiveLayer(source->id);
    }
    // Keeps only the part that has paint, so a small copy stays small.
    clipboardRect_ = found;
    clipboard_.assign(static_cast<size_t>(found.width()) * found.height() * 4, 0);
    for (int y = found.top; y < found.bottom; ++y) {
        std::copy_n(copy.begin() + (static_cast<size_t>(y) * width_ + found.left) * 4, found.width() * 4,
                    clipboard_.begin() + static_cast<size_t>(y - found.top) * found.width() * 4);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

bool Renderer::pasteClipboard(int newId) {
    if (clipboard_.empty()) return false;
    const GLint target = currentFramebuffer();
    createLayer(newId);
    placePixels(newId, clipboardRect_, clipboard_.data(), false);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

void Renderer::setGradientPreview(bool active, const float* points, const float* color) {
    gradientActive_ = active;
    if (active) {
        std::memcpy(gradientPointValues_, points, sizeof(gradientPointValues_));
        std::memcpy(gradientColorValues_, color, sizeof(gradientColorValues_));
    }
}

void Renderer::drawGradient(const float* matrix) {
    glUseProgram(gradientProgram_);
    glUniformMatrix4fv(gradientMatrix_, 1, GL_FALSE, matrix);
    glUniform2f(gradientSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform4fv(gradientPoints_, 1, gradientPointValues_);
    glUniform3fv(gradientColor_, 1, gradientColorValues_);
    glUniform1f(gradientUseMask_, selectionActive_ ? 1.0f : 0.0f);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glBindVertexArray(canvasVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    glDisable(GL_BLEND);
}

void Renderer::commitGradient() {
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !gradientActive_) return;
    const GLint target = currentFramebuffer();
    resetState();
    pushFullHistory(*layer);
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glViewport(0, 0, width_, height_);
    drawGradient(toCanvas);
    copyRegion(layer->fbo, shadowFbo_, {0, 0, width_, height_});
    layer->dirtyArea = {0, 0, width_, height_};
    gradientActive_ = false;
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::setAdjustment(bool active, const float* values) {
    adjustActive_ = active;
    if (active) std::memcpy(adjustment_, values, sizeof(adjustment_));
}

void Renderer::commitAdjustment(bool chained) {
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !adjustActive_) return;
    const GLint target = currentFramebuffer();
    resetState();
    pushFullHistory(*layer, chained);
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
    glViewport(0, 0, width_, height_);
    glUseProgram(adjustProgram_);
    glUniformMatrix4fv(adjustMatrix_, 1, GL_FALSE, toCanvas);
    glUniform2f(adjustSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform3fv(adjustValues_, 1, adjustment_);
    glUniform3fv(adjustCurve_, 1, adjustment_ + 3);
    glUniform1f(adjustUseMask_, selectionActive_ ? 1.0f : 0.0f);
    glUniform1f(adjustUseHide_, 0.0f);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glBindVertexArray(canvasVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    copyRegion(shadowFbo_, layer->fbo, {0, 0, width_, height_});
    layer->dirtyArea = {0, 0, width_, height_};
    adjustActive_ = false;
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::setFilter(bool active, int kind, const float* values, const float* color) {
    filterActive_ = active;
    if (!active) return;
    filterKind_ = kind;
    std::memcpy(filterValues_, values, sizeof(filterValues_));
    std::memcpy(filterColor_, color, sizeof(filterColor_));
}

void Renderer::setCurves(const uint8_t* table) {
    glActiveTexture(GL_TEXTURE0 + kCurvesUnit);
    glBindTexture(GL_TEXTURE_2D, curvesTexture_);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 256, 1, GL_RGBA, GL_UNSIGNED_BYTE, table);
    glActiveTexture(GL_TEXTURE0);
}

void Renderer::setLayerAdjustment(int id, int kind, const float* values, const float* color,
                                  const uint8_t* table) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    layer->adjustKind = kind;
    if (kind <= 0) return;
    std::memcpy(layer->adjustValues, values, sizeof(layer->adjustValues));
    std::memcpy(layer->adjustColor, color, sizeof(layer->adjustColor));
    if (!table) return;
    glActiveTexture(GL_TEXTURE0 + kCurvesUnit);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    if (layer->adjustCurves == 0) {
        glGenTextures(1, &layer->adjustCurves);
        glBindTexture(GL_TEXTURE_2D, layer->adjustCurves);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 256, 1, 0, GL_RGBA, GL_UNSIGNED_BYTE, table);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    } else {
        glBindTexture(GL_TEXTURE_2D, layer->adjustCurves);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 256, 1, GL_RGBA, GL_UNSIGNED_BYTE, table);
    }
    // The Curves filter's own preview expects its table here.
    glBindTexture(GL_TEXTURE_2D, curvesTexture_);
    glActiveTexture(GL_TEXTURE0);
}

bool Renderer::hasAdjustments() const {
    return std::any_of(layers_.begin(), layers_.end(), [](const Layer& layer) {
        return layer.adjustKind > 0 && layer.visible && !layer.isMask;
    });
}

// Draws an adjustment layer over what it recolors, which is bound to texture 0 when merging. Its own
// pixels, and those of the base it clips to, say where it shows.
void Renderer::drawAdjustment(const float* matrix, const Layer& layer, const Layer* base,
                              AdjustStage stage) {
    int origin[2] = {0, 0};
    if (stage != AdjustStage::kMerge) copyBelow(origin);
    glUseProgram(effectProgram_);
    glUniformMatrix4fv(effectMatrix_, 1, GL_FALSE, matrix);
    glUniform2f(effectSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform1i(effectKind_, layer.adjustKind);
    glUniform4fv(effectValues_, 1, layer.adjustValues);
    glUniform4fv(effectMore_, 1, layer.adjustValues + 4);
    glUniform3fv(effectColor_, 1, layer.adjustColor);
    glUniform1i(effectStage_, static_cast<int>(stage));
    glUniform1f(effectOpacity_, layer.opacity);
    glUniform2f(effectDestOrigin_, static_cast<float>(origin[0]), static_cast<float>(origin[1]));
    glUniform1f(effectUseClip_, base ? 1.0f : 0.0f);
    useHide(base, kClipHideUnit, effectUseClipHide_);
    if (base) {
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, base->texture);
    }
    if (layer.adjustCurves != 0) {
        glActiveTexture(GL_TEXTURE0 + kCurvesUnit);
        glBindTexture(GL_TEXTURE_2D, layer.adjustCurves);
    }
    glActiveTexture(GL_TEXTURE0 + kHideUnit);
    glBindTexture(GL_TEXTURE_2D, layer.texture);
    glDisable(GL_BLEND);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    // WebGL refuses to paint on a layer whose texture stays bound.
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE0 + kCurvesUnit);
    glBindTexture(GL_TEXTURE_2D, curvesTexture_);
    glActiveTexture(GL_TEXTURE0);
    glUniform1i(effectStage_, 0);
}

// Copies what's drawn so far, so a shader can blend with it.
void Renderer::copyBelow(int* origin) {
    GLint viewport[4];
    glGetIntegerv(GL_VIEWPORT, viewport);
    glActiveTexture(GL_TEXTURE0 + kDestUnit);
    glBindTexture(GL_TEXTURE_2D, destTexture_);
    glCopyTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, viewport[0], viewport[1], viewport[2], viewport[3], 0);
    glActiveTexture(GL_TEXTURE0);
    origin[0] = viewport[0];
    origin[1] = viewport[1];
}

void Renderer::readAdjustedLayer(int id, int width, int height, bool clipped, void* pixels) {
    Layer* layer = findLayer(id);
    if (!layer || layer->adjustKind <= 0) return;
    const bool visible = layer->visible;
    const float opacity = layer->opacity;
    // The layer it becomes carries its own opacity and whether it shows.
    layer->visible = true;
    layer->opacity = 1.0f;
    paintedAdjustment_ = id;
    paintClipped_ = clipped;
    readComposite(width, height, pixels);
    paintedAdjustment_ = 0;
    layer->visible = visible;
    layer->opacity = opacity;
}

void Renderer::useFilter(const float* matrix, bool preview, const Layer& layer) {
    glUseProgram(effectProgram_);
    glUniformMatrix4fv(effectMatrix_, 1, GL_FALSE, matrix);
    glUniform2f(effectSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform1i(effectKind_, filterKind_);
    glUniform4fv(effectValues_, 1, filterValues_);
    glUniform4fv(effectMore_, 1, filterValues_ + 4);
    glActiveTexture(GL_TEXTURE0 + kPaperUnit);
    glBindTexture(GL_TEXTURE_2D, paperTexture_);
    glActiveTexture(GL_TEXTURE0);
    glUniform3fv(effectColor_, 1, filterColor_);
    glUniform1f(effectUseMask_, selectionActive_ ? 1.0f : 0.0f);
    if (preview) {
        useHide(&layer, kHideUnit, effectUseHide_);
    } else {
        glUniform1f(effectUseHide_, 0.0f);
    }
}

void Renderer::commitFilter() {
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !filterActive_) return;
    const GLint target = currentFramebuffer();
    resetState();
    pushFullHistory(*layer);
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
    glViewport(0, 0, width_, height_);
    useFilter(toCanvas, false, *layer);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glBindVertexArray(canvasVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
    copyRegion(shadowFbo_, layer->fbo, {0, 0, width_, height_});
    layer->dirtyArea = {0, 0, width_, height_};
    filterActive_ = false;
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::drawSelectionTint(const float* matrix) {
    if (!selectionActive_ || !showSelectionTint_) return;
    glUseProgram(canvasProgram_);
    glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
    glUniform4fv(canvasTint_, 1, kTint);
    glBindVertexArray(canvasVao_);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    drawQuad(matrix);
    glDisable(GL_BLEND);
    glBindVertexArray(0);
    glUniform4f(canvasTint_, 0.0f, 0.0f, 0.0f, 0.0f);
}

void Renderer::setLayerTransform(int id, const float* transform) {
    previewLayer_ = id;
    if (id != 0) viewToMatrix(transform, previewTransform_);
}

void Renderer::commitLayerTransform() {
    Layer* layer = findLayer(previewLayer_);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    resetState();
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    float matrix[16];
    multiply(toCanvas, previewTransform_, matrix);
    // A layer's mask moves with it, and one undo brings both back.
    Layer* mask = findLayer(layer->maskId);
    for (Layer* moved : {mask, layer}) {
        if (!moved) continue;
        pushFullHistory(*moved, moved == layer && mask != nullptr);
        glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
        glViewport(0, 0, width_, height_);
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        glClear(GL_COLOR_BUFFER_BIT);
        glUseProgram(canvasProgram_);
        glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
        glUniform4f(canvasSolid_, 0.0f, 0.0f, 0.0f, 0.0f);
        glUniform1f(canvasOpacity_, 1.0f);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, moved->texture);
        glBindVertexArray(canvasVao_);
        drawQuad(matrix);
        glBindVertexArray(0);
        replaceLayerFromShadow(*moved);
    }
    previewLayer_ = 0;
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::beginLiquify(int id) {
    if (!findLayer(id)) return;
    liquifyLayer_ = id;
    liquify_ = std::make_unique<LiquifyMesh>(width_, height_,
                                             std::max(1, std::max(width_, height_) / kLiquifyCells));
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, liquifyIndices_);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER,
                 static_cast<GLsizeiptr>(liquify_->indices().size() * sizeof(uint32_t)),
                 liquify_->indices().data(), GL_STATIC_DRAW);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    liquifyDirty_ = true;
}

void Renderer::liquifyDab(float fromX, float fromY, float toX, float toY, float radius,
                          float strength, LiquifyMode mode) {
    if (!liquify_) return;
    liquify_->dab(fromX, fromY, toX, toY, radius, strength, mode,
                  selectionActive_ ? selection_.data() : nullptr);
    liquifyDirty_ = true;
}

void Renderer::drawLiquify(const float* matrix, float opacity, bool clipped, const Layer& layer) {
    glUseProgram(liquifyProgram_);
    glUniform1f(liquifyMatte_, blendMatte_);
    glUniformMatrix4fv(liquifyMatrix_, 1, GL_FALSE, matrix);
    glUniform1f(liquifyOpacity_, opacity);
    glUniform1f(liquifyUseClip_, clipped ? 1.0f : 0.0f);
    useHide(&layer, kHideUnit, liquifyUseHide_);
    glUniform1f(liquifyUseClipHide_, 0.0f);
    glBindVertexArray(liquifyVao_);
    glBindBuffer(GL_ARRAY_BUFFER, liquifyVertices_);
    if (liquifyDirty_) {
        glBufferData(GL_ARRAY_BUFFER,
                     static_cast<GLsizeiptr>(liquify_->vertices().size() * sizeof(float)),
                     liquify_->vertices().data(), GL_STREAM_DRAW);
        liquifyDirty_ = false;
    }
    glDrawElements(GL_TRIANGLES, static_cast<GLsizei>(liquify_->indices().size()), GL_UNSIGNED_INT,
                   nullptr);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
}

void Renderer::warpLayer(Layer& layer, bool chained) {
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    pushFullHistory(layer, chained);
    glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
    glViewport(0, 0, width_, height_);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, layer.texture);
    Layer plain;
    drawLiquify(toCanvas, 1.0f, false, plain);
    replaceLayerFromShadow(layer);
}

void Renderer::commitLiquify() {
    Layer* layer = findLayer(liquifyLayer_);
    if (!layer || !liquify_) return;
    const GLint target = currentFramebuffer();
    resetState();
    Layer* mask = findLayer(layer->maskId);
    if (mask) warpLayer(*mask, false);
    warpLayer(*layer, mask != nullptr);
    cancelLiquify();
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::warp(const float* box, const float* controls) {
    if (!liquify_) return;
    liquify_->warp(box, controls);
    liquifyDirty_ = true;
}

bool Renderer::layerBounds(int id, int* box) {
    if (!findLayer(id)) return false;
    std::vector<uint8_t> pixels(static_cast<size_t>(width_) * height_ * 4);
    readLayer(id, pixels.data());
    int left = width_, top = height_, right = -1, bottom = -1;
    for (int y = 0; y < height_; ++y) {
        const uint8_t* row = pixels.data() + static_cast<size_t>(y) * width_ * 4;
        for (int x = 0; x < width_; ++x) {
            if (row[x * 4 + 3] == 0) continue;
            left = std::min(left, x);
            right = std::max(right, x + 1);
            top = std::min(top, y);
            bottom = std::max(bottom, y + 1);
        }
    }
    if (right < 0) return false;
    box[0] = left;
    box[1] = top;
    box[2] = right;
    box[3] = bottom;
    return true;
}

void Renderer::cancelLiquify() {
    liquify_.reset();
    liquifyLayer_ = 0;
}

bool Renderer::fillPolygon(const float* points, int count, const float* color, float opacity,
                           bool erase, bool alphaLock) {
    if (isSketch(activeLayer_)) return false;
    Layer* layer = findLayer(activeLayer_);
    if (!layer || count < 3) return false;
    const GLint target = currentFramebuffer();
    std::vector<uint8_t> coverage(static_cast<size_t>(width_) * height_, 0);
    FillBounds box{width_, height_, 0, 0};
    polygonCoverage(points, count, width_, height_, coverage, box);
    std::vector<float> copy(static_cast<size_t>(count) * 2);
    for (const Mirror& mirror : mirrors_) {
        for (int i = 0; i < count; ++i) {
            const float x = points[i * 2];
            const float y = points[i * 2 + 1];
            copy[i * 2] = mirror.a * x + mirror.b * y + mirror.c;
            copy[i * 2 + 1] = mirror.d * x + mirror.e * y + mirror.f;
        }
        polygonCoverage(copy.data(), count, width_, height_, coverage, box);
    }
    if (box.right <= box.left || box.bottom <= box.top) return false;

    const Rect rect{box.left, box.top, box.right, box.bottom};
    HistoryEntry entry;
    entry.layer = layer->id;
    entry.rect = rect;
    entry.pixels.resize(static_cast<size_t>(rect.width()) * rect.height() * 4);
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(rect.left, rect.top, rect.width(), rect.height(), GL_RGBA, GL_UNSIGNED_BYTE,
                 entry.pixels.data());
    std::vector<uint8_t> pixels = entry.pixels;
    size_t offset = 0;
    for (int y = rect.top; y < rect.bottom; ++y) {
        for (int x = rect.left; x < rect.right; ++x, offset += 4) {
            const size_t index = static_cast<size_t>(y) * width_ + x;
            float amount = coverage[index] / 255.0f * opacity;
            if (selectionActive_) amount *= selection_[index] / 255.0f;
            if (amount <= 0.0f) continue;
            uint8_t* pixel = pixels.data() + offset;
            const float keep = 1.0f - amount;
            const float alpha = pixel[3] / 255.0f;
            for (int channel = 0; channel < 3; ++channel) {
                float value = pixel[channel] * keep;
                if (!erase) value += color[channel] * 255.0f * amount * (alphaLock ? alpha : 1.0f);
                pixel[channel] = static_cast<uint8_t>(std::min(value + 0.5f, 255.0f));
            }
            if (erase) {
                pixel[3] = static_cast<uint8_t>(pixel[3] * keep + 0.5f);
            } else if (!alphaLock) {
                pixel[3] = static_cast<uint8_t>(std::min(pixel[3] * keep + 255.0f * amount + 0.5f, 255.0f));
            }
        }
    }
    pushHistory(std::move(entry));
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glTexSubImage2D(GL_TEXTURE_2D, 0, rect.left, rect.top, rect.width(), rect.height(), GL_RGBA,
                    GL_UNSIGNED_BYTE, pixels.data());
    copyRegion(layer->fbo, shadowFbo_, rect);
    layer->dirtyArea = unite(layer->dirtyArea, rect);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

void Renderer::setViewOptions(int mode, int guide) {
    viewMode_ = mode;
    guide_ = guide;
}

void Renderer::setFrames(const float* values, int count) {
    frames_.assign(values, values + count);
}

void Renderer::setSymmetry(int mode, float x, float y) {
    symmetry_ = mode;
    symmetryX_ = x;
    symmetryY_ = y;
    mirrors_ = symmetryMirrors(mode, x, y);
}

void Renderer::setPerspective(const float* points, int count) {
    perspective_.assign(points, points + count * 2);
}

void Renderer::setFigureGuide(float top, float bottom, float divisions) {
    figureTop_ = top;
    figureBottom_ = bottom;
    figureDivisions_ = divisions;
}

void Renderer::appendLine(float x1, float y1, float x2, float y2) {
    constexpr float kHalfWidth = 2.0f;
    const float length = std::max(std::hypot(x2 - x1, y2 - y1), 1.0f);
    const float nx = -(y2 - y1) / length * kHalfWidth;
    const float ny = (x2 - x1) / length * kHalfWidth;
    const float corners[6][2] = {{x1 - nx, y1 - ny}, {x2 - nx, y2 - ny}, {x2 + nx, y2 + ny},
                                 {x1 - nx, y1 - ny}, {x2 + nx, y2 + ny}, {x1 + nx, y1 + ny}};
    for (const auto& corner : corners) {
        vertices_.insert(vertices_.end(), {corner[0], corner[1], 0.0f, 0.0f, 0.55f, 1.0f, 0.0f, 1.0f});
    }
}

void Renderer::drawPerspective(const float* matrix) {
    constexpr int kRays = 36;
    constexpr float kPi = 3.14159265f;
    static constexpr float kColors[3][3] = {{0.85f, 0.35f, 0.19f},
                                            {0.11f, 0.62f, 0.46f},
                                            {0.33f, 0.29f, 0.72f}};
    const int count = static_cast<int>(perspective_.size() / 2);
    if (count == 0 && figureDivisions_ <= 0.0f && symmetry_ == 0 && guide_ != kIsometricGuide) return;
    const float reach = (width_ + height_) * 3.0f;

    glUseProgram(stampProgram_);
    glUniformMatrix4fv(stampMatrix_, 1, GL_FALSE, matrix);
    glUniform1f(stampHardness_, 1.0f);
    glUniform1f(stampGrain_, 0.0f);
    glUniform1f(stampUseMask_, 0.0f);
    glUniform1f(stampUseTip_, 0.0f);
    // The last brush may have been wet, on paper, or a clone; lines are plain.
    glUniform1f(stampUseClone_, 0.0f);
    glUniform1f(stampPaperDepth_, 0.0f);
    glUniform1f(stampRough_, 0.0f);
    glUniform1f(stampWet_, 0.0f);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glBindVertexArray(vao_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    for (int point = 0; point < count; ++point) {
        const float x = perspective_[point * 2];
        const float y = perspective_[point * 2 + 1];
        vertices_.clear();
        for (int ray = 0; ray < kRays; ++ray) {
            const float angle = ray * 2.0f * kPi / kRays;
            appendLine(x, y, x + std::cos(angle) * reach, y + std::sin(angle) * reach);
        }
        if (point < 2) appendLine(x - reach, y, x + reach, y);
        glUniform3fv(stampColor_, 1, kColors[point % 3]);
        glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)),
                     vertices_.data(), GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    }
    if (figureDivisions_ > 0.0f) {
        vertices_.clear();
        const float step = (figureBottom_ - figureTop_) / figureDivisions_;
        for (int line = 0; line <= static_cast<int>(figureDivisions_); ++line) {
            const float y = figureTop_ + step * line;
            appendLine(0.0f, y, static_cast<float>(width_), y);
        }
        appendLine(0.0f, figureBottom_, static_cast<float>(width_), figureBottom_);
        glUniform3fv(stampColor_, 1, kColors[1]);
        glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)),
                     vertices_.data(), GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    }
    if (guide_ == kIsometricGuide) {
        vertices_.clear();
        const float w = static_cast<float>(width_);
        const float h = static_cast<float>(height_);
        const float spacing = h / 12.0f;
        const float rise = w * 0.57735f;  // How far a 30 degree line climbs across the canvas.
        for (float y = -rise; y < h + rise; y += spacing) {
            appendLine(0.0f, y, w, y + rise);
            appendLine(0.0f, y, w, y - rise);
        }
        for (float x = 0.0f; x < w; x += spacing * 0.866f) appendLine(x, 0.0f, x, h);
        glUniform3fv(stampColor_, 1, kColors[2]);
        glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)),
                     vertices_.data(), GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    }
    if (symmetry_ != 0) {
        vertices_.clear();
        const float x = symmetryX_;
        const float y = symmetryY_;
        if (symmetry_ != 2) appendLine(x, y - reach, x, y + reach);
        if (symmetry_ != 1) appendLine(x - reach, y, x + reach, y);
        if (symmetry_ == 4) {
            appendLine(x - reach, y - reach, x + reach, y + reach);
            appendLine(x - reach, y + reach, x + reach, y - reach);
        }
        glUniform3fv(stampColor_, 1, kColors[0]);
        glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)),
                     vertices_.data(), GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    }
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
    glDisable(GL_BLEND);
}

void Renderer::fillCanvasRect(const float* matrix, float x, float y, float width, float height) {
    const float place[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, x, y, 0, 1};
    float placed[16];
    multiply(matrix, place, placed);
    glUniform2f(canvasSize_, width, height);
    drawQuad(placed);
}

void Renderer::drawGuides(const float* matrix) {
    if (guide_ == 0 || guide_ == kIsometricGuide) return;
    constexpr float kLine = 4.0f;
    const float w = static_cast<float>(width_);
    const float h = static_cast<float>(height_);
    std::vector<float> columns;
    std::vector<float> rows;
    if (guide_ == 1) {
        columns = {1.0f / 3.0f, 2.0f / 3.0f};
        rows = columns;
    } else if (guide_ == 2) {
        columns = {0.382f, 0.618f};
        rows = columns;
    } else if (guide_ == 3) {
        for (int i = 1; i < 8; ++i) columns.push_back(i / 8.0f);
        rows = columns;
    } else if (guide_ == kViewsGuide) {
        columns = {0.25f, 0.5f, 0.75f};
    }
    glUseProgram(canvasProgram_);
    glUniform4f(canvasSolid_, 0.55f, 0.23f, 0.12f, 0.65f);
    glBindVertexArray(canvasVao_);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    for (const float column : columns) fillCanvasRect(matrix, column * w, 0.0f, kLine, h);
    for (const float row : rows) fillCanvasRect(matrix, 0.0f, row * h, w, kLine);
    if (guide_ == kFramesGuide) {
        for (size_t i = 0; i + 3 < frames_.size(); i += 4) {
            const float left = frames_[i];
            const float top = frames_[i + 1];
            const float wide = frames_[i + 2] - left;
            const float tall = frames_[i + 3] - top;
            fillCanvasRect(matrix, left, top, wide, kLine);
            fillCanvasRect(matrix, left, top + tall, wide, kLine);
            fillCanvasRect(matrix, left, top, kLine, tall);
            fillCanvasRect(matrix, left + wide, top, kLine, tall);
        }
    }
    glDisable(GL_BLEND);
    glBindVertexArray(0);
}

void Renderer::drawScene(const float* matrix, int bufferWidth, int bufferHeight,
                         const std::vector<Stamp>* stamps) {
    if (viewMode_ == 0) {
        drawCanvas(matrix);
        if (stamps) drawStamps(*stamps, matrix);
        drawGuides(matrix);
        drawPerspective(matrix);
        drawSketchGuide(matrix, bufferWidth);
        return;
    }
    const GLint target = currentFramebuffer();
    if (viewWidth_ != bufferWidth || viewHeight_ != bufferHeight) {
        if (viewFbo_ != 0) {
            glDeleteFramebuffers(1, &viewFbo_);
            glDeleteTextures(1, &viewTexture_);
        }
        const GLboolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        glDisable(GL_SCISSOR_TEST);
        createTarget(bufferWidth, bufferHeight, viewTexture_, viewFbo_);
        if (scissor) glEnable(GL_SCISSOR_TEST);
        viewWidth_ = bufferWidth;
        viewHeight_ = bufferHeight;
    }
    glBindFramebuffer(GL_FRAMEBUFFER, viewFbo_);
    glClearColor(kBackground[0], kBackground[1], kBackground[2], 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    drawCanvas(matrix);
    if (stamps) drawStamps(*stamps, matrix);

    glBindFramebuffer(GL_FRAMEBUFFER, target);
    glUseProgram(filterProgram_);
    glUniform1i(filterMode_, viewMode_);
    // The flat part of the view matrix, turned around, and then as a share of the canvas.
    const float a = matrix[0], b = matrix[4], c = matrix[1], d = matrix[5];
    const float turn = a * d - b * c;
    const float inverse = turn != 0.0f ? 1.0f / turn : 0.0f;
    const float wide = inverse / static_cast<float>(width_), tall = inverse / static_cast<float>(height_);
    const float toCanvas[9] = {
        d * wide, -c * tall, 0.0f,
        -b * wide, a * tall, 0.0f,
        (b * matrix[13] - d * matrix[12]) * wide, (c * matrix[12] - a * matrix[13]) * tall, 1.0f,
    };
    glUniformMatrix3fv(filterToCanvas_, 1, GL_FALSE, toCanvas);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, viewTexture_);
    glBindVertexArray(canvasVao_);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindVertexArray(0);
#ifdef __EMSCRIPTEN__
    // WebGL refuses any draw into viewFbo_ while its texture stays bound, even to an unused
    // sampler, so the next frame's paper would go missing.
    glBindTexture(GL_TEXTURE_2D, 0);
#endif
    drawGuides(matrix);
    drawPerspective(matrix);
    drawSketchGuide(matrix, bufferWidth);
}

void Renderer::setActiveLayer(int id) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    activeLayer_ = id;
    copyRegion(layer->fbo, shadowFbo_, {0, 0, width_, height_});
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::setLayerProperties(int id, float opacity, bool visible, BlendMode blend,
                                  bool clip) {
    if (Layer* layer = findLayer(id)) {
        layer->opacity = opacity;
        layer->visible = visible;
        layer->blend = blend;
        layer->clip = clip;
    }
}

void Renderer::moveLayer(int id, int index) {
    Layer* found = findLayer(id);
    if (!found || index < 0 || index >= static_cast<int>(layers_.size())) return;
    const Layer layer = *found;
    layers_.erase(layers_.begin() + (found - layers_.data()));
    layers_.insert(layers_.begin() + index, layer);
}

void Renderer::setLayerOrder(const int* ids, int count) {
    std::vector<Layer> ordered;
    ordered.reserve(layers_.size());
    for (int i = 0; i < count; ++i) {
        if (Layer* layer = findLayer(ids[i])) ordered.push_back(*layer);
    }
    for (const Layer& layer : layers_) {
        if (std::find(ids, ids + count, layer.id) != ids + count) continue;
        ordered.push_back(layer);
        ordered.back().visible = false;
    }
    layers_ = std::move(ordered);
}

void Renderer::markLayerDirty(int id) {
    if (Layer* layer = findLayer(id)) layer->dirtyArea = {0, 0, width_, height_};
}

Rect Renderer::takeLayerDirty(int id) {
    Layer* layer = findLayer(id);
    if (!layer) return {};
    const Rect area = layer->dirtyArea;
    layer->dirtyArea = {};
    return area;
}

void Renderer::readLayerRegion(int id, const Rect& rect, void* pixels) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(rect.left, rect.top, rect.width(), rect.height(), GL_RGBA, GL_UNSIGNED_BYTE,
                 pixels);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::clearLayerPixels(int id) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    resetState();
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glViewport(0, 0, width_, height_);
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    layer->dirtyArea = {0, 0, width_, height_};
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::placePixels(int id, const Rect& rect, const void* pixels, bool history) {
    Layer* layer = findLayer(id);
    if (!layer || rect.empty()) return;
    const GLint target = currentFramebuffer();
    resetState();
    if (history) pushFullHistory(*layer);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glTexSubImage2D(GL_TEXTURE_2D, 0, rect.left, rect.top, rect.width(), rect.height(), GL_RGBA,
                    GL_UNSIGNED_BYTE, pixels);
    layer->dirtyArea = unite(layer->dirtyArea, rect);
    if (id == activeLayer_) setActiveLayer(id);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::readLayer(int id, void* pixels) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    const GLint target = currentFramebuffer();
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, width_, height_, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::writeLayer(int id, const void* pixels) {
    Layer* layer = findLayer(id);
    if (!layer) return;
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width_, height_, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    if (id == activeLayer_) setActiveLayer(id);
}

Rect Renderer::bounds(const std::vector<Stamp>& stamps) const {
    if (stamps.empty()) return {};
    float left = stamps[0].x, top = stamps[0].y, right = left, bottom = top;
    for (const Stamp& stamp : stamps) {
        const float reach = std::max(stamp.radiusX, stamp.radiusY) * 1.2f + 2.0f;
        left = std::min(left, stamp.x - reach);
        top = std::min(top, stamp.y - reach);
        right = std::max(right, stamp.x + reach);
        bottom = std::max(bottom, stamp.y + reach);
    }
    return {std::clamp(static_cast<int>(std::floor(left)), 0, width_),
            std::clamp(static_cast<int>(std::floor(top)), 0, height_),
            std::clamp(static_cast<int>(std::ceil(right)), 0, width_),
            std::clamp(static_cast<int>(std::ceil(bottom)), 0, height_)};
}

void Renderer::drawStamps(const std::vector<Stamp>& stamps, const float* matrix) {
    if (stamps.empty()) return;
    static constexpr float kCorners[6][2] = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};
    vertices_.clear();
    vertices_.reserve(stamps.size() * 6 * kStampFloats);
    for (const Stamp& stamp : stamps) {
        const float cosine = std::cos(stamp.angle);
        const float sine = std::sin(stamp.angle);
        for (const auto& corner : kCorners) {
            // The quad is slightly oversized so the anti-aliased edge is not clipped.
            const float localX = corner[0] * 1.2f;
            const float localY = corner[1] * 1.2f;
            const float offsetX = localX * stamp.radiusX;
            const float offsetY = localY * stamp.radiusY;
            vertices_.push_back(stamp.x + offsetX * cosine - offsetY * sine);
            vertices_.push_back(stamp.y + offsetX * sine + offsetY * cosine);
            vertices_.push_back(localX);
            vertices_.push_back(localY);
            vertices_.push_back(stamp.alpha);
            vertices_.push_back(stamp.shade);
            vertices_.push_back(stamp.hue);
            vertices_.push_back(stamp.pressure);
        }
    }
    glUseProgram(stampProgram_);
    glUniformMatrix4fv(stampMatrix_, 1, GL_FALSE, matrix);
    glUniform3fv(stampColor_, 1, brush_.color);
    glUniform1f(stampHardness_, brush_.hardness);
    glUniform1f(stampGrain_, brush_.grain);
    glUniform1f(stampUseMask_, maskStamps_ ? 1.0f : 0.0f);
    glUniform1f(stampUseTip_, brush_.tip.empty() ? 0.0f : 1.0f);
    glUniform1f(stampSpacing_, std::clamp(brush_.shape.spacingRatio, 0.01f, 1.0f));
    const bool cloning = cloning_ && !brush_.eraser;
    glUniform1f(stampUseClone_, cloning ? 1.0f : 0.0f);
    const bool onPaper = brush_.paper > 0 && brush_.paperDepth > 0.0f;
    glUniform1f(stampPaperDepth_, onPaper ? brush_.paperDepth : 0.0f);
    const int channel = (brush_.paper - 1) % 4;
    glUniform4f(stampPaperKind_, channel == 0, channel == 1, channel == 2, channel == 3);
    glUniform1f(stampPaperSet_, brush_.paper > 4 ? 1.0f : 0.0f);
    glUniform1f(stampPaperScale_, std::clamp(brush_.paperScale, 0.25f, 4.0f));
    glUniform1f(stampRough_, std::clamp(brush_.rough, 0.0f, 1.0f));
    // A bigger brush tears in bigger pieces.
    glUniform1f(stampRoughSize_, 1100.0f * std::clamp(brush_.diameter / 90.0f, 0.3f, 3.0f));
    if (onPaper || brush_.grain > 0.0f || brush_.rough > 0.0f) {
        glActiveTexture(GL_TEXTURE0 + kPaperMoreUnit);
        glBindTexture(GL_TEXTURE_2D, brush_.paper == kOwnPaper ? ownPaperTexture_ : paperMoreTexture_);
        glActiveTexture(GL_TEXTURE0 + kPaperUnit);
        glBindTexture(GL_TEXTURE_2D, paperTexture_);
        glActiveTexture(GL_TEXTURE0);
    }
    glUniform1f(stampWet_, carrying_ ? brush_.wet : 0.0f);
    if (cloning) {
        glUniform2f(glGetUniformLocation(stampProgram_, "uCloneOffset"), cloneOffset_[0], cloneOffset_[1]);
        glActiveTexture(GL_TEXTURE0 + kCloneUnit);
        glBindTexture(GL_TEXTURE_2D, shadowTexture_);
        glActiveTexture(GL_TEXTURE0);
    }
    glEnable(GL_BLEND);
    if (brush_.eraser) {
        glBlendFunc(GL_ZERO, GL_ONE_MINUS_SRC_ALPHA);
    } else if (brush_.alphaLock) {
        glBlendFuncSeparate(GL_DST_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
    } else {
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
    glBindVertexArray(vao_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)),
                 vertices_.data(), GL_STREAM_DRAW);
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
    glDisable(GL_BLEND);
}

void Renderer::drawQuad(const float* matrix) {
    glUniformMatrix4fv(canvasMatrix_, 1, GL_FALSE, matrix);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

void Renderer::pickUpPaint(const Stamp& stamp, float reach, GLuint layerFbo, int copy) {
    // Whole pixels only, and how far that moved the middle is kept: a rounding repeated at every
    // stamp would drag the paint sideways.
    const int side = std::max(2, static_cast<int>(std::ceil(reach * 2.0f)));
    const int left = static_cast<int>(std::floor(stamp.x - side * 0.5f));
    const int top = static_cast<int>(std::floor(stamp.y - side * 0.5f));
    carryPlace_[copy][0] = left + side * 0.5f - stamp.x;
    carryPlace_[copy][1] = top + side * 0.5f - stamp.y;
    carryPlace_[copy][2] = side * 0.5f;
    // Near the canvas's edge only part of the reach has paint, so it lands in the matching part.
    const int fromLeft = std::clamp(left, 0, width_), fromRight = std::clamp(left + side, 0, width_);
    const int fromTop = std::clamp(top, 0, height_), fromBottom = std::clamp(top + side, 0, height_);
    const auto place = [&](int offset) { return static_cast<int>(std::lround(static_cast<float>(offset) * kCarrySize / side)); };
    glBindFramebuffer(GL_READ_FRAMEBUFFER, layerFbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, carryFbo_[copy]);
    if (fromRight - fromLeft < side || fromBottom - fromTop < side) {
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    if (fromRight > fromLeft && fromBottom > fromTop) {
        glBlitFramebuffer(fromLeft, fromTop, fromRight, fromBottom, place(fromLeft - left), place(fromTop - top),
                          place(fromRight - left), place(fromBottom - top), GL_COLOR_BUFFER_BIT, GL_LINEAR);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, layerFbo);
}

void Renderer::drawWet(const Stamp* stamps, size_t count, const float* matrix, GLuint layerFbo, int copy) {
    std::vector<Stamp> one(1);
    carrying_ = true;
    for (size_t index = 0; index < count; ++index) {
        const Stamp& stamp = stamps[index];
        const float reach = std::max({stamp.radiusX, stamp.radiusY, 1.0f}) * 1.2f;
        // The brush starts by loading the paint under it, then keeps what each stamp left behind.
        if (!carryReady_[copy]) pickUpPaint(stamp, reach, layerFbo, copy);
        carryReady_[copy] = true;
        glActiveTexture(GL_TEXTURE0 + kCarryUnit);
        glBindTexture(GL_TEXTURE_2D, carryTexture_[copy]);
        glActiveTexture(GL_TEXTURE0);
        glUseProgram(stampProgram_);
        glUniform3f(stampCarryPlace_, stamp.x + carryPlace_[copy][0], stamp.y + carryPlace_[copy][1], carryPlace_[copy][2]);
        one[0] = stamp;
        drawStamps(one, matrix);
        pickUpPaint(stamp, reach, layerFbo, copy);
    }
    glActiveTexture(GL_TEXTURE0 + kCarryUnit);
    glBindTexture(GL_TEXTURE_2D, 0);
    glActiveTexture(GL_TEXTURE0);
    carrying_ = false;
}

void Renderer::drawSmudge(const Stamp* stamps, size_t count, const float* matrix, GLuint layerFbo,
                          int copy) {
    glUseProgram(smudgeProgram_);
    glUniformMatrix4fv(smudgeMatrix_, 1, GL_FALSE, matrix);
    const GLint erase = glGetUniformLocation(smudgeProgram_, "uErase");
    glUniform1f(glGetUniformLocation(smudgeProgram_, "uUseMask"), selectionActive_ ? 1.0f : 0.0f);
    glUniform1f(glGetUniformLocation(smudgeProgram_, "uUseTip"), brush_.tip.empty() ? 0.0f : 1.0f);
    glBindVertexArray(vao_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, carryTexture_[copy]);
    glEnable(GL_BLEND);
    for (size_t index = 0; index < count; ++index) {
        const Stamp& stamp = stamps[index];
        const float r = std::max(stamp.radiusX, 1.0f);
        if (carryReady_[copy]) {
            const float corners[6][2] = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};
            float vertices[6 * kStampFloats];
            for (int i = 0; i < 6; ++i) {
                float* vertex = vertices + i * kStampFloats;
                vertex[0] = stamp.x + corners[i][0] * r;
                vertex[1] = stamp.y + corners[i][1] * r;
                vertex[2] = corners[i][0];
                vertex[3] = corners[i][1];
                vertex[4] = stamp.alpha;
                vertex[5] = 1.0f;
                vertex[6] = 0.0f;
                vertex[7] = 1.0f;
            }
            glBufferData(GL_ARRAY_BUFFER, sizeof(vertices), vertices, GL_STREAM_DRAW);
            glUniform1f(erase, 1.0f);
            glBlendFunc(GL_ZERO, GL_ONE_MINUS_SRC_ALPHA);
            glDrawArrays(GL_TRIANGLES, 0, 6);
            glUniform1f(erase, 0.0f);
            glBlendFunc(GL_ONE, GL_ONE);
            glDrawArrays(GL_TRIANGLES, 0, 6);
        }
        glDisable(GL_BLEND);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, layerFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, carryFbo_[copy]);
        glBlitFramebuffer(std::max(0, static_cast<int>(stamp.x - r)),
                          std::max(0, static_cast<int>(stamp.y - r)),
                          std::min(width_, static_cast<int>(stamp.x + r)),
                          std::min(height_, static_cast<int>(stamp.y + r)), 0, 0, kCarrySize,
                          kCarrySize, GL_COLOR_BUFFER_BIT, GL_LINEAR);
        glBindFramebuffer(GL_FRAMEBUFFER, layerFbo);
        glEnable(GL_BLEND);
        carryReady_[copy] = true;
    }
    glDisable(GL_BLEND);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
}

void Renderer::drawCanvas(const float* matrix) {
    glUseProgram(canvasProgram_);
    glUniform2f(canvasSize_, static_cast<float>(width_), static_cast<float>(height_));
    glActiveTexture(GL_TEXTURE0);
    glBindVertexArray(canvasVao_);

    glUniform4f(canvasSolid_, kPaper[0], kPaper[1], kPaper[2], 1.0f);
    drawQuad(matrix);

    glUniform4f(canvasSolid_, 0.0f, 0.0f, 0.0f, 0.0f);
    glEnable(GL_BLEND);
    const Layer* base = nullptr;
    for (const Layer& layer : layers_) {
        if (layer.isMask) continue;
        // An adjustment has no paint of its own to clip to, so layers above it look past it.
        if (!layer.clip && layer.adjustKind <= 0) base = &layer;
        const bool clipped = layer.clip && base != nullptr;
        const bool asPaint = layer.id == paintedAdjustment_ && paintedAdjustment_ != 0;
        if (!asPaint && (!layer.visible || (clipped && !base->visible))) continue;
        if (layer.adjustKind > 0) {
            drawAdjustment(matrix, layer, clipped && (!asPaint || paintClipped_) ? base : nullptr, asPaint ? AdjustStage::kPaint : AdjustStage::kOver);
            glUseProgram(canvasProgram_);
            glEnable(GL_BLEND);
            if (asPaint) break;
            if (gradientActive_ && layer.id == activeLayer_) {
                drawGradient(matrix);
                glUseProgram(canvasProgram_);
                glEnable(GL_BLEND);
                glBindVertexArray(canvasVao_);
            }
            continue;
        }
        // The canvas stays opaque: the paper's alpha is kept whatever the blend, since the fast
        // stroke preview is shown over the rest of the screen and would let it show through.
        blendMatte_ = 0.0f;
        GLenum equation = GL_FUNC_ADD;
        GLenum source = GL_ONE;
        GLenum destination = GL_ONE_MINUS_SRC_ALPHA;
        switch (layer.blend) {
            case BlendMode::kNormal: break;
            case BlendMode::kMultiply: source = GL_DST_COLOR; break;
            case BlendMode::kScreen: destination = GL_ONE_MINUS_SRC_COLOR; break;
            case BlendMode::kAdd: destination = GL_ONE; break;
            case BlendMode::kDarken:
                equation = GL_MIN;
                blendMatte_ = 1.0f;
                break;
            case BlendMode::kLighten: equation = GL_MAX; break;
            case BlendMode::kSoftLight:
                source = GL_DST_COLOR;
                destination = GL_SRC_COLOR;
                blendMatte_ = 0.5f;
                break;
            case BlendMode::kSubtract:
                equation = GL_FUNC_REVERSE_SUBTRACT;
                destination = GL_ONE;
                break;
            case BlendMode::kExclusion:
                source = GL_ONE_MINUS_DST_COLOR;
                destination = GL_ONE_MINUS_SRC_COLOR;
                break;
            default: break;
        }
        // A filter, adjustment, or liquify preview draws with its own shader, so it shows the layer
        // blended normally until it's applied.
        const bool ownShader = (filterActive_ && layer.id == activeLayer_) || (adjustActive_ && layer.id == activeLayer_) ||
                               (liquify_ && layer.id == liquifyLayer_);
        const bool readsBelow = !ownShader && static_cast<int>(layer.blend) >= static_cast<int>(BlendMode::kOverlay);
        if (readsBelow) {
            int origin[2];
            copyBelow(origin);
            glUniform2f(canvasDestOrigin_, static_cast<float>(origin[0]), static_cast<float>(origin[1]));
            glUniform1i(canvasMode_, static_cast<int>(layer.blend));
            glDisable(GL_BLEND);
        }
        glBlendEquationSeparate(equation, GL_FUNC_ADD);
        glBlendFuncSeparate(source, destination, GL_ZERO, GL_ONE);
        glUniform1f(canvasMatte_, blendMatte_);
        glUniform1f(canvasOpacity_, layer.opacity);
        glUniform1f(canvasUseClip_, clipped ? 1.0f : 0.0f);
        useHide(&layer, kHideUnit, canvasUseHide_);
        useHide(clipped ? base : nullptr, kClipHideUnit, canvasUseClipHide_);
        if (clipped) {
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, base->texture);
            glActiveTexture(GL_TEXTURE0);
        }
        glBindTexture(GL_TEXTURE_2D, layer.texture);
        if (filterActive_ && layer.id == activeLayer_) {
            useFilter(matrix, true, layer);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glUseProgram(canvasProgram_);
        } else if (adjustActive_ && layer.id == activeLayer_) {
            glUseProgram(adjustProgram_);
            glUniformMatrix4fv(adjustMatrix_, 1, GL_FALSE, matrix);
            glUniform2f(adjustSize_, static_cast<float>(width_), static_cast<float>(height_));
            glUniform3fv(adjustValues_, 1, adjustment_);
            glUniform3fv(adjustCurve_, 1, adjustment_ + 3);
            glUniform1f(adjustUseMask_, 0.0f);
            useHide(&layer, kHideUnit, adjustUseHide_);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glUseProgram(canvasProgram_);
        } else if (liquify_ && layer.id == liquifyLayer_) {
            drawLiquify(matrix, layer.opacity, clipped, layer);
            glUseProgram(canvasProgram_);
            glBindVertexArray(canvasVao_);
        } else if (layer.id == previewLayer_) {
            float moved[16];
            multiply(matrix, previewTransform_, moved);
            drawQuad(moved);
        } else {
            drawQuad(matrix);
        }
        if (readsBelow) {
            glUniform1i(canvasMode_, 0);
            glEnable(GL_BLEND);
        }
        if (gradientActive_ && (layer.id == activeLayer_ || layer.maskId == activeLayer_)) {
            drawGradient(matrix);
            glUseProgram(canvasProgram_);
            glEnable(GL_BLEND);
            glBindVertexArray(canvasVao_);
        }
    }
    glBlendEquation(GL_FUNC_ADD);
    glUniform1f(canvasMatte_, 0.0f);
    glUniform1f(canvasUseClip_, 0.0f);
    glUniform1f(canvasUseHide_, 0.0f);
    glUniform1f(canvasUseClipHide_, 0.0f);
    glDisable(GL_BLEND);
    glBindVertexArray(0);
    drawSelectionTint(matrix);
}

void Renderer::setClone(bool on, float offsetX, float offsetY) {
    cloning_ = on;
    cloneOffset_[0] = offsetX;
    cloneOffset_[1] = offsetY;
}

// Puts a brush's own surface on the GPU, unless it's the one already there.
void Renderer::useOwnPaper() {
    std::vector<uint8_t> heights = std::move(brush_.ownPaper);
    brush_.ownPaper.clear();
    if (brush_.paper != kOwnPaper) return;
    if (heights.size() != static_cast<size_t>(kPaperSize) * kPaperSize) {
        brush_.paper = 0;
        return;
    }
    if (heights == ownPaper_) return;
    ownPaper_ = std::move(heights);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glActiveTexture(GL_TEXTURE0 + kPaperMoreUnit);
    const bool fresh = ownPaperTexture_ == 0;
    if (fresh) glGenTextures(1, &ownPaperTexture_);
    glBindTexture(GL_TEXTURE_2D, ownPaperTexture_);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, kPaperSize, kPaperSize, 0, GL_RED, GL_UNSIGNED_BYTE, ownPaper_.data());
    glGenerateMipmap(GL_TEXTURE_2D);
    if (fresh) {
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
    }
    glActiveTexture(GL_TEXTURE0);
}

void Renderer::beginStroke(const BrushParams& brush) {
    // A 3D layer takes strokes in space, never paint.
    if (!findLayer(activeLayer_) || isSketch(activeLayer_)) return;
    brush_ = brush;
    useOwnPaper();
    std::fill(std::begin(carryReady_), std::end(carryReady_), false);
    if (!brush.tip.empty()) {
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glActiveTexture(GL_TEXTURE3);
        glBindTexture(GL_TEXTURE_2D, tipTexture_);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, kTipSize, kTipSize, GL_RED, GL_UNSIGNED_BYTE,
                        brush.tip.data());
        glActiveTexture(GL_TEXTURE0);
    }
    stroke_ = std::make_unique<StrokeBuilder>(brush.diameter, brush.shape);
    strokeStamps_.clear();
    strokeDirty_ = {};
    predictedDirty_ = {};
}

void Renderer::drawFront(const float* projection, const float* view, int bufferWidth,
                         int bufferHeight, const Sample* samples, int sampleCount,
                         const Sample* predicted, int predictedCount, bool end) {
    Layer* layer = findLayer(activeLayer_);
    if (!stroke_ || !layer) return;
    const GLint target = currentFramebuffer();
    resetState();

    stamps_.clear();
    for (int i = 0; i < sampleCount; ++i) stroke_->add(samples[i], stamps_);
    if (end) stroke_->finish(stamps_);
    // Paint on a mask or an adjustment only hides, so it has no color to mix or to show ahead of time.
    const bool hides = layer->isMask || layer->adjustKind > 0;
    const bool wet = brush_.wet > 0.0f && !brush_.smudge && !brush_.eraser && !cloning_ && !hides;
    // Smudge and wet brushes carry paint from stamp to stamp, so they can't be drawn again and
    // don't taper at the end.
    const bool tapers = brush_.shape.taper > 0.0f && !brush_.smudge && !wet;
    if (tapers) strokeStamps_.insert(strokeStamps_.end(), stamps_.begin(), stamps_.end());

    predictedStamps_.clear();
    if (!end && predictedCount > 0 && !brush_.eraser && !brush_.smudge && !wet && !cloning_ && !hides && !hasAdjustments()) {
        StrokeBuilder prediction = *stroke_;
        for (int i = 0; i < predictedCount; ++i) prediction.add(predicted[i], predictedStamps_);
        prediction.finish(predictedStamps_);
    }

    if (!mirrors_.empty()) {
        mirrorStamps(stamps_, mirrors_);
        mirrorStamps(predictedStamps_, mirrors_);
    }

    if (!stamps_.empty()) {
        const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                    0,             0, 1, 0, -1, -1,            0, 1};
        glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
        glViewport(0, 0, width_, height_);
        if (brush_.smudge) {
            const size_t copies = std::min<size_t>(mirrors_.size() + 1, kSmudgeCopies);
            const size_t perCopy = stamps_.size() / (mirrors_.size() + 1);
            for (size_t copy = 0; copy < copies; ++copy) {
                drawSmudge(stamps_.data() + copy * perCopy, perCopy, toCanvas, layer->fbo,
                           static_cast<int>(copy));
            }
        } else if (wet) {
            const size_t copies = std::min<size_t>(mirrors_.size() + 1, kSmudgeCopies);
            const size_t perCopy = stamps_.size() / (mirrors_.size() + 1);
            maskStamps_ = selectionActive_;
            for (size_t copy = 0; copy < copies; ++copy) {
                drawWet(stamps_.data() + copy * perCopy, perCopy, toCanvas, layer->fbo, static_cast<int>(copy));
            }
            maskStamps_ = false;
        } else {
            maskStamps_ = selectionActive_;
            drawStamps(stamps_, toCanvas);
            maskStamps_ = false;
        }
    }
    const Rect stampDirty = bounds(stamps_);
    layer->dirtyArea = unite(layer->dirtyArea, stampDirty);
    strokeDirty_ = unite(strokeDirty_, stampDirty);
    if (end && tapers && !strokeDirty_.empty()) {
        // The stroke's end is known only now: put back what was under it and draw it again, thinning
        // toward the end. The tapered stamps are smaller, so they stay inside what was drawn.
        std::vector<Stamp> whole = strokeStamps_;
        taperEnd(whole, brush_.diameter, brush_.shape.taper);
        if (!mirrors_.empty()) mirrorStamps(whole, mirrors_);
        copyRegion(shadowFbo_, layer->fbo, strokeDirty_);
        const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                    0,             0, 1, 0, -1, -1,            0, 1};
        glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
        glViewport(0, 0, width_, height_);
        maskStamps_ = selectionActive_;
        drawStamps(whole, toCanvas);
        maskStamps_ = false;
        strokeStamps_.clear();
    }
    const Rect predictedBounds = bounds(predictedStamps_);
    const Rect frameDirty = unite(unite(stampDirty, predictedDirty_), predictedBounds);
    predictedDirty_ = predictedBounds;

    glBindFramebuffer(GL_FRAMEBUFFER, target);
    if (!frameDirty.empty()) {
        float viewMatrix[16];
        float matrix[16];
        viewToMatrix(view, viewMatrix);
        multiply(projection, viewMatrix, matrix);
        const Rect scissor = toBufferRect(frameDirty, matrix, bufferWidth, bufferHeight);
        if (!scissor.empty()) {
            glViewport(0, 0, bufferWidth, bufferHeight);
            glEnable(GL_SCISSOR_TEST);
            glScissor(scissor.left, scissor.top, scissor.width(), scissor.height());
            glClearColor(kBackground[0], kBackground[1], kBackground[2], 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
            drawScene(matrix, bufferWidth, bufferHeight, &predictedStamps_);
            glDisable(GL_SCISSOR_TEST);
        }
    }
    if (end) commitStroke();
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::commitStroke() {
    Layer* layer = findLayer(activeLayer_);
    if (layer && !strokeDirty_.empty()) {
        HistoryEntry entry;
        entry.layer = layer->id;
        entry.rect = strokeDirty_;
        captureHistory(entry, shadowFbo_);
        copyRegion(layer->fbo, shadowFbo_, strokeDirty_);

        pushHistory(std::move(entry));
    }
    stroke_.reset();
}

void Renderer::cancelStroke() {
    if (!stroke_) return;
    const GLint target = currentFramebuffer();
    Layer* layer = findLayer(activeLayer_);
    if (layer && !strokeDirty_.empty()) copyRegion(shadowFbo_, layer->fbo, strokeDirty_);
    stroke_.reset();
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::copyRegion(GLuint fromFbo, GLuint toFbo, const Rect& rect) {
    glDisable(GL_SCISSOR_TEST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, fromFbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, toFbo);
    glBlitFramebuffer(rect.left, rect.top, rect.right, rect.bottom, rect.left, rect.top, rect.right,
                      rect.bottom, GL_COLOR_BUFFER_BIT, GL_NEAREST);
}

bool Renderer::swapHistory(std::vector<HistoryEntry>& from, std::vector<HistoryEntry>& to) {
    if (from.empty()) return false;
    const GLint target = currentFramebuffer();
    HistoryEntry entry = std::move(from.back());
    from.pop_back();

    Layer* layer = findLayer(entry.layer);
    if (entry.hasSketch) {
        std::swap(entry.sketch, layer->sketch);
        refreshSketch(*layer);
        if (entry.rect.empty()) {
            renderSketch(*layer, {0, 0, width_, height_}, false);
            to.push_back(std::move(entry));
            glBindFramebuffer(GL_FRAMEBUFFER, target);
            return true;
        }
    }
    if (entry.fbo != 0) {
        GLuint texture = 0;
        GLuint fbo = 0;
        createTarget(entry.rect.width(), entry.rect.height(), texture, fbo);
        blitToHistory(layer->fbo, fbo, entry.rect);
        blitFromHistory(entry.fbo, layer->fbo, entry.rect);
        if (layer->id == activeLayer_) blitFromHistory(entry.fbo, shadowFbo_, entry.rect);
        layer->dirtyArea = unite(layer->dirtyArea, entry.rect);
        dropHistory(entry);
        entry.texture = texture;
        entry.fbo = fbo;
        to.push_back(std::move(entry));
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        return true;
    }
    std::vector<uint8_t> current(entry.pixels.size());
    glBindFramebuffer(GL_FRAMEBUFFER, layer->fbo);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(entry.rect.left, entry.rect.top, entry.rect.width(), entry.rect.height(), GL_RGBA,
                 GL_UNSIGNED_BYTE, current.data());

    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glBindTexture(GL_TEXTURE_2D, layer->texture);
    glTexSubImage2D(GL_TEXTURE_2D, 0, entry.rect.left, entry.rect.top, entry.rect.width(),
                    entry.rect.height(), GL_RGBA, GL_UNSIGNED_BYTE, entry.pixels.data());
    if (layer->id == activeLayer_) {
        glBindTexture(GL_TEXTURE_2D, shadowTexture_);
        glTexSubImage2D(GL_TEXTURE_2D, 0, entry.rect.left, entry.rect.top, entry.rect.width(),
                        entry.rect.height(), GL_RGBA, GL_UNSIGNED_BYTE, entry.pixels.data());
    }
    layer->dirtyArea = unite(layer->dirtyArea, entry.rect);

    entry.pixels = std::move(current);
    to.push_back(std::move(entry));
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

void Renderer::dropSketch(SketchBuffers& buffers) {
    if (buffers.vao == 0) return;
    glDeleteVertexArrays(1, &buffers.vao);
    glDeleteBuffers(1, &buffers.vertices);
    glDeleteBuffers(1, &buffers.indices);
    buffers = {};
}

void Renderer::uploadSketch(SketchBuffers& buffers, const SketchMesh& mesh, bool live) {
    const bool fresh = buffers.vao == 0;
    if (fresh) {
        glGenVertexArrays(1, &buffers.vao);
        glGenBuffers(1, &buffers.vertices);
        glGenBuffers(1, &buffers.indices);
    }
    const GLenum usage = live ? GL_STREAM_DRAW : GL_STATIC_DRAW;
    glBindVertexArray(buffers.vao);
    glBindBuffer(GL_ARRAY_BUFFER, buffers.vertices);
    glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers.indices);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(mesh.vertices.size() * sizeof(SketchVertex)), mesh.vertices.data(), usage);
    glBufferData(GL_ELEMENT_ARRAY_BUFFER, static_cast<GLsizeiptr>(mesh.indices.size() * sizeof(uint32_t)), mesh.indices.data(), usage);
    if (fresh) {
        const auto attribute = [](GLuint place, GLint size, GLenum type, size_t offset) {
            glEnableVertexAttribArray(place);
            glVertexAttribPointer(place, size, type, type == GL_UNSIGNED_BYTE, sizeof(SketchVertex), reinterpret_cast<const void*>(offset));
        };
        attribute(0, 3, GL_FLOAT, offsetof(SketchVertex, x));
        attribute(1, 3, GL_FLOAT, offsetof(SketchVertex, nx));
        attribute(2, 3, GL_FLOAT, offsetof(SketchVertex, u));
        attribute(3, 4, GL_UNSIGNED_BYTE, offsetof(SketchVertex, color));
        attribute(4, 4, GL_UNSIGNED_BYTE, offsetof(SketchVertex, kind));
        attribute(5, 4, GL_UNSIGNED_BYTE, offsetof(SketchVertex, surface));
    }
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

void Renderer::refreshSketch(Layer& layer) {
    if (!layer.sketch) {
        dropSketch(layer.buffers);
        return;
    }
    SketchMesh mesh;
    layer.buffers.strokes.clear();
    for (const auto& stroke : layer.sketch->strokes) {
        stroke->build(mesh);
        layer.buffers.strokes.push_back({static_cast<int>(mesh.indices.size()), stroke->raise});
    }
    uploadSketch(layer.buffers, mesh, false);
}

void Renderer::drawSketchStrokes(const SketchBuffers& buffers) {
    if (buffers.vao == 0) return;
    glBindVertexArray(buffers.vao);
    // Strokes at the same height go in one call: equal depths let the later one win.
    for (size_t i = 0, from = 0; i < buffers.strokes.size();) {
        size_t next = i;
        while (next + 1 < buffers.strokes.size() && buffers.strokes[next + 1].second == buffers.strokes[i].second) ++next;
        const int end = buffers.strokes[next].first;
        glUniform1f(sketchRaise_, buffers.strokes[i].second);
        glDrawElements(GL_TRIANGLES, end - static_cast<int>(from), GL_UNSIGNED_INT, reinterpret_cast<const void*>(from * sizeof(uint32_t)));
        from = static_cast<size_t>(end);
        i = next + 1;
    }
    glBindVertexArray(0);
}

void Renderer::renderSketch(Layer& layer, Rect area, bool draft) {
    area = {std::max(area.left, 0), std::max(area.top, 0), std::min(area.right, width_), std::min(area.bottom, height_)};
    if (!layer.sketch || area.empty()) return;
    const GLint target = currentFramebuffer();
    resetState();
    if (sketchProgram_ == 0) {
        sketchProgram_ = link(kSketchVertex, kSketchFragment);
        coverProgram_ = link(kCoverVertex, kCoverFragment);
        sketchTurn_ = glGetUniformLocation(sketchProgram_, "uTurn");
        sketchPlace_ = glGetUniformLocation(sketchProgram_, "uPlace");
        sketchTile_ = glGetUniformLocation(sketchProgram_, "uTile");
        sketchRaise_ = glGetUniformLocation(sketchProgram_, "uRaise");
        sketchGrain_ = glGetUniformLocation(sketchProgram_, "uGrain");
        glUseProgram(sketchProgram_);
        glUniform1i(glGetUniformLocation(sketchProgram_, "uPaper"), kPaperUnit);
        glUniform1i(glGetUniformLocation(sketchProgram_, "uPaperMore"), kPaperMoreUnit);
        GLint samples = 0;
        glGetIntegerv(GL_MAX_SAMPLES, &samples);
        samples = std::min(samples, 4);
        glGenRenderbuffers(1, &sketchColor_);
        glBindRenderbuffer(GL_RENDERBUFFER, sketchColor_);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, kSketchTile, kSketchTile);
        glGenRenderbuffers(1, &sketchDepth_);
        glBindRenderbuffer(GL_RENDERBUFFER, sketchDepth_);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH_COMPONENT24, kSketchTile, kSketchTile);
        glBindRenderbuffer(GL_RENDERBUFFER, 0);
        glGenFramebuffers(1, &sketchFbo_);
        glBindFramebuffer(GL_FRAMEBUFFER, sketchFbo_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, sketchColor_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, sketchDepth_);
        createTarget(kSketchTile, kSketchTile, sketchTileTexture_, sketchTileFbo_);
    }
    glActiveTexture(GL_TEXTURE0 + kPaperUnit);
    glBindTexture(GL_TEXTURE_2D, paperTexture_);
    glActiveTexture(GL_TEXTURE0 + kPaperMoreUnit);
    glBindTexture(GL_TEXTURE_2D, paperMoreTexture_);
    glActiveTexture(GL_TEXTURE0);

    const Vec3 across = sketchView_.turn({1, 0, 0}), up = sketchView_.turn({0, 1, 0}), out = sketchView_.turn({0, 0, 1});
    const float turn[9] = {across.x, across.y, across.z, up.x, up.y, up.z, out.x, out.y, out.z};
    const int step = draft ? kSketchTile * 2 : kSketchTile;
    for (int top = area.top; top < area.bottom; top += step) {
        for (int left = area.left; left < area.right; left += step) {
            const Rect tile{left, top, std::min(left + step, area.right), std::min(top + step, area.bottom)};
            const int wide = draft ? (tile.width() + 1) / 2 : tile.width(), tall = draft ? (tile.height() + 1) / 2 : tile.height();
            glBindFramebuffer(GL_FRAMEBUFFER, sketchFbo_);
            glViewport(0, 0, wide, tall);
            glDepthMask(GL_TRUE);
            glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            glClearDepthf(1.0f);
            glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glEnable(GL_SAMPLE_ALPHA_TO_COVERAGE);
            glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_FALSE);
            glUseProgram(sketchProgram_);
            glUniformMatrix3fv(sketchTurn_, 1, GL_FALSE, turn);
            glUniform4f(sketchPlace_, sketchView_.centerX, sketchView_.centerY, sketchView_.unit, SketchView::kDistance);
            glUniform4f(sketchTile_, static_cast<float>(tile.left), static_cast<float>(tile.top), 2.0f / tile.width(), 2.0f / tile.height());
            glUniform1f(sketchGrain_, 1.35f);
            drawSketchStrokes(layer.buffers);
            if (layer.id == activeLayer_ && sketchPen_) drawSketchStrokes(liveStroke_);
            glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
            glColorMask(GL_FALSE, GL_FALSE, GL_FALSE, GL_TRUE);
            glDepthMask(GL_FALSE);
            glDepthFunc(GL_GREATER);
            glUseProgram(coverProgram_);
            glBindVertexArray(canvasVao_);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glBindVertexArray(0);
            glDepthMask(GL_TRUE);
            glDepthFunc(GL_LESS);
            glDisable(GL_DEPTH_TEST);
            glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, sketchFbo_);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, sketchTileFbo_);
            glBlitFramebuffer(0, 0, wide, tall, 0, 0, wide, tall, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, sketchTileFbo_);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, layer.fbo);
            glBlitFramebuffer(0, 0, wide, tall, tile.left, tile.top, tile.right, tile.bottom, GL_COLOR_BUFFER_BIT, draft ? GL_LINEAR : GL_NEAREST);
        }
    }
    layer.dirtyArea = unite(layer.dirtyArea, area);
    if (layer.id == activeLayer_ && !draft) copyRegion(layer.fbo, shadowFbo_, area);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

void Renderer::renderSketches(bool draft) {
    for (Layer& layer : layers_) {
        // Hidden ones turn too, so they show the same angle when they come back.
        if (layer.sketch && (layer.visible || !draft)) renderSketch(layer, {0, 0, width_, height_}, draft);
    }
}

void Renderer::makeSketch(int id) {
    Layer* layer = findLayer(id);
    if (!layer || layer->sketch) return;
    layer->sketch = std::make_shared<Sketch>();
}

void Renderer::flattenSketch(int id) {
    Layer* layer = findLayer(id);
    if (!layer || !layer->sketch) return;
    layer->sketch.reset();
    dropSketch(layer->buffers);
}

bool Renderer::isSketch(int id) {
    const Layer* layer = findLayer(id);
    return layer && layer->sketch;
}

std::vector<uint8_t> Renderer::readSketch(int id) {
    const Layer* layer = findLayer(id);
    return layer && layer->sketch ? layer->sketch->save() : std::vector<uint8_t>{};
}

bool Renderer::writeSketch(int id, const uint8_t* bytes, size_t size) {
    Layer* layer = findLayer(id);
    std::shared_ptr<const Sketch> sketch = Sketch::load(bytes, size);
    if (!layer || !sketch) return false;
    layer->sketch = std::move(sketch);
    refreshSketch(*layer);
    renderSketch(*layer, {0, 0, width_, height_}, false);
    return true;
}

void Renderer::setSketchView(float yaw, float pitch) {
    sketchView_.yaw = yaw;
    sketchView_.pitch = std::clamp(pitch, -SketchView::kMaxPitch, SketchView::kMaxPitch);
}

void Renderer::turnSketch(float yaw, float pitch) {
    setSketchView(sketchView_.yaw + yaw, sketchView_.pitch + pitch);
    renderSketches(true);
}

void Renderer::settleSketches() { renderSketches(false); }

void Renderer::setSketchSurface(int shape) {
    awaitsCurve_ = shape == static_cast<int>(SketchShape::kCurve);
    if (!awaitsCurve_) {
        surface_.set(static_cast<SketchShape>(shape), sketchView_, std::clamp(static_cast<float>(width_) / height_, 0.7f, 1.6f));
    }
}

void Renderer::setSketchModel(SketchShape shape, const std::vector<Vec3>& points, const std::vector<Vec3>& normals,
                              const std::vector<uint32_t>& triangles) {
    awaitsCurve_ = false;
    surface_.setMesh(shape, points, normals, triangles);
}

Rect Renderer::sketchBounds(const std::vector<SketchPoint>& points, size_t from) const {
    float left = 1e9f, top = 1e9f, right = -1e9f, bottom = -1e9f;
    for (size_t i = from; i < points.size(); ++i) {
        const SketchView::Spot spot = sketchView_.see(points[i].place);
        const float reach = points[i].size * spot.unit * 1.25f + 3.0f;
        left = std::min(left, spot.x - reach);
        top = std::min(top, spot.y - reach);
        right = std::max(right, spot.x + reach);
        bottom = std::max(bottom, spot.y + reach);
    }
    if (left > right) return {};
    const auto inside = [](float value, int limit) { return static_cast<int>(std::clamp(value, 0.0f, static_cast<float>(limit))); };
    return {inside(left, width_), inside(top, height_), inside(right + 1.0f, width_), inside(bottom + 1.0f, height_)};
}

void Renderer::sketchDown(const SketchStroke& fresh, float diameter, bool erase, bool draws, float x, float y, float pressure, float reach) {
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !layer->sketch) return;
    if (sketchMode_ != SketchMode::kNone) sketchCancel();
    layer = findLayer(activeLayer_);
    sketchX_ = x;
    sketchY_ = y;
    sketchTurned_ = false;
    sketchBefore_ = layer->sketch;
    if (awaitsCurve_ && draws) {
        sketchMode_ = SketchMode::kCurve;
        curveLine_ = {x, y};
        return;
    }
    if (sketchHandle_ > 0.0f && !awaitsCurve_) {
        float spots[4];
        surface_.handles(sketchView_, handleSize_, static_cast<float>(width_), spots);
        for (int i = 0; i < 2; ++i) {
            if (std::hypot(x - spots[i * 2], y - spots[i * 2 + 1]) > reach) continue;
            sketchMode_ = i == 0 ? SketchMode::kMove : SketchMode::kScale;
            return;
        }
    }
    Vec3 place, normal;
    if (draws && erase) {
        sketchMode_ = SketchMode::kErase;
        sketchRadius_ = std::max(diameter * 0.5f, 2.0f);
        sketchMove(x, y, pressure);
        return;
    }
    if (draws && surface_.hit(sketchView_, x, y, place, normal)) {
        sketchMode_ = SketchMode::kDraw;
        SketchStroke first = fresh;
        first.seed = ++sketchSeed_ * 7919u + static_cast<uint32_t>(layer->sketch->strokes.size());
        sketchPen_ = std::make_unique<SketchPen>(first, diameter * 0.5f / sketchView_.unit);
        sketchMove(x, y, pressure);
        return;
    }
    sketchMode_ = SketchMode::kTurn;
}

void Renderer::sketchMove(float x, float y, float pressure) {
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !layer->sketch || sketchMode_ == SketchMode::kNone) return;
    const float dx = x - sketchX_, dy = y - sketchY_;
    switch (sketchMode_) {
        case SketchMode::kDraw: {
            const auto& strokes = sketchPen_->strokes();
            const size_t pieces = strokes.size(), points = pieces ? strokes.back().points.size() : 0;
            sketchPen_->add(sketchView_, surface_, *sketchBefore_, x, y, pressure);
            if (strokes.empty() || (strokes.size() == pieces && strokes.back().points.size() == points)) break;
            float highest = 0.0f;
            for (const auto& stroke : sketchBefore_->strokes) highest = std::max(highest, stroke->raise);
            SketchMesh mesh;
            liveStroke_.strokes.clear();
            for (const SketchStroke& stroke : strokes) stroke.build(mesh);
            liveStroke_.strokes.push_back({static_cast<int>(mesh.indices.size()), highest + 0.012f});
            uploadSketch(liveStroke_, mesh, true);
            // Only what's new, with a little of what came before, since a new point can turn the last ones.
            renderSketch(*layer, sketchBounds(strokes.back().points, strokes.size() == pieces ? points - std::min<size_t>(points, 4) : 0), false);
            break;
        }
        case SketchMode::kErase: {
            const auto rubbed = layer->sketch->without(sketchView_, sketchX_, sketchY_, x, y, sketchRadius_);
            if (!rubbed) break;
            layer->sketch = rubbed;
            refreshSketch(*layer);
            const int reach = static_cast<int>(sketchRadius_ + sketchView_.unit * 0.4f);
            renderSketch(*layer, {static_cast<int>(std::min(x, sketchX_)) - reach, static_cast<int>(std::min(y, sketchY_)) - reach,
                                  static_cast<int>(std::max(x, sketchX_)) + reach, static_cast<int>(std::max(y, sketchY_)) + reach}, false);
            break;
        }
        case SketchMode::kTurn: {
            // Half a turn across the canvas's shorter side.
            const float speed = 3.4f / static_cast<float>(std::min(width_, height_));
            sketchTurned_ = true;
            turnSketch(dx * speed, dy * speed);
            break;
        }
        case SketchMode::kMove: {
            const float unit = sketchView_.see(surface_.center()).unit;
            surface_.move(sketchView_.unturn({dx / unit, -dy / unit, 0.0f}));
            break;
        }
        case SketchMode::kScale: surface_.resize(std::exp((dx - dy) / (sketchView_.unit * 1.4f))); break;
        case SketchMode::kCurve: curveLine_.insert(curveLine_.end(), {x, y}); break;
        case SketchMode::kNone: break;
    }
    sketchX_ = x;
    sketchY_ = y;
}

SketchTouch Renderer::sketchUp() {
    const SketchMode mode = sketchMode_;
    sketchMode_ = SketchMode::kNone;
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !layer->sketch) return SketchTouch::kNothing;
    if (mode == SketchMode::kTurn) {
        if (!sketchTurned_) return SketchTouch::kNothing;
        settleSketches();
        return SketchTouch::kTurned;
    }
    if (mode == SketchMode::kMove || mode == SketchMode::kScale) return SketchTouch::kMovedSurface;
    if (mode == SketchMode::kCurve) {
        if (!surface_.bend(curveLine_, sketchView_)) return SketchTouch::kNothing;
        awaitsCurve_ = false;
        return SketchTouch::kMadeSurface;
    }
    if (mode == SketchMode::kDraw) {
        std::vector<SketchStroke> done = sketchPen_->finish();
        sketchPen_.reset();
        liveStroke_.strokes.clear();
        if (done.empty()) return SketchTouch::kNothing;
        Rect area;
        for (const SketchStroke& stroke : done) area = unite(area, sketchBounds(stroke.points, 0));
        layer->sketch = layer->sketch->with(std::move(done));
        refreshSketch(*layer);
        renderSketch(*layer, area, false);
    }
    if (layer->sketch == sketchBefore_) return SketchTouch::kNothing;
    HistoryEntry entry;
    entry.layer = layer->id;
    entry.hasSketch = true;
    entry.sketch = std::move(sketchBefore_);
    pushHistory(std::move(entry));
    return SketchTouch::kDrew;
}

void Renderer::sketchCancel() {
    const SketchMode mode = sketchMode_;
    sketchMode_ = SketchMode::kNone;
    sketchPen_.reset();
    liveStroke_.strokes.clear();
    Layer* layer = findLayer(activeLayer_);
    if (!layer || !layer->sketch) return;
    if (mode == SketchMode::kTurn && sketchTurned_) settleSketches();
    if (mode != SketchMode::kDraw && mode != SketchMode::kErase) return;
    layer->sketch = sketchBefore_;
    refreshSketch(*layer);
    renderSketch(*layer, {0, 0, width_, height_}, false);
}

void Renderer::drawSketchGuide(const float* matrix, int bufferWidth) {
    const Layer* layer = findLayer(activeLayer_);
    if (!layer || !layer->sketch || !layer->visible || sketchHandle_ <= 0.0f) return;
    // Along the screen's width, how many pixels a canvas pixel takes, however the canvas is turned.
    const float zoom = std::hypot(matrix[0], matrix[4]) * 0.5f * bufferWidth;
    const float pixel = 1.0f / std::max(zoom, 1e-4f);  // One screen pixel, in canvas pixels.
    handleSize_ = sketchHandle_ * pixel;
    vertices_.clear();
    const auto line = [&](float x1, float y1, float x2, float y2, float half, float alpha) {
        const float length = std::max(std::hypot(x2 - x1, y2 - y1), 1e-3f);
        const float nx = -(y2 - y1) / length * half, ny = (x2 - x1) / length * half;
        const float corners[6][2] = {{x1 - nx, y1 - ny}, {x2 - nx, y2 - ny}, {x2 + nx, y2 + ny},
                                     {x1 - nx, y1 - ny}, {x2 + nx, y2 + ny}, {x1 + nx, y1 + ny}};
        for (const auto& corner : corners) vertices_.insert(vertices_.end(), {corner[0], corner[1], 0.0f, 0.0f, alpha, 1.0f, 0.0f, 1.0f});
    };
    const float thin = sketchHandle_ * 0.055f * pixel;
    if (sketchMode_ == SketchMode::kCurve || awaitsCurve_) {
        for (size_t i = 2; i + 1 < curveLine_.size() && sketchMode_ == SketchMode::kCurve; i += 2) {
            line(curveLine_[i - 2], curveLine_[i - 1], curveLine_[i], curveLine_[i + 1], thin * 2.5f, 1.0f);
        }
    } else {
        const std::vector<float> lines = surface_.lines(sketchView_);
        for (size_t i = 0; i + 4 < lines.size(); i += 5) line(lines[i], lines[i + 1], lines[i + 2], lines[i + 3], thin, lines[i + 4]);
        if (sketchMode_ != SketchMode::kDraw && sketchMode_ != SketchMode::kErase) {
            // Two handles: a cross moves the surface, a slanted line with two ends resizes it.
            float spots[4];
            surface_.handles(sketchView_, handleSize_, static_cast<float>(width_), spots);
            const float size = handleSize_;
            for (int i = 0; i < 2; ++i) {
                const float x = spots[i * 2], y = spots[i * 2 + 1];
                constexpr int kSides = 28;
                for (int k = 0; k < kSides; ++k) {
                    const float a = k * 6.2831853f / kSides, b = (k + 1) * 6.2831853f / kSides;
                    line(x + std::cos(a) * size, y + std::sin(a) * size, x + std::cos(b) * size, y + std::sin(b) * size, thin * 1.4f, 0.9f);
                }
                const float arm = size * 0.45f;
                if (i == 0) {
                    line(x - arm, y, x + arm, y, thin * 1.4f, 0.9f);
                    line(x, y - arm, x, y + arm, thin * 1.4f, 0.9f);
                } else {
                    line(x - arm * 0.75f, y + arm * 0.75f, x + arm * 0.75f, y - arm * 0.75f, thin * 1.4f, 0.9f);
                    for (const float end : {-1.0f, 1.0f}) {
                        const float cx = x + end * arm * 0.8f, cy = y - end * arm * 0.8f;
                        line(cx, cy, cx - end * arm * 0.7f, cy, thin * 1.4f, 0.9f);
                        line(cx, cy, cx, cy + end * arm * 0.7f, thin * 1.4f, 0.9f);
                    }
                }
            }
        }
    }
    if (vertices_.empty()) return;
    constexpr float kGuide[3] = {0.52f, 0.36f, 0.27f};
    glUseProgram(stampProgram_);
    glUniformMatrix4fv(stampMatrix_, 1, GL_FALSE, matrix);
    glUniform1f(stampHardness_, 1.0f);
    glUniform1f(stampGrain_, 0.0f);
    glUniform1f(stampUseMask_, 0.0f);
    glUniform1f(stampUseTip_, 0.0f);
    glUniform1f(stampUseClone_, 0.0f);
    glUniform1f(stampPaperDepth_, 0.0f);
    glUniform1f(stampRough_, 0.0f);
    glUniform1f(stampWet_, 0.0f);
    glUniform3fv(stampColor_, 1, kGuide);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glBindVertexArray(vao_);
    glBindBuffer(GL_ARRAY_BUFFER, vbo_);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(vertices_.size() * sizeof(float)), vertices_.data(), GL_STREAM_DRAW);
    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(vertices_.size() / kStampFloats));
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindVertexArray(0);
    glDisable(GL_BLEND);
}

bool Renderer::undo() {
    bool changed = false;
    bool more = true;
    while (more && !undo_.empty()) {
        more = undo_.back().chained;
        changed = swapHistory(undo_, redo_) || changed;
    }
    return changed;
}

bool Renderer::redo() {
    bool changed = swapHistory(redo_, undo_);
    while (!redo_.empty() && redo_.back().chained) swapHistory(redo_, undo_);
    return changed;
}

void Renderer::compose(const float* projection, const float* view, int bufferWidth,
                       int bufferHeight) {
    resetState();
    glViewport(0, 0, bufferWidth, bufferHeight);
    glClearColor(kBackground[0], kBackground[1], kBackground[2], 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    float viewMatrix[16];
    float matrix[16];
    viewToMatrix(view, viewMatrix);
    multiply(projection, viewMatrix, matrix);
    drawScene(matrix, bufferWidth, bufferHeight, nullptr);
}

void Renderer::readComposite(int width, int height, void* pixels) {
    const GLint target = currentFramebuffer();
    resetState();
    showSelectionTint_ = false;
    GLuint texture = 0;
    GLuint fbo = 0;
    createTarget(width, height, texture, fbo);
    const float toCanvas[16] = {2.0f / width_, 0, 0, 0, 0, 2.0f / height_, 0, 0,
                                0,             0, 1, 0, -1, -1,            0, 1};
    glViewport(0, 0, width, height);
    drawCanvas(toCanvas);
    showSelectionTint_ = true;
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glDeleteFramebuffers(1, &fbo);
    glDeleteTextures(1, &texture);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
}

uint32_t Renderer::pickLayerColor(int x, int y) {
    if (x < 0 || y < 0 || x >= width_ || y >= height_) return 0;
    uint8_t pixel[4] = {};
    Rect spot;
    spot.left = x;
    spot.top = y;
    spot.right = x + 1;
    spot.bottom = y + 1;
    readLayerRegion(activeLayer_, spot, pixel);
    if (pixel[3] == 0) return 0;
    // Layers keep premultiplied color, so a soft edge is brought back to its full color.
    auto full = [&](uint8_t value) { return static_cast<uint32_t>(std::min(255, value * 255 / pixel[3])); };
    return 0xFF000000u | (full(pixel[0]) << 16) | (full(pixel[1]) << 8) | full(pixel[2]);
}

uint32_t Renderer::pickColor(int x, int y) {
    const GLint target = currentFramebuffer();
    resetState();
    GLuint texture = 0;
    GLuint fbo = 0;
    createTarget(1, 1, texture, fbo);
    const float toPixel[16] = {2.0f, 0, 0, 0, 0, 2.0f, 0, 0, 0, 0, 1, 0,
                               -2.0f * x - 1.0f, -2.0f * y - 1.0f, 0, 1};
    glViewport(0, 0, 1, 1);
    showSelectionTint_ = false;
    drawCanvas(toPixel);
    showSelectionTint_ = true;
    uint8_t pixel[4] = {};
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
    glDeleteFramebuffers(1, &fbo);
    glDeleteTextures(1, &texture);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return (pixel[0] << 16) | (pixel[1] << 8) | pixel[2];
}

}  // namespace cappuccino
