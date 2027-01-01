#pragma once

#include <algorithm>
#include <cmath>
#include <functional>

#include "scene.h"

namespace cappuccino {

inline constexpr float kPi = 3.14159265f;
inline constexpr float kGlass = 0.55f, kRoof = 0.24f, kDoor = 0.42f, kStreet = 0.2f, kLeaves = 0.16f, kRock = 0.13f, kWater = 0.3f, kTrim = -0.02f;

inline float mix(float a, float b, float t) { return a + (b - a) * t; }
inline float ease(float low, float high, float v) {
    const float t = std::clamp((v - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

// Where something sits in what holds it.
struct Frame {
    Vec3 origin;
    Vec3 x{1, 0, 0}, y{0, 1, 0}, z{0, 0, 1};
    Vec3 at(Vec3 p) const { return origin + x * p.x + y * p.y + z * p.z; }
    Vec3 along(Vec3 v) const { return x * v.x + y * v.y + z * v.z; }
    Frame inside(const Frame& child) const { return {at(child.origin), along(child.x), along(child.y), along(child.z)}; }
};

inline Frame turnedBy(Vec3 origin, float yaw) {
    const float c = std::cos(yaw), s = std::sin(yaw);
    return {origin, {c, 0, -s}, {0, 1, 0}, {s, 0, c}};
}

// What every made-up place and thing is built with: rolls of the dice, and patches of surface.
class SceneBuilder {
public:
    explicit SceneBuilder(const ScenePlan& from) : plan(from) {}

protected:
    const ScenePlan& plan;
    SceneMesh mesh;
    Frame frame;         // What's being built, inside its building.
    Frame site;          // The building in the town.
    int id = 0;          // The building's number, so each rolls its own.
    int paint = 0;       // Keeps neighbors apart, so a line shows between them.
    bool fine = true;    // Whether windows get depth, frames, and sills.
    float cell = 1.6f;   // The longest side of a patch, so light and bends have points to land on.
    // How the building moves, by its height.
    float tall = 0.0f, leanX = 0.0f, leanZ = 0.0f, swayX = 0.0f, twist = 0.0f, belly = 0.0f;

    // A number from 0 to 1 that only depends on the seed, the building, and what it's for. Sliders
    // never shift the rolls, so a place changes smoothly as you move them.
    float roll(ScenePart part, int key) const {
        uint32_t h = plan.seeds[part] * 0x9E3779B9u ^ (static_cast<uint32_t>(id) * 0x85EBCA6Bu + static_cast<uint32_t>(key) * 0xC2B2AE35u);
        h ^= h >> 16, h *= 0x7FEB352Du, h ^= h >> 15, h *= 0x846CA68Bu, h ^= h >> 16;
        return static_cast<float>(h >> 8) / 16777216.0f;
    }
    float roll(ScenePart part, int key, float low, float high) const { return mix(low, high, roll(part, key)); }
    // A real measure that strays by up to [stray] of itself as the place gets fantastic.
    float stretched(ScenePart part, int key, float real, float stray) const {
        return real * (1.0f + plan.fantasy * stray * (roll(part, key) * 2.0f - 1.0f));
    }

    Vec3 place(Vec3 local) const {
        Vec3 p = frame.at(local);
        if (tall > 0.0f) {
            const float up = std::max(0.0f, p.y / tall);
            const float turn = twist * up, wide = 1.0f + belly * std::sin(std::min(up, 1.0f) * kPi);
            const float c = std::cos(turn), s = std::sin(turn);
            const float push = std::pow(up, 1.7f), sway = swayX * std::sin(std::min(up, 1.4f) * kPi * 1.4f);
            p = {(p.x * c + p.z * s) * wide + leanX * push + sway, p.y, (p.z * c - p.x * s) * wide + leanZ * push};
        }
        return site.at(p);
    }

    template <typename Shape>
    void patch(const Shape& shape, int across, int up, int part, float tone) {
        const uint32_t base = static_cast<uint32_t>(mesh.positions.size());
        constexpr float kStep = 0.01f;
        for (int i = 0; i <= across; ++i) {
            for (int j = 0; j <= up; ++j) {
                const float s = static_cast<float>(i) / across, t = static_cast<float>(j) / up;
                // Measured inside the patch, a little off its ends, where some come to a point.
                const float ds = s > 0.5f ? -kStep : kStep, dt = t > 0.5f ? -kStep : kStep;
                const Vec3 p = place(shape(s, t));
                const float t0 = std::clamp(t, kStep, 1.0f - kStep);
                const Vec3 q = place(shape(s, t0));
                const Vec3 side = (place(shape(s + ds, t0)) - q) * (ds > 0 ? 1.0f : -1.0f);
                const Vec3 rise = (place(shape(s, t0 + dt)) - q) * (dt > 0 ? 1.0f : -1.0f);
                mesh.positions.push_back(p);
                mesh.normals.push_back(normalize(cross(side * 100.0f, rise * 100.0f)));
                mesh.tones.push_back(tone);
                mesh.parts.push_back(static_cast<uint8_t>((paint * 16 + part) % 255));
                if (i == across || j == up) continue;
                const uint32_t a = base + i * (up + 1) + j, b = a + up + 1;
                mesh.indices.insert(mesh.indices.end(), {a, b, b + 1, a, b + 1, a + 1});
            }
        }
    }

    // A flat piece from [o], outward by the right-hand rule from [u] to [v].
    void flat(Vec3 o, Vec3 u, Vec3 v, int part, float tone) {
        const int across = std::max(1, static_cast<int>(std::ceil(length(u) / cell - 0.01f)));
        const int up = std::max(1, static_cast<int>(std::ceil(length(v) / cell - 0.01f)));
        patch([&](float s, float t) { return o + u * s + v * t; }, across, up, part, tone);
    }

    void box(Vec3 low, Vec3 high, int part, float tone) {
        const Vec3 d = high - low;
        flat({low.x, low.y, high.z}, {d.x, 0, 0}, {0, d.y, 0}, part, tone);
        flat({high.x, low.y, low.z}, {-d.x, 0, 0}, {0, d.y, 0}, part, tone);
        flat({high.x, low.y, high.z}, {0, 0, -d.z}, {0, d.y, 0}, part, tone);
        flat({low.x, low.y, low.z}, {0, 0, d.z}, {0, d.y, 0}, part, tone);
        flat({low.x, high.y, high.z}, {d.x, 0, 0}, {0, 0, -d.z}, part, tone);
        flat({low.x, low.y, low.z}, {d.x, 0, 0}, {0, 0, d.z}, part, tone);
    }

    template <typename Work>
    void within(const Frame& child, const Work& work) {
        const Frame before = frame;
        frame = before.inside(child);
        work();
        frame = before;
    }

    // A round body turned around y: pairs of radius and height, from the bottom up.
    void turned(Vec3 at, const std::function<Vec3(float)>& profile, int sides, int steps, int part, float tone) {
        patch([&](float s, float t) {
            const Vec3 p = profile(t);
            return at + Vec3{std::sin(s * 2 * kPi) * p.x, p.y, std::cos(s * 2 * kPi) * p.x};
        }, sides, steps, part, tone);
    }

    void stand() { tall = 0.0f; }

    void tree(float x, float y, float z, float size, int key) {
        const Frame before = site;
        site = before.inside({{x, y, z}});
        const bool pointed = roll(kFourthSeed, key) < 0.3f;
        const float tallness = size * (1.0f + plan.fantasy * 0.5f * roll(kFourthSeed, key + 1));
        const float lean = plan.motion * tallness * 0.25f * (roll(kFourthSeed, key + 4) - 0.3f);
        const int sides = fine ? 18 : 10, rings = fine ? 10 : 6;
        const auto swayed = [&](float up) { return Vec3{lean * up * up, 0, 0}; };
        patch([&](float s, float t) {
            const float r = size * 0.05f * (1.2f - 0.5f * t);
            return swayed(t * 0.5f) + Vec3{std::sin(s * 2 * kPi) * r, t * tallness * 0.5f, std::cos(s * 2 * kPi) * r};
        }, sides / 2, 2, 6, 0.3f);
        const auto blob = [&](Vec3 center, float radius, float stretch) {
            patch([&](float s, float t) {
                const float angle = (t - 0.5f) * kPi;
                const float r = std::cos(angle) * radius * (pointed ? 1.35f - 0.95f * t : 1.0f);
                const float bump = 1.0f + 0.045f * std::sin(s * 6 * kPi + center.x * 9) * std::sin(t * 3 * kPi);
                return center + Vec3{std::sin(s * 2 * kPi) * r * bump, std::sin(angle) * radius * stretch, std::cos(s * 2 * kPi) * r * bump};
            }, sides, rings, 7, kLeaves);
        };
        if (pointed) {
            blob(swayed(0.7f) + Vec3{0, tallness * 0.62f, 0}, size * 0.17f, 2.4f);
        } else {
            // Clumps of leaves around a middle one, no two trees alike.
            blob(swayed(0.7f) + Vec3{0, tallness * 0.68f, 0}, size * 0.24f, 1.0f);
            const int clumps = fine ? 6 : 2;
            for (int i = 0; i < clumps; ++i) {
                const float turn = 2 * kPi * (i + roll(kFourthSeed, key + 5) + 0.35f * roll(kFourthSeed, key * 31 + i)) / clumps;
                const float out = size * roll(kFourthSeed, key * 37 + i, 0.14f, 0.21f), up = roll(kFourthSeed, key * 41 + i, 0.52f, 0.78f);
                blob(swayed(up) + Vec3{std::sin(turn) * out, tallness * up, std::cos(turn) * out}, size * roll(kFourthSeed, key * 43 + i, 0.11f, 0.17f), 0.9f);
            }
        }
        site = before;
    }

    // A boulder: a ball cut by planes, so it has faces and edges.
    void rock(Vec3 at, float size, int key) {
        constexpr int kCuts = 15;
        Vec3 ways[kCuts];
        float depths[kCuts];
        const float tallness = roll(kSecondSeed, key, 0.6f, 1.05f) * (1.0f + plan.fantasy * 1.3f * roll(kSecondSeed, key + 1));
        for (int i = 0; i < kCuts; ++i) {
            const float up = 1.0f - 2.0f * (i + roll(kSecondSeed, key * 17 + i)) / kCuts, turn = i * 2.4f + roll(kSecondSeed, key * 19 + i) * 1.4f;
            const float flat = std::sqrt(std::max(0.0f, 1.0f - up * up));
            ways[i] = {flat * std::cos(turn), up, flat * std::sin(turn)};
            depths[i] = roll(kSecondSeed, key * 23 + i, 0.6f, 0.95f);
        }
        patch([&](float s, float t) {
            const float high = (t - 0.5f) * kPi, turn = s * 2 * kPi;
            const Vec3 way{std::cos(high) * std::sin(turn), std::sin(high), std::cos(high) * std::cos(turn)};
            float reach = 1.2f;
            for (int i = 0; i < kCuts; ++i) {
                const float facing = dot(way, ways[i]);
                if (facing > 0.05f) reach = std::min(reach, depths[i] / facing);
            }
            return at + Vec3{way.x * reach * size, way.y * reach * size * tallness, way.z * reach * size};
        }, 30, 18, 11, kRock);
    }

    // Smooth bumps from -1 to 1 over a plane.
    float bumps(ScenePart part, int key, float x, float z) const {
        const float fx = std::floor(x), fz = std::floor(z);
        const auto at = [&](float dx, float dz) {
            return roll(part, key + static_cast<int>(fx + dx + 512) * 1031 + static_cast<int>(fz + dz + 512) * 7919) * 2.0f - 1.0f;
        };
        const float u = ease(0, 1, x - fx), v = ease(0, 1, z - fz);
        return mix(mix(at(0, 0), at(1, 0), u), mix(at(0, 1), at(1, 1), u), v);
    }

    // A piece of land: mountains behind, hills in front, a river between them, rocks, and woods.
};

}  // namespace cappuccino
