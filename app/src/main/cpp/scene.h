// The GPU scene: a glowing core, 3,000 flying rocks and a ring of columns, all made in code (OpenGL ES 3.0).
// Drawn off-screen at one fixed size, so the screen can't limit the speed. A small copy goes to the preview.
#pragma once
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "bench.h"
#include "scene_reference.h"

namespace scene {

// --- Shaders. All highp and whole-number noise, so every GPU draws the same picture.

inline const char *const HEAD = R"(#version 300 es
precision highp float; precision highp int; precision highp sampler2D; precision highp sampler2DShadow;
uniform mat4 viewProj, shadowMat;
uniform vec3 eye, camX, camY, camZ, sun; // camX and camY already hold the lens width
uniform float time;
const float NEAR = 0.5, FAR = 120.0, TAU = 6.2831853;
// Both numbers stay under 2^31: some graphics software cuts off bigger ones, and then the rocks fly in rows.
uint hash(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x2c1b3c6du; x ^= x >> 16; return x; }
float unit(uint x) { return float(hash(x) >> 8) / 16777216.0; }
float viewZ(float depth) { return NEAR * FAR / (FAR - depth * (FAR - NEAR)); }
)";

inline const char *const FULL_VS = R"(
out vec2 uv;
void main() { uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2); gl_Position = vec4(uv * 2.0 - 1.0, 1.0, 1.0); }
)";

// Stone, made once at the start: slope (xy), height, glowing cracks.
inline const char *const STONE_FS = R"(
in vec2 uv; out vec4 color;
float lattice(ivec2 p, int n, uint seed) { p &= n - 1; return unit(uint(p.x) + uint(p.y) * 1024u + seed * 7919u); }
float noise(vec2 p, int n, uint seed) {
    vec2 f = fract(p); ivec2 i = ivec2(floor(p)); f = f * f * (3.0 - 2.0 * f);
    return mix(mix(lattice(i, n, seed), lattice(i + ivec2(1, 0), n, seed), f.x),
               mix(lattice(i + ivec2(0, 1), n, seed), lattice(i + ivec2(1, 1), n, seed), f.x), f.y);
}
float height(vec2 p) {
    float h = 0.0, a = 0.5; int n = 8;
    for (int i = 0; i < 6; i++) { h += a * noise(p * float(n), n, uint(i)); a *= 0.5; n *= 2; }
    return h;
}
void main() {
    float e = 1.0 / 1024.0, h = height(uv);
    vec2 slope = vec2(height(uv + vec2(e, 0.0)) - h, height(uv + vec2(0.0, e)) - h) / e * 0.06;
    float c = 0.0, a = 0.6; int n = 4;
    for (int i = 0; i < 4; i++) { c += a * (1.0 - abs(2.0 * noise(uv * float(n), n, 40u + uint(i)) - 1.0)); a *= 0.5; n *= 2; }
    color = vec4(clamp(slope * 0.5 + 0.5, 0.0, 1.0), h, smoothstep(0.86, 1.06, c));
}
)";

inline const char *const OBJECT_VS = R"(
layout(location = 0) in vec3 pos; layout(location = 1) in vec3 nor;
uniform int kind; uniform bool shadow; // 0 floor, 1 column, 2 core, 3 rock
out vec3 world, normal, local; flat out float seed;
mat3 turn(vec3 a, float r) {
    float c = cos(r), s = sin(r); vec3 t = (1.0 - c) * a;
    return mat3(t.x * a + vec3(c, s * a.z, -s * a.y), t.y * a + vec3(-s * a.z, c, s * a.x), t.z * a + vec3(s * a.y, -s * a.x, c));
}
void main() {
    vec3 p = pos, n = nor, at = vec3(0.0);
    seed = 0.0;
    if (kind == 1) {
        float r = TAU * float(gl_InstanceID) / 24.0;
        at = vec3(cos(r) * 21.0, 0.0, sin(r) * 21.0);
        seed = unit(uint(gl_InstanceID));
    } else if (kind == 2) {
        mat3 m = turn(vec3(0.0, 1.0, 0.0), TAU * time / 40.0);
        p = m * p; n = m * n; at = vec3(0.0, 5.0, 0.0);
    } else if (kind == 3) {
        uint id = uint(gl_InstanceID) * 8u + 100u;
        seed = unit(id);
        float ring = unit(id + 1u), r = TAU * (unit(id + 2u) + time * (1.0 + floor(ring * 2.99)) / 80.0);
        float d = 5.5 + 5.0 * ring + unit(id + 3u), size = 0.045 + 0.17 * pow(unit(id + 4u), 4.0);
        vec3 axis = normalize(vec3(unit(id + 5u), unit(id + 6u), unit(id + 7u)) - 0.499);
        mat3 m = turn(axis, TAU * (seed + time * (2.0 + floor(seed * 4.0)) / 40.0));
        p = m * p * size; n = m * n;
        at = vec3(cos(r) * d, 5.0 + (unit(id + 3u) - 0.5) * 1.6 - 0.6 + sin(r) * d * 0.12, sin(r) * d);
    }
    local = pos; normal = n; world = p + at;
    gl_Position = (shadow ? shadowMat : viewProj) * vec4(world, 1.0);
}
)";

inline const char *const SHADOW_FS = "void main() {}\n";

inline const char *const OBJECT_FS = R"(
in vec3 world, normal, local; flat in float seed; out vec4 color;
uniform int kind; uniform sampler2D stone; uniform sampler2DShadow shadowMap;
const float PI = 3.14159265;
vec3 shine(vec3 n, vec3 v, vec3 l, vec3 base, float rough, float metal) {
    float nl = max(dot(n, l), 0.0), nv = max(dot(n, v), 0.001);
    vec3 h = normalize(l + v + 1e-5);
    float a = rough * rough, a2 = a * a, nh = max(dot(n, h), 0.0), d = nh * nh * (a2 - 1.0) + 1.0, k = a * 0.5;
    vec3 f0 = mix(vec3(0.04), base, metal), f = f0 + (1.0 - f0) * pow(1.0 - max(dot(h, v), 0.0), 5.0);
    float g = 0.25 / ((nl * (1.0 - k) + k) * (nv * (1.0 - k) + k));
    return (base * (1.0 - metal) * (1.0 - f) / PI + f * g * a2 / (PI * d * d)) * nl;
}
void main() {
    vec3 n = normalize(normal), v = normalize(eye - world);
    vec3 q = kind >= 2 ? local * (kind == 3 ? 0.35 : 0.3) + seed * 7.0 : world * 0.16 + seed;
    vec3 w = pow(abs(n), vec3(4.0)); w /= w.x + w.y + w.z;
    // The stone from three sides, coarse and fine.
    vec4 x = texture(stone, q.zy), y = texture(stone, q.xz), z = texture(stone, q.xy);
    vec4 x2 = texture(stone, q.zy * 4.7), y2 = texture(stone, q.xz * 4.7), z2 = texture(stone, q.xy * 4.7);
    vec4 s = x * w.x + y * w.y + z * w.z, s2 = x2 * w.x + y2 * w.y + z2 * w.z;
    vec2 sx = x.xy + x2.xy - 1.0, sy = y.xy + y2.xy - 1.0, sz = z.xy + z2.xy - 1.0;
    n = normalize(n - 0.9 * (w.x * vec3(0.0, sx.y, sx.x) + w.y * vec3(sy.x, 0.0, sy.y) + w.z * vec3(sz, 0.0)));
    float h = s.z * 0.65 + s2.z * 0.35;
    vec3 base = mix(vec3(0.10, 0.11, 0.14), vec3(0.42, 0.40, 0.38), smoothstep(0.3, 0.7, h));
    float rough = mix(0.75, 0.35, h), metal = 0.0;
    if (kind == 0) { // polished tiles
        vec2 t = abs(fract(world.xz * 0.4) - 0.5);
        float gap = smoothstep(0.47, 0.49, max(t.x, t.y));
        base = mix(base * 0.7, vec3(0.02), gap); rough = mix(rough * 0.6, 0.9, gap);
    }
    if (kind == 3) { metal = step(0.6, seed); base = mix(base, vec3(0.75, 0.52, 0.30), metal * 0.8); rough = mix(rough, 0.35, metal); }

    vec4 sc = shadowMat * vec4(world + normalize(normal) * 0.06, 1.0);
    vec3 sp = sc.xyz * 0.5 + 0.5;
    float lit = 0.0;
    for (int i = 0; i < 16; i++) lit += texture(shadowMap, vec3(sp.xy + (vec2(i & 3, i >> 2) - 1.5) * 1.3 / 2048.0, sp.z - 0.0008));
    vec3 light = shine(n, v, sun, base, rough, metal) * vec3(0.75, 0.9, 1.25) * 2.0 * lit / 16.0;
    // 24 colored lamps circle the core.
    for (int i = 0; i < 24; i++) {
        float f = float(i), r = TAU * (f / 24.0 + time * (float(i & 1) * 2.0 - 1.0) / 80.0), d = 7.0 + 9.0 * float(i % 3) * 0.5;
        vec3 at = vec3(cos(r) * d, 1.2 + 2.6 * float(i % 4), sin(r) * d), l = at - world;
        float d2 = dot(l, l);
        vec3 tint = 0.5 + 0.5 * cos(TAU * (f / 24.0 * 2.0 + vec3(0.0, 0.35, 0.62)));
        light += shine(n, v, l * inversesqrt(d2 + 1e-4), base, rough, metal) * tint * 9.0 / (d2 + 1.0);
    }
    vec3 l = vec3(0.0, 5.0, 0.0) - world; // the core itself lights everything around it
    float d2 = dot(l, l);
    if (kind != 2) light += shine(n, v, l * inversesqrt(d2 + 1e-4), base, rough, metal) * vec3(1.0, 0.36, 0.08) * 260.0 / (d2 + 4.0);
    light += base * mix(vec3(0.03, 0.02, 0.02), vec3(0.05, 0.07, 0.11), n.y * 0.5 + 0.5);
    if (kind == 2) {
        float heat = clamp(s.w * 1.2 + s2.w * 0.35, 0.0, 1.0);
        light += vec3(1.0, 0.30, 0.05) * (0.12 + 9.0 * heat * heat) + vec3(0.6, 0.35, 0.1) * 4.0 * pow(heat, 6.0);
    }
    float fog = 1.0 - exp(-0.00035 * dot(world - eye, world - eye));
    light = mix(light, vec3(0.020, 0.028, 0.050), fog);
    color = vec4(sqrt(clamp(light / 8.0, 0.0, 1.0)), 1.0);
}
)";

inline const char *const SKY_FS = R"(
in vec2 uv; out vec4 color;
void main() {
    vec3 d = normalize(camZ + camX * (uv.x * 2.0 - 1.0) + camY * (uv.y * 2.0 - 1.0));
    vec3 c = mix(vec3(0.020, 0.028, 0.050), vec3(0.004, 0.006, 0.016), clamp(d.y * 2.5, 0.0, 1.0));
    color = vec4(sqrt(c / 8.0), 1.0);
}
)";

// Soft shadows in corners, half size.
inline const char *const CORNER_FS = R"(
in vec2 uv; out vec4 color; uniform sampler2D depth;
vec3 at(vec2 p) { float z = viewZ(textureLod(depth, p, 0.0).r); return vec3((p * 2.0 - 1.0) * vec2(length(camX), length(camY)) * z, z); }
void main() {
    vec3 p = at(uv), n = normalize(cross(dFdx(p), dFdy(p)) + vec3(0.0, 0.0, 1e-7));
    if (n.z > 0.0) n = -n;
    float a = TAU * unit(uint(gl_FragCoord.x) + uint(gl_FragCoord.y) * 4096u), dark = 0.0;
    for (int i = 0; i < 16; i++) {
        float r = a + float(i) * 2.39996, d = (float(i) + 0.5) / 16.0 * 0.9 / p.z;
        vec3 q = at(uv + vec2(cos(r) * 0.5625, sin(r)) * d) - p;
        dark += max(dot(q, n) - 0.02 * p.z * 0.1, 0.0) / (dot(q, q) + 0.05);
    }
    color = vec4(clamp(1.0 - dark * 0.11, 0.0, 1.0));
}
)";

inline const char *const BRIGHT_FS = R"(
in vec2 uv; out vec4 color; uniform sampler2D source;
void main() {
    vec2 e = 1.0 / vec2(textureSize(source, 0)); vec3 c = vec3(0.0);
    for (int i = 0; i < 4; i++) { vec3 s = texture(source, uv + (vec2(i & 1, i >> 1) * 2.0 - 1.0) * e).rgb; c += s * s * 2.0; }
    color = vec4(sqrt(clamp(max(c - 0.9, 0.0) / 8.0, 0.0, 1.0)), 1.0);
}
)";

inline const char *const BLUR_FS = R"(
in vec2 uv; out vec4 color; uniform sampler2D source; uniform vec2 way;
void main() {
    vec2 e = way / vec2(textureSize(source, 0)); vec3 c = vec3(0.0); float sum = 0.0;
    for (int i = -10; i <= 10; i++) { float w = exp(-float(i * i) / 40.0); vec3 s = texture(source, uv + e * float(i) * 1.5).rgb; c += s * s * w; sum += w; }
    color = vec4(sqrt(c / sum), 1.0);
}
)";

// Everything together: light beams through the dusty air (48 steps per pixel), glow, corners, film look.
inline const char *const FINAL_FS = R"(
in vec2 uv; out vec4 color;
uniform sampler2D source, depth, corners, glow; uniform sampler2DShadow shadowMap;
void main() {
    vec3 c = texture(source, uv).rgb; c = c * c * 8.0 * texture(corners, uv).r;
    float z = min(viewZ(textureLod(depth, uv, 0.0).r), 45.0);
    vec3 ray = camZ + camX * (uv.x * 2.0 - 1.0) + camY * (uv.y * 2.0 - 1.0), beam = vec3(0.0);
    float jitter = unit(uint(gl_FragCoord.x) + uint(gl_FragCoord.y) * 4096u);
    for (int i = 0; i < 48; i++) {
        vec3 p = eye + ray * z * (float(i) + jitter) / 48.0;
        vec3 s = (shadowMat * vec4(p, 1.0)).xyz * 0.5 + 0.5, l = p - vec3(0.0, 5.0, 0.0);
        float dust = exp(-0.16 * max(p.y, 0.0));
        beam += vec3(0.30, 0.42, 0.70) * textureLod(shadowMap, s, 0.0) * dust * 0.009 + vec3(1.0, 0.32, 0.07) * 0.22 / (dot(l, l) + 3.0);
    }
    c += beam * z / 48.0;
    vec3 g = texture(glow, uv).rgb; c += g * g * 8.0 * 0.55;
    c = c * (2.51 * c + 0.03) / (c * (2.43 * c + 0.59) + 0.14);
    vec2 q = uv - 0.5;
    color = vec4(pow(clamp(c * (1.0 - 0.7 * dot(q, q)), 0.0, 1.0), vec3(1.0 / 2.2)), 1.0);
}
)";

inline const char *const COPY_FS = R"(
in vec2 uv; out vec4 color; uniform sampler2D source;
void main() { color = vec4(texture(source, uv).rgb, 1.0); }
)";

// The average color of 16x9 tiles, for checking the picture.
inline const char *const TILES_FS = R"(
in vec2 uv; out vec4 color; uniform sampler2D source;
void main() {
    vec2 corner = floor(gl_FragCoord.xy) / vec2(16.0, 9.0); vec3 c = vec3(0.0);
    for (int i = 0; i < 400; i++) c += textureLod(source, corner + (vec2(i % 20, i / 20) + 0.5) / 20.0 / vec2(16.0, 9.0), 0.0).rgb;
    color = vec4(c / 400.0, 1.0);
}
)";

// --- A little 3D math

struct V3 { float x, y, z; };
inline V3 operator+(V3 a, V3 b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
inline V3 operator-(V3 a, V3 b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
inline V3 operator*(V3 a, float f) { return {a.x * f, a.y * f, a.z * f}; }
inline float dot(V3 a, V3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline V3 cross(V3 a, V3 b) { return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; }
inline V3 norm(V3 a) { return a * (1 / std::sqrt(std::max(1e-12f, dot(a, a)))); }

struct M4 { float m[16]; };
// Looks from eye along z. persp: w = distance, otherwise a flat (sun) view.
inline M4 look(V3 eye, V3 x, V3 y, V3 z, float sx, float sy, float near, float far, bool persp) {
    float a = persp ? (far + near) / (far - near) : 2 / (far - near), b = persp ? -2 * far * near / (far - near) : -(far + near) / (far - near);
    M4 r{};
    V3 rows[3] = {x * sx, y * sy, z * a};
    float t[3] = {-dot(rows[0], eye), -dot(rows[1], eye), -dot(rows[2], eye) + b};
    for (int i = 0; i < 3; i++) { r.m[i] = rows[i].x; r.m[4 + i] = rows[i].y; r.m[8 + i] = rows[i].z; r.m[12 + i] = t[i]; }
    if (persp) { r.m[3] = z.x; r.m[7] = z.y; r.m[11] = z.z; r.m[15] = -dot(z, eye); } else r.m[15] = 1;
    return r;
}

// --- Shapes

struct Shape {
    std::vector<float> v; // position, direction
    std::vector<uint32_t> i;
    GLuint vao = 0;
    void add(V3 p, V3 n) { v.insert(v.end(), {p.x, p.y, p.z, n.x, n.y, n.z}); }
    void grid(int w, int h) { // joins (w+1) x (h+1) points
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            uint32_t a = y * (w + 1) + x, b = a + 1, c = a + w + 1, d = c + 1;
            i.insert(i.end(), {a, b, c, b, d, c});
        }
    }
};

inline Shape makeFloor() {
    Shape s;
    const int N = 64;
    for (int y = 0; y <= N; y++) for (int x = 0; x <= N; x++) s.add({(float(x) / N - .5f) * 160, 0, (float(y) / N - .5f) * 160}, {0, 1, 0});
    s.grid(N, N);
    return s;
}

inline Shape makeColumn() {
    Shape s;
    const int W = 120, H = 40;
    auto at = [](float u, float h) {
        float r = 1.1f + 0.07f * std::fabs(std::sin(u * 6.2831853f * 10)) + 0.5f * std::exp(-h * 2.2f) + 0.5f * std::exp((h - 14) * 2.2f);
        return V3{std::cos(u * 6.2831853f) * r, h, std::sin(u * 6.2831853f) * r};
    };
    for (int y = 0; y <= H; y++) for (int x = 0; x <= W; x++) {
        float u = float(x) / W, h = 14.f * y / H;
        s.add(at(u, h), norm(cross(at(u, h + .01f) - at(u, h - .01f), at(u + .001f, h) - at(u - .001f, h))));
    }
    s.grid(W, H);
    return s;
}

inline Shape makeCore() { // a torus knot
    Shape s;
    const int W = 48, H = 900;
    auto line = [](float t) {
        float a = t * 6.2831853f, r = 2.1f + 0.85f * std::cos(3 * a);
        return V3{r * std::cos(2 * a), 1.15f * std::sin(3 * a), r * std::sin(2 * a)};
    };
    for (int y = 0; y <= H; y++) {
        float t = float(y % H) / H;
        V3 c = line(t), f = norm(line(t + .001f) - line(t - .001f)), side = norm(cross(f, {0, 1, 0})), up = cross(side, f);
        for (int x = 0; x <= W; x++) {
            float a = 6.2831853f * float(x % W) / W;
            V3 n = side * std::cos(a) + up * std::sin(a);
            s.add(c + n * 0.62f, n);
        }
    }
    s.grid(W, H);
    return s;
}

inline Shape makeRock() {
    const float g = 1.618034f;
    std::vector<V3> p = {{-1, g, 0}, {1, g, 0}, {-1, -g, 0}, {1, -g, 0}, {0, -1, g}, {0, 1, g}, {0, -1, -g}, {0, 1, -g}, {g, 0, -1}, {g, 0, 1}, {-g, 0, -1}, {-g, 0, 1}};
    Shape s;
    s.i = {0,11,5, 0,5,1, 0,1,7, 0,7,10, 0,10,11, 1,5,9, 5,11,4, 11,10,2, 10,7,6, 7,1,8, 3,9,4, 3,4,2, 3,2,6, 3,6,8, 3,8,9, 4,9,5, 2,4,11, 6,2,10, 8,6,7, 9,8,1};
    for (V3 &q : p) q = norm(q);
    for (int round = 0; round < 2; round++) {
        std::map<std::pair<uint32_t, uint32_t>, uint32_t> mid;
        std::vector<uint32_t> next;
        auto half = [&](uint32_t a, uint32_t b) {
            auto [it, fresh] = mid.try_emplace(std::minmax(a, b), uint32_t(p.size()));
            if (fresh) p.push_back(norm(p[a] + p[b]));
            return it->second;
        };
        for (size_t k = 0; k < s.i.size(); k += 3) {
            uint32_t a = s.i[k], b = s.i[k + 1], c = s.i[k + 2], ab = half(a, b), bc = half(b, c), ca = half(c, a);
            next.insert(next.end(), {a, ab, ca, b, bc, ab, c, ca, bc, ab, bc, ca});
        }
        s.i = next;
    }
    for (V3 &q : p) q = q * (1 + 0.22f * std::sin(q.x * 4.1f + 1) * std::sin(q.y * 3.7f + 2) + 0.16f * std::sin(q.z * 5.3f + q.x * 2.9f));
    std::vector<V3> n(p.size(), V3{0, 0, 0});
    for (size_t k = 0; k < s.i.size(); k += 3) {
        V3 f = cross(p[s.i[k + 1]] - p[s.i[k]], p[s.i[k + 2]] - p[s.i[k]]);
        for (int j = 0; j < 3; j++) n[s.i[k + j]] = n[s.i[k + j]] + f;
    }
    for (size_t k = 0; k < p.size(); k++) s.add(p[k], norm(n[k]));
    return s;
}

// --- The preview window. The app hands it over and takes it back from another thread, so there is a lock.

inline std::mutex previewLock;
inline EGLNativeWindowType previewWindow{};
inline int previewVersion = 0;

constexpr double FAILED = -3;
constexpr int WIDTH = 2560, HEIGHT = 1440, SHADOW = 2048, ROCKS = 3000, COLUMNS = 24;

class Scene {
    using Clock = std::chrono::steady_clock;
    struct Target { GLuint fbo = 0, tex = 0; int w = 0, h = 0; };

    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config{};
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface small = EGL_NO_SURFACE, window = EGL_NO_SURFACE;
    int seenPreview = 0;
    Clock::time_point lastPreview{};
    int width = 0, height = 0;
    Target shadow, main, corners, bright, blurred, final, tiles, stone;
    GLuint mainDepth = 0, empty = 0;
    GLuint stoneP = 0, shadowP = 0, objectP = 0, skyP = 0, cornerP = 0, brightP = 0, blurP = 0, finalP = 0, copyP = 0, tilesP = 0;
    Shape shapes[4];
    double clock = 0; // seconds of film shown so far

    GLuint program(const char *vs, const char *fs) {
        GLuint p = glCreateProgram();
        const char *body[2] = {vs, fs};
        for (int k = 0; k < 2; k++) {
            GLuint s = glCreateShader(k ? GL_FRAGMENT_SHADER : GL_VERTEX_SHADER);
            const char *text[2] = {HEAD, body[k]};
            glShaderSource(s, 2, text, nullptr);
            glCompileShader(s);
            GLint ok = 0;
            glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
            if (!ok && error.empty()) { char log[600] = ""; glGetShaderInfoLog(s, sizeof log, nullptr, log); error = std::string("shader: ") + log; }
            glAttachShader(p, s);
            glDeleteShader(s);
        }
        glLinkProgram(p);
        GLint ok = 0;
        glGetProgramiv(p, GL_LINK_STATUS, &ok);
        if (!ok && error.empty()) { char log[600] = ""; glGetProgramInfoLog(p, sizeof log, nullptr, log); error = std::string("program: ") + log; }
        return p;
    }

    GLuint texture(GLenum format, int w, int h, GLint filter, int levels = 1) {
        GLuint t;
        glGenTextures(1, &t);
        glBindTexture(GL_TEXTURE_2D, t);
        glTexStorage2D(GL_TEXTURE_2D, levels, format, w, h);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, levels > 1 ? GL_LINEAR_MIPMAP_LINEAR : filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        GLint wrap = levels > 1 ? GL_REPEAT : GL_CLAMP_TO_EDGE;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
        return t;
    }

    Target target(GLenum format, int w, int h, GLuint depth = 0, int levels = 1) {
        Target t;
        t.w = w; t.h = h;
        glGenFramebuffers(1, &t.fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo);
        if (format) {
            t.tex = texture(format, w, h, GL_LINEAR, levels);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t.tex, 0);
        }
        if (depth) glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depth, 0);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE && error.empty()) error = "this GPU can't draw into a picture of this kind";
        return t;
    }

    static void bind(GLuint p, const char *name, int unit, GLuint tex) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, tex);
        glUniform1i(glGetUniformLocation(p, name), unit);
    }

    void full(const Target &t, GLuint p) {
        glBindFramebuffer(GL_FRAMEBUFFER, t.fbo);
        glViewport(0, 0, t.w, t.h);
        glUseProgram(p);
    }
    void triangle() { glBindVertexArray(empty); glDrawArrays(GL_TRIANGLES, 0, 3); }

    struct Camera { V3 eye, x, y, z, sun; M4 view, shade; float time; };
    static Camera camera(float t) {
        Camera c;
        float r = 6.2831853f * t / 80;
        c.time = t;
        c.eye = {std::cos(r) * 15.5f, 9.0f + 1.0f * std::sin(r * 4), std::sin(r) * 15.5f};
        c.z = norm(V3{0, 4.3f, 0} - c.eye);
        V3 x = norm(cross(c.z, {0, 1, 0})), y = cross(x, c.z);
        const float ty = 0.5f, tx = ty * 16 / 9;
        c.view = look(c.eye, x, y, c.z, 1 / tx, 1 / ty, 0.5f, 120, true);
        c.x = x * tx; c.y = y * ty;
        c.sun = norm({0.55f, 1.0f, 0.35f});
        V3 z = c.sun * -1, sx = norm(cross(z, {0, 1, 0})), sy = cross(sx, z);
        c.shade = look(V3{0, 5, 0} + c.sun * 45, sx, sy, z, 1 / 27.f, 1 / 27.f, 1, 90, false);
        return c;
    }
    static void place(GLuint p, const Camera &c) {
        glUniformMatrix4fv(glGetUniformLocation(p, "viewProj"), 1, false, c.view.m);
        glUniformMatrix4fv(glGetUniformLocation(p, "shadowMat"), 1, false, c.shade.m);
        auto v = [&](const char *n, V3 q) { glUniform3f(glGetUniformLocation(p, n), q.x, q.y, q.z); };
        v("eye", c.eye); v("camX", c.x); v("camY", c.y); v("camZ", c.z); v("sun", c.sun);
        glUniform1f(glGetUniformLocation(p, "time"), c.time);
    }
    void objects(GLuint p) {
        const int count[4] = {1, COLUMNS, 1, ROCKS};
        for (int k = 3; k >= 0; k--) {
            glUniform1i(glGetUniformLocation(p, "kind"), k);
            glBindVertexArray(shapes[k].vao);
            glDrawElementsInstanced(GL_TRIANGLES, GLsizei(shapes[k].i.size()), GL_UNSIGNED_INT, nullptr, count[k]);
        }
    }

    void frame(float t) {
        Camera c = camera(t);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(true);
        glDepthFunc(GL_LEQUAL);
        full(shadow, shadowP);
        glClear(GL_DEPTH_BUFFER_BIT);
        place(shadowP, c);
        glUniform1i(glGetUniformLocation(shadowP, "shadow"), 1);
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(2, 4);
        objects(shadowP);
        glDisable(GL_POLYGON_OFFSET_FILL);

        full(main, objectP);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        place(objectP, c);
        glUniform1i(glGetUniformLocation(objectP, "shadow"), 0);
        bind(objectP, "stone", 0, stone.tex);
        bind(objectP, "shadowMap", 1, shadow.tex);
        objects(objectP);
        glUseProgram(skyP);
        place(skyP, c);
        triangle();
        glDisable(GL_DEPTH_TEST);

        full(corners, cornerP);
        place(cornerP, c);
        bind(cornerP, "depth", 0, mainDepth);
        triangle();
        full(bright, brightP);
        bind(brightP, "source", 0, main.tex);
        triangle();
        for (int k = 0; k < 4; k++) {
            full(k % 2 ? bright : blurred, blurP);
            bind(blurP, "source", 0, k % 2 ? blurred.tex : bright.tex);
            float far = k < 2 ? 1.f : 2.5f;
            glUniform2f(glGetUniformLocation(blurP, "way"), k % 2 ? 0 : far, k % 2 ? far : 0);
            triangle();
        }
        full(final, finalP);
        place(finalP, c);
        bind(finalP, "source", 0, main.tex);
        bind(finalP, "depth", 1, mainDepth);
        bind(finalP, "corners", 2, corners.tex);
        bind(finalP, "glow", 3, bright.tex);
        bind(finalP, "shadowMap", 4, shadow.tex);
        triangle();
    }

    // At most 30 times a second and into spare buffers, so the screen never holds the test up.
    void preview() {
        auto now = Clock::now();
        if (now - lastPreview < std::chrono::milliseconds(33)) return;
        lastPreview = now;
        std::lock_guard<std::mutex> hold(previewLock);
        if (seenPreview != previewVersion) {
            seenPreview = previewVersion;
            if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
            window = previewWindow ? eglCreateWindowSurface(display, config, previewWindow, nullptr) : EGL_NO_SURFACE;
        }
        if (window == EGL_NO_SURFACE || !previewWindow) return;
        if (eglMakeCurrent(display, window, window, context)) {
            eglSwapInterval(display, 0);
            EGLint w = 0, h = 0;
            eglQuerySurface(display, window, EGL_WIDTH, &w);
            eglQuerySurface(display, window, EGL_HEIGHT, &h);
            Target screen; screen.w = w; screen.h = h;
            full(screen, copyP);
            bind(copyP, "source", 0, final.tex);
            triangle();
            eglSwapBuffers(display, window);
        }
        eglMakeCurrent(display, small, small, context);
    }

    // Waits until the GPU has really finished a frame.
    bool finish(GLsync &s) {
        if (!s) return true;
        GLenum r = GL_TIMEOUT_EXPIRED;
        for (int k = 0; k < 60 && r == GL_TIMEOUT_EXPIRED; k++) r = glClientWaitSync(s, GL_SYNC_FLUSH_COMMANDS_BIT, 500000000);
        glDeleteSync(s);
        s = nullptr;
        return r == GL_ALREADY_SIGNALED || r == GL_CONDITION_SATISFIED;
    }

public:
    std::string error, gpu;
    uint8_t seen[16 * 9 * 3] = {};
    int worst = 255; // the biggest difference in one tile

    bool open(int w, int h) {
        width = w; height = h;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        const EGLint want[] = {EGL_RENDERABLE_TYPE, 0x40 /* ES 3 */, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
        const EGLint offscreen[] = {EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_NONE};
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE}, one[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        EGLint n = 0;
        if (!eglInitialize(display, nullptr, nullptr)) return error = "the GPU didn't start", false;
        if (!eglChooseConfig(display, want, &config, 1, &n) || !n) eglChooseConfig(display, offscreen, &config, 1, &n);
        if (n) context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
        if (context != EGL_NO_CONTEXT) small = eglCreatePbufferSurface(display, config, one);
        if (small == EGL_NO_SURFACE || !eglMakeCurrent(display, small, small, context)) return error = "no OpenGL ES 3 on this phone", false;
        auto text = [](GLenum e) { auto s = reinterpret_cast<const char *>(glGetString(e)); return std::string(s ? s : ""); };
        gpu = text(GL_RENDERER) + " | " + text(GL_VERSION);

        glGenVertexArrays(1, &empty);
        shapes[0] = makeFloor(); shapes[1] = makeColumn(); shapes[2] = makeCore(); shapes[3] = makeRock();
        for (Shape &s : shapes) {
            GLuint b[2];
            glGenVertexArrays(1, &s.vao);
            glBindVertexArray(s.vao);
            glGenBuffers(2, b);
            glBindBuffer(GL_ARRAY_BUFFER, b[0]);
            glBufferData(GL_ARRAY_BUFFER, s.v.size() * 4, s.v.data(), GL_STATIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, b[1]);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER, s.i.size() * 4, s.i.data(), GL_STATIC_DRAW);
            for (GLuint k = 0; k < 2; k++) {
                glEnableVertexAttribArray(k);
                glVertexAttribPointer(k, 3, GL_FLOAT, false, 24, reinterpret_cast<const void *>(size_t(k * 12)));
            }
        }
        stoneP = program(FULL_VS, STONE_FS); shadowP = program(OBJECT_VS, SHADOW_FS); objectP = program(OBJECT_VS, OBJECT_FS);
        skyP = program(FULL_VS, SKY_FS); cornerP = program(FULL_VS, CORNER_FS); brightP = program(FULL_VS, BRIGHT_FS);
        blurP = program(FULL_VS, BLUR_FS); finalP = program(FULL_VS, FINAL_FS); copyP = program(FULL_VS, COPY_FS); tilesP = program(FULL_VS, TILES_FS);
        if (!error.empty()) return false;

        GLuint depth = texture(GL_DEPTH_COMPONENT24, SHADOW, SHADOW, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
        shadow = target(0, SHADOW, SHADOW, depth);
        shadow.tex = depth;
        mainDepth = texture(GL_DEPTH_COMPONENT24, w, h, GL_NEAREST);
        main = target(GL_RGB10_A2, w, h, mainDepth);
        corners = target(GL_RGBA8, w / 2, h / 2);
        bright = target(GL_RGB10_A2, w / 4, h / 4);
        blurred = target(GL_RGB10_A2, w / 4, h / 4);
        final = target(GL_RGBA8, w, h);
        tiles = target(GL_RGBA8, 16, 9);
        stone = target(GL_RGBA8, 1024, 1024, 0, 11);
        if (!error.empty()) return false;
        full(stone, stoneP);
        triangle();
        glBindTexture(GL_TEXTURE_2D, stone.tex);
        glGenerateMipmap(GL_TEXTURE_2D);
        glFinish();
        GLenum e = glGetError();
        if (e) error = "OpenGL error " + std::to_string(e);
        return !e;
    }

    // Draws for this long. Returns finished frames per second, or CANCELLED or FAILED.
    double run(int millis) {
        GLsync flying[2] = {};
        glFinish();
        auto start = Clock::now(), last = start, end = start + std::chrono::milliseconds(millis);
        int n = 0;
        bool ok = true;
        while (ok && last < end && !bench::cancelled) {
            ok = finish(flying[n % 2]); // never more than two frames waiting
            frame(float(std::fmod(clock, 80.0)));
            flying[n % 2] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            glFlush();
            n++;
            preview();
            auto now = Clock::now();
            clock += std::chrono::duration<double>(now - last).count();
            last = now;
        }
        ok = finish(flying[n % 2]) && ok;
        ok = finish(flying[(n + 1) % 2]) && ok;
        double seconds = std::chrono::duration<double>(Clock::now() - start).count();
        if (bench::cancelled) return bench::CANCELLED;
        return ok && glGetError() == GL_NO_ERROR ? n / seconds : FAILED;
    }

    // Draws one fixed moment and compares it with the right picture, in 16x9 tiles.
    // Returns the average difference in color steps (0 to 255). GPUs round a little differently, so 0 isn't needed.
    double check() {
        frame(5);
        full(tiles, tilesP);
        bind(tilesP, "source", 0, final.tex);
        triangle();
        uint8_t rgba[16 * 9 * 4] = {};
        glPixelStorei(GL_PACK_ALIGNMENT, 1);
        glReadPixels(0, 0, 16, 9, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
        if (glGetError() != GL_NO_ERROR) return 255;
        double sum = 0;
        worst = 0;
        for (int k = 0; k < 16 * 9; k++) for (int c = 0; c < 3; c++) {
            seen[k * 3 + c] = rgba[k * 4 + c];
            int off = std::abs(int(rgba[k * 4 + c]) - int(REFERENCE[k * 3 + c]));
            sum += off;
            worst = std::max(worst, off);
        }
        return sum / sizeof seen;
    }

    // Leaving out the rocks, core, columns, shadows, lamps or glow each goes over one of these limits.
    static constexpr double MAX_AVERAGE = 3;
    static constexpr int MAX_TILE = 30;
    bool right(double average) const { return average <= MAX_AVERAGE && worst <= MAX_TILE; }

    // The whole picture, for the test on a computer.
    std::vector<uint8_t> photo(float t) {
        frame(t);
        std::vector<uint8_t> rgba(size_t(width) * height * 4);
        glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
        return rgba;
    }

    ~Scene() {
        if (display == EGL_NO_DISPLAY) return;
        std::lock_guard<std::mutex> hold(previewLock);
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
        if (small != EGL_NO_SURFACE) eglDestroySurface(display, small);
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context); // also frees every picture and shape
        eglReleaseThread();
    }
};

} // namespace scene
