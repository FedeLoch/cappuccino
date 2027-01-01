#pragma once

#include <vector>

#include "builder.h"

namespace cappuccino {

// A stand of its own for one object: [y] is the way it grows, and [x] and [z] are around it.
inline Frame standing(Vec3 origin, Vec3 up, float turn = 0.0f) {
    const Vec3 y = normalize(up);
    const Vec3 side = std::fabs(y.y) > 0.95f ? Vec3{1, 0, 0} : normalize(cross(Vec3{0, 1, 0}, y));
    const Vec3 x = normalize(side - y * dot(side, y)), z = cross(x, y);
    const float c = std::cos(turn), s = std::sin(turn);
    return {origin, x * c - z * s, y, x * s + z * c};
}

inline uint32_t stir(uint32_t h) {
    h ^= h >> 16, h *= 0x7FEB352Du, h ^= h >> 15, h *= 0x846CA68Bu;
    return h ^ h >> 16;
}

// Smooth noise in space, from -1 to 1.
inline float noise3(Vec3 p, uint32_t seed) {
    const float fx = std::floor(p.x), fy = std::floor(p.y), fz = std::floor(p.z);
    const float dx = p.x - fx, dy = p.y - fy, dz = p.z - fz;
    const auto corner = [&](int i, int j, int k) {
        const uint32_t h = stir(seed * 0x9E3779B9u ^ static_cast<uint32_t>(static_cast<int>(fx) + i) * 0x85EBCA6Bu ^
                                static_cast<uint32_t>(static_cast<int>(fy) + j) * 0xC2B2AE35u ^ static_cast<uint32_t>(static_cast<int>(fz) + k) * 0x27D4EB2Fu);
        const float x = dx - i, y = dy - j, z = dz - k;
        const float u = (h & 15) < 8 ? x : y, v = (h & 15) < 4 ? y : (h & 13) == 12 ? x : z;
        return ((h & 1) ? -u : u) + ((h & 2) ? -v : v);
    };
    const auto soft = [](float t) { return t * t * t * (t * (t * 6 - 15) + 10); };
    const float u = soft(dx), v = soft(dy), w = soft(dz);
    return mix(mix(mix(corner(0, 0, 0), corner(1, 0, 0), u), mix(corner(0, 1, 0), corner(1, 1, 0), u), v),
               mix(mix(corner(0, 0, 1), corner(1, 0, 1), u), mix(corner(0, 1, 1), corner(1, 1, 1), u), v), w);
}
// The same in three sizes, each half of the one before.
inline float rough3(Vec3 p, uint32_t seed) {
    return noise3(p, seed) * 0.6f + noise3(p * 2.1f, seed + 1) * 0.3f + noise3(p * 4.3f, seed + 2) * 0.15f;
}

// Round, swept, and folded shapes, for things that aren't built of walls.
class ShapeBuilder : public SceneBuilder {
public:
    ShapeBuilder(const ScenePlan& from, bool careful) : SceneBuilder(from) { fine = careful; }

protected:
    uint32_t seedOf(ScenePart part, int key) const { return static_cast<uint32_t>(roll(part, key) * 16777216.0f); }
    // Which type it is: the one you asked for, or the dice's.
    int type(int count) const { return plan.type > 0 ? std::min(plan.type, count) : 1 + std::min(static_cast<int>(roll(kFirstSeed, 1) * count), count - 1); }
    int steps(int many) const { return fine ? many : std::max(3, many * 5 / 9); }

    template <typename Work>
    void at(const Frame& child, const Work& work) { within(child, work); }

    // Turns around y as [turned] does, straight from a radius and height for each height t.
    template <typename Shape>
    void spun(const Shape& radius, int sides, int rows, int part, float tone) {
        patch([&](float s, float t) {
            const float turn = s * 2 * kPi;
            const Vec3 p = radius(s, t);
            return Vec3{std::sin(turn) * p.x, p.y, std::cos(turn) * p.x};
        }, steps(sides), steps(rows), part, tone);
    }

    // A ball whose reach depends on the way from its middle.
    template <typename Reach>
    void ball(Vec3 middle, const Reach& reach, int sides, int rows, int part, float tone) {
        patch([&](float s, float t) {
            const float high = (t - 0.5f) * kPi, turn = s * 2 * kPi;
            const Vec3 way{std::cos(high) * std::sin(turn), std::sin(high), std::cos(high) * std::cos(turn)};
            return middle + reach(way);
        }, steps(sides), steps(rows), part, tone);
    }

    // A tube along a path, with a radius at each of its points. Rough ones have bark.
    void tube(const std::vector<Vec3>& path, const std::vector<float>& radii, int sides, int part, float tone, float bark = 0.0f) {
        const int last = static_cast<int>(path.size()) - 1;
        if (last < 1) return;
        std::vector<Vec3> ways(path.size()), across(path.size());
        for (int i = 0; i <= last; ++i) ways[i] = normalize(path[std::min(i + 1, last)] - path[std::max(i - 1, 0)]);
        across[0] = standing({}, ways[0]).x;
        for (int i = 1; i <= last; ++i) across[i] = normalize(across[i - 1] - ways[i] * dot(across[i - 1], ways[i]));
        const uint32_t grain = stir(static_cast<uint32_t>(path[0].x * 977.0f) + static_cast<uint32_t>(last));
        patch([&](float s, float t) {
            const float along = t * last;
            const int i = std::min(static_cast<int>(along), last - 1);
            const float f = along - i;
            const Vec3 way = normalize(ways[i] * (1 - f) + ways[i + 1] * f), side = normalize(across[i] * (1 - f) + across[i + 1] * f);
            const Vec3 middle = path[i] * (1 - f) + path[i + 1] * f;
            const float turn = s * 2 * kPi, c = std::cos(turn), n = std::sin(turn);
            float radius = mix(radii[i], radii[i + 1], f);
            if (bark > 0.0f) {
                const float ridge = 1.0f - std::fabs(noise3({n * 3.0f, along * 0.45f, c * 3.0f}, grain));
                radius *= 1.0f + bark * (ridge * ridge - 0.6f);
            }
            return middle + side * (n * radius) + cross(side, way) * (c * radius);
        }, sides, std::max(last, 1), part, tone);
    }

    // A thin leaf or petal that grows along y and faces z. [curl] bends its tip back, [fold] lifts
    // its sides, and [widest] is where along it that is.
    void leaf(const Frame& where, float size, float wide, float curl, float fold, float widest, int across, int up, int part, float tone, float notch = 0.0f) {
        const float power = std::log(0.5f) / std::log(std::clamp(widest, 0.1f, 0.9f));
        const Vec3 x = where.x, y = where.y, z = where.z, from = where.origin;
        patch([&](float s, float t) {
            const float side = 2 * s - 1, bend = curl * t;
            float half = wide * std::pow(std::max(0.0f, std::sin(std::pow(t, power) * kPi)), 0.75f);
            if (notch > 0.0f) half *= 1.0f - notch * (0.5f + 0.5f * std::cos(t * up * kPi));
            // Along an arc, so a curled leaf keeps its length.
            const float rise = std::fabs(curl) < 0.01f ? size * t : size * std::sin(bend) / curl;
            const float back = std::fabs(curl) < 0.01f ? 0.0f : size * (1 - std::cos(bend)) / curl;
            const Vec3 face = z * std::cos(bend) + y * std::sin(bend);
            return from + y * rise - z * back + x * (side * half) + face * (fold * half * side * side);
        }, across, up, part, tone);
    }

    // A thick leaf or a pad: a flattened pod along y.
    void pod(const Frame& where, float size, float wide, float thick, float curl, float widest, int sides, int rows, int part, float tone) {
        const float power = std::log(0.5f) / std::log(std::clamp(widest, 0.1f, 0.9f));
        patch([&](float s, float t) {
            const float turn = s * 2 * kPi, half = std::pow(std::max(0.0f, std::sin(std::pow(t, power) * kPi)), 0.62f);
            return where.origin + where.y * (size * t) + where.x * (std::sin(turn) * wide * half) +
                   where.z * (std::cos(turn) * thick * half - curl * size * t * t);
        }, sides, rows, part, tone);
    }

    // A box with rounded edges.
    void soft(Vec3 low, Vec3 high, float round, int part, float tone) {
        const Vec3 middle = (low + high) * 0.5f, half = (high - low) * 0.5f;
        round = std::min({round, half.x, half.y, half.z});
        const Vec3 core{half.x - round, half.y - round, half.z - round};
        const int n = fine ? 9 : 5;
        // Points crowd at the rounded ends.
        const auto spread = [&](float s, float size, float inner) {
            const float a = 2 * s - 1, rim = 0.5f, flat = std::fabs(a);
            const float reach = flat < 1 - rim ? flat / (1 - rim) * inner : inner + (size - inner) * std::sin((flat - 1 + rim) / rim * kPi * 0.5f);
            return a < 0 ? -reach : reach;
        };
        const Vec3 ways[6][3] = {
            {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, {{-1, 0, 0}, {0, 1, 0}, {0, 0, -1}}, {{0, 0, -1}, {0, 1, 0}, {1, 0, 0}},
            {{0, 0, 1}, {0, 1, 0}, {-1, 0, 0}}, {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}}, {{1, 0, 0}, {0, 0, 1}, {0, -1, 0}},
        };
        const auto size = [](Vec3 way, Vec3 of) { return std::fabs(way.x) * of.x + std::fabs(way.y) * of.y + std::fabs(way.z) * of.z; };
        for (const auto& [u, v, out] : ways) {
            patch([&, u = u, v = v, out = out](float s, float t) {
                const Vec3 p = u * spread(s, size(u, half), size(u, core)) + v * spread(t, size(v, half), size(v, core)) + out * size(out, half);
                const Vec3 inside{std::clamp(p.x, -core.x, core.x), std::clamp(p.y, -core.y, core.y), std::clamp(p.z, -core.z, core.z)};
                const Vec3 over = p - inside;
                return middle + inside + (length(over) > 1e-5f ? normalize(over) * round : Vec3{});
            }, n, n, part, tone);
        }
    }

    // Rolled ground to stand on: a round of earth, a little uneven, with an edge.
    void mound(float reach, float high, float uneven, int part, float tone) {
        const uint32_t seed = seedOf(kFourthSeed, 9000);
        const auto top = [&](float s, float out) {
            const float turn = s * 2 * kPi;
            const Vec3 p{std::sin(turn) * out * reach, 0, std::cos(turn) * out * reach};
            const float wander = 1.0f + 0.09f * noise3({std::sin(turn) * 1.7f, 3.0f, std::cos(turn) * 1.7f}, seed);
            return Vec3{p.x * wander, high * (1 - out * out) + uneven * rough3(p * (2.6f / reach), seed + 3) * (1 - 0.6f * out), p.z * wander};
        };
        patch([&](float s, float t) { return top(s, 1 - t); }, steps(64), steps(22), part, tone);
        patch([&](float s, float t) {
            const Vec3 rim = top(s, 1);
            return Vec3{rim.x * (0.97f + 0.03f * t), mix(-reach * 0.07f, rim.y, t), rim.z * (0.97f + 0.03f * t)};
        }, steps(64), 2, part + 1, tone + 0.05f);
    }

    // A rock: a lump cut by planes, more or less worn, with cracks. [size] is its reach each way.
    struct Stone {
        float sharp = 0.7f;   // From a river stone to a fresh break.
        float layers = 0.0f;  // How far beds of stone stick out past each other.
        float cracks = 0.5f;
        int cuts = 14;
    };
    void stone(Vec3 middle, Vec3 size, const Stone& kind, ScenePart part, int key, int sides, int rows, int surface, float tone) {
        const uint32_t seed = seedOf(part, key);
        std::vector<Vec3> ways;
        std::vector<float> depths;
        for (int i = 0; i < kind.cuts; ++i) {
            const auto dice = [&](int k) { return (stir(seed + static_cast<uint32_t>(i * 7 + k)) & 0xFFFF) / 65535.0f; };
            const float up = 1 - 2 * (i + dice(0)) / kind.cuts, turn = i * 2.4f + dice(1) * 1.5f, flat = std::sqrt(std::max(0.0f, 1 - up * up));
            ways.push_back({flat * std::cos(turn), up, flat * std::sin(turn)});
            depths.push_back(mix(0.6f, 0.95f, dice(2)));
        }
        const float soften = mix(0.16f, 0.006f, std::sqrt(kind.sharp));
        ball(middle, [&](Vec3 way) {
            // The nearest cut, blended with those close to it. Measured from the nearest, so nothing
            // is too small for a float to hold.
            const auto cut = [&](size_t i) { const float facing = dot(way, ways[i]); return facing > 0.08f ? std::min(1.08f, depths[i] / facing) : 1.08f; };
            float nearest = 1.08f;
            for (size_t i = 0; i < ways.size(); ++i) nearest = std::min(nearest, cut(i));
            float sum = std::exp((nearest - 1.08f) / soften);
            for (size_t i = 0; i < ways.size(); ++i) {
                if (const float far = cut(i); far < 1.08f) sum += std::exp((nearest - far) / soften);
            }
            float reach = nearest - soften * std::log(sum);
            if (kind.layers > 0.0f) {
                const float bed = way.y * reach * 5.5f + 0.5f * noise3(way * 1.3f, seed + 9), whole = std::floor(bed), f = bed - whole;
                const float out = (stir(seed + static_cast<uint32_t>(static_cast<int>(whole) + 64)) & 0xFF) / 255.0f - 0.5f;
                reach *= 1 + kind.layers * (0.22f * out * std::max(0.0f, 1 - way.y * way.y) - 0.1f * std::pow(std::fabs(2 * f - 1), 6.0f));
            }
            const float crack = 1 - std::fabs(noise3(way * 2.3f + Vec3{5, 1, 2}, seed + 5));
            reach -= kind.cracks * 0.05f * std::pow(crack, 7.0f);
            reach += 0.035f * mix(0.3f, 1.0f, kind.sharp) * rough3(way * 2.6f, seed + 6);
            return Vec3{way.x * size.x * reach, way.y * size.y * reach, way.z * size.z * reach};
        }, sides, rows, surface, tone);
    }

    // A tuft of grass or reeds.
    void tuft(Vec3 where, float size, int blades, int key, int part, float tone, float lean = 0.0f) {
        for (int i = 0; i < blades; ++i) {
            const uint32_t h = stir(seedOf(kFourthSeed, key) + static_cast<uint32_t>(i) * 31u);
            const float a = (h & 0xFF) / 255.0f, b = ((h >> 8) & 0xFF) / 255.0f, c = ((h >> 16) & 0xFF) / 255.0f;
            const float turn = a * 2 * kPi;
            const Vec3 out{std::sin(turn), 0, std::cos(turn)};
            Frame blade = standing(where + out * (size * 0.13f * b), Vec3{out.x * (0.1f + 0.35f * b) + lean, 1, out.z * (0.1f + 0.35f * b)}, c * 2 * kPi);
            leaf(blade, size * mix(0.6f, 1.1f, c), size * 0.022f, 0.5f + b, 0.0f, 0.3f, 1, 5, part, tone);
        }
    }
};

}  // namespace cappuccino
