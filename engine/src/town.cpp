#include "scene.h"

#include <algorithm>
#include <cmath>
#include <functional>

namespace cappuccino {
namespace {

constexpr float kPi = 3.14159265f;
constexpr float kGlass = 0.55f, kRoof = 0.24f, kDoor = 0.42f, kStreet = 0.2f, kLeaves = 0.16f, kRock = 0.13f, kWater = 0.3f, kTrim = -0.02f;

float mix(float a, float b, float t) { return a + (b - a) * t; }
float ease(float low, float high, float v) {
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

Frame turnedBy(Vec3 origin, float yaw) {
    const float c = std::cos(yaw), s = std::sin(yaw);
    return {origin, {c, 0, -s}, {0, 1, 0}, {s, 0, c}};
}

struct Opening {
    float x0, x1, y0, y1;
    bool door = false;
};

struct RoofShape {
    float rise = 2.0f;
    float curve = 0.0f;  // How far the slopes sag, as on a storybook house.
    float over = 0.45f;  // How far the eaves stick out.
    float cut = 1.0f;    // Under 1, the top is sliced flat.
};

class Builder {
public:
    explicit Builder(const ScenePlan& from) : plan(from) {}

    SceneMesh build() {
        switch (plan.kind) {
            case SceneKind::kHouse: buildHouse(); break;
            case SceneKind::kBuilding: buildTower(); break;
            case SceneKind::kStreet: buildStreet(); break;
            case SceneKind::kCity: buildCity(); break;
            case SceneKind::kNature: buildNature(); break;
            default: break;
        }
        return std::move(mesh);
    }

private:
    const ScenePlan& plan;
    SceneMesh mesh;
    Frame frame;         // What's being built, inside its building.
    Frame site;          // The building in the town.
    int id = 0;          // The building's number, so each rolls its own.
    int paint = 0;       // Keeps neighbors apart, so a line shows between them.
    int endSide = -1;    // The side of a row house that stands free, at the end of its row.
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

    // The four sides of a body, each with x along it from its left, y up, and z out of it.
    template <typename Work>
    void around(float a, float b, float y, const Work& side) {
        const Frame sides[4] = {
            {{-a, y, b}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}},
            {{a, y, b}, {0, 0, -1}, {0, 1, 0}, {1, 0, 0}},
            {{a, y, -b}, {-1, 0, 0}, {0, 1, 0}, {0, 0, -1}},
            {{-a, y, -b}, {0, 0, 1}, {0, 1, 0}, {-1, 0, 0}},
        };
        for (int i = 0; i < 4; ++i) within(sides[i], [&] { side(i, i % 2 == 0 ? a * 2.0f : b * 2.0f); });
    }

    // A wall with its openings cut out, each with its depth, glass, and frame.
    void wall(float width, float height, const std::vector<Opening>& holes) {
        std::vector<float> xs{0, width}, ys{0, height};
        for (const Opening& hole : holes) {
            xs.insert(xs.end(), {hole.x0, hole.x1});
            ys.insert(ys.end(), {hole.y0, hole.y1});
        }
        const auto tidy = [](std::vector<float>& cuts, float end) {
            for (float& cut : cuts) cut = std::clamp(cut, 0.0f, end);
            std::sort(cuts.begin(), cuts.end());
            cuts.erase(std::unique(cuts.begin(), cuts.end(), [](float a, float b) { return b - a < 1e-3f; }), cuts.end());
        };
        tidy(xs, width), tidy(ys, height);
        for (size_t j = 0; j + 1 < ys.size(); ++j) {
            const float y = (ys[j] + ys[j + 1]) * 0.5f;
            float from = xs[0];
            for (size_t i = 0; i + 1 < xs.size(); ++i) {
                const float x = (xs[i] + xs[i + 1]) * 0.5f;
                const bool open = std::any_of(holes.begin(), holes.end(), [&](const Opening& hole) {
                    return x > hole.x0 && x < hole.x1 && y > hole.y0 && y < hole.y1;
                });
                if (open) {
                    if (xs[i] > from) flat({from, ys[j], 0}, {xs[i] - from, 0, 0}, {0, ys[j + 1] - ys[j], 0}, 0, 0);
                    from = xs[i + 1];
                }
            }
            if (xs.back() > from) flat({from, ys[j], 0}, {xs.back() - from, 0, 0}, {0, ys[j + 1] - ys[j], 0}, 0, 0);
        }
        for (const Opening& hole : holes) opening(hole);
    }

    void opening(const Opening& hole) {
        const float w = hole.x1 - hole.x0, h = hole.y1 - hole.y0;
        if (w < 0.05f || h < 0.05f) return;
        const float tone = hole.door ? kDoor : kGlass;
        if (!fine) {
            flat({hole.x0, hole.y0, 0}, {w, 0, 0}, {0, h, 0}, 1, tone);
            return;
        }
        const float deep = 0.2f;
        flat({hole.x0, hole.y0, -deep}, {w, 0, 0}, {0, h, 0}, 1, tone);
        flat({hole.x0, hole.y0, 0}, {0, 0, -deep}, {0, h, 0}, 2, 0);
        flat({hole.x1, hole.y0, -deep}, {0, 0, deep}, {0, h, 0}, 2, 0);
        flat({hole.x0, hole.y1, -deep}, {w, 0, 0}, {0, 0, deep}, 2, 0);
        flat({hole.x0, hole.y0, 0}, {w, 0, 0}, {0, 0, -deep}, 2, 0);
        arch(hole, deep);
        const float bar = 0.045f;
        if (hole.door) {
            box({hole.x0 + w * 0.16f, hole.y0 + h * 0.52f, -deep}, {hole.x1 - w * 0.16f, hole.y1 - h * 0.1f, -deep + 0.05f}, 3, kDoor);
            box({hole.x0 + w * 0.16f, hole.y0 + h * 0.1f, -deep}, {hole.x1 - w * 0.16f, hole.y0 + h * 0.44f, -deep + 0.05f}, 3, kDoor);
            return;
        }
        const int panes = std::max(1, static_cast<int>(std::lround(w / 0.65f)));
        for (int i = 1; i < panes; ++i) {
            const float x = hole.x0 + w * i / panes;
            box({x - bar, hole.y0, -deep}, {x + bar, hole.y1, -deep + 0.07f}, 3, kTrim);
        }
        if (h > 0.9f) {
            const float y = hole.y0 + h * 0.64f;
            box({hole.x0, y - bar, -deep}, {hole.x1, y + bar, -deep + 0.07f}, 3, kTrim);
        }
        box({hole.x0 - 0.1f, hole.y0 - 0.1f, 0}, {hole.x1 + 0.1f, hole.y0, 0.14f}, 3, kTrim);
    }

    // Rounds or points the top of an opening, in the buildings that have arches.
    void arch(const Opening& hole, float deep) {
        const float style = roll(kThirdSeed, 90);
        const float w = hole.x1 - hole.x0, h = hole.y1 - hole.y0;
        if (style > 0.42f || w > 2.1f || h < w * 0.7f) return;
        const bool pointed = style > 0.27f;
        const float rise = std::min(pointed ? w * 0.85f : w * 0.5f, h * 0.5f);
        // The top of the opening, from its middle at 0 to its side at 1.
        const auto top = [&](float out) {
            const float down = pointed ? 1.0f - std::sqrt(std::max(0.0f, 1.0f - std::pow((out + 0.6f) / 1.6f, 2.0f))) / std::sqrt(1.0f - 0.140625f)
                                       : 1.0f - std::sqrt(std::max(0.0f, 1.0f - out * out));
            return hole.y1 - rise * down;
        };
        const float middle = (hole.x0 + hole.x1) * 0.5f, half = w * 0.5f;
        for (const float side : {-1.0f, 1.0f}) {
            const auto out = [&](float s) { return std::sin((side > 0 ? s : 1 - s) * kPi * 0.5f); };
            patch([&](float s, float t) { return Vec3{middle + side * half * out(s), mix(top(out(s)), hole.y1, t), 0}; }, 8, 1, 0, 0);
            patch([&](float s, float t) { return Vec3{middle + side * half * out(s), top(out(s)), -deep * (1 - t)}; }, 8, 1, 2, 0);
        }
    }

    // The height of a sloped roof, from its eave at 0 to its ridge at 1.
    static float slope(const RoofShape& roof, float t) { return roof.rise * ((1.0f - roof.curve) * t + roof.curve * t * t); }

    // A roof with a ridge along x and an open end at each side, resting on a body of a by b.
    void gable(float a, float b, float y, const RoofShape& roof) {
        constexpr float kThick = 0.2f;
        const float reach = b + roof.over;
        const float eave = y + kThick - slope(roof, roof.over / reach);
        const auto top = [&](float z) { return eave + slope(roof, 1.0f - std::fabs(z) / reach); };
        const int steps = roof.curve > 0.02f ? 10 : std::max(3, static_cast<int>(reach / cell));
        const int across = std::max(2, static_cast<int>(a * 2.0f / cell));
        const float end = a + roof.over;
        for (const float side : {1.0f, -1.0f}) {
            const auto over = [&](float s, float t) { return Vec3{side * end * (2 * s - 1), top(reach * (1 - t)), side * reach * (1 - t)}; };
            patch(over, across, steps, 4, kRoof);
            patch([&](float s, float t) { return over(1 - s, t) - Vec3{0, kThick, 0}; }, across, steps, 5, 0);
            patch([&](float s, float t) { return over(s, 0) - Vec3{0, kThick * (1 - t), 0}; }, across, 1, 5, 0);
            // The ends: the roof's edge, then the wall under it.
            for (const float half : {1.0f, -1.0f}) {
                patch([&](float s, float t) {
                    const float z = half * reach * (half * side > 0 ? 1 - s : s);
                    return Vec3{side * end, top(z) - kThick * (1 - t), z};
                }, steps, 1, 5, 0);
            }
            patch([&](float s, float t) {
                const float z = side * b * (1 - 2 * s);
                return Vec3{side * a, mix(y, std::max(y, top(z) - kThick * 0.5f), t), z};
            }, steps * 2, 3, 0, 0);
        }
    }

    // A roof that slopes to all sides, up to a ridge, a point, or a flat top.
    void hip(float a, float b, float y, const RoofShape& roof) {
        const bool sideways = b > a;
        const float ridgeX = sideways ? 0 : (a - b), ridgeZ = sideways ? b - a : 0;
        const float outX = a + roof.over, outZ = b + roof.over;
        const auto x = [&](float t) { return mix(outX, ridgeX, t * roof.cut); };
        const auto z = [&](float t) { return mix(outZ, ridgeZ, t * roof.cut); };
        const auto h = [&](float t) { return y + 0.14f + slope(roof, t); };
        const int steps = roof.curve > 0.02f ? 12 : 5;
        const auto wide = [&](float length) { return std::max(2, static_cast<int>(length * 2 / cell)); };
        for (const float side : {1.0f, -1.0f}) {
            patch([&](float s, float t) { return Vec3{side * x(t) * (2 * s - 1), h(t), side * z(t)}; }, wide(outX), steps, 4, kRoof);
            patch([&](float s, float t) { return Vec3{side * x(t), h(t), side * z(t) * (1 - 2 * s)}; }, wide(outZ), steps, 4, kRoof);
        }
        box({-outX, y - 0.04f, -outZ}, {outX, y + 0.14f, outZ}, 5, 0);
        if (roof.cut < 0.99f) box({-x(1) - 0.12f, h(1) - 0.1f, -z(1) - 0.12f}, {x(1) + 0.12f, h(1) + 0.12f, z(1) + 0.12f}, 5, kRoof);
    }

    // A round body turned around y: pairs of radius and height, from the bottom up.
    void turned(Vec3 at, const std::function<Vec3(float)>& profile, int sides, int steps, int part, float tone) {
        patch([&](float s, float t) {
            const Vec3 p = profile(t);
            return at + Vec3{std::sin(s * 2 * kPi) * p.x, p.y, std::cos(s * 2 * kPi) * p.x};
        }, sides, steps, part, tone);
    }

    // A flat roof with a low wall around it.
    void flatRoof(float a, float b, float y, float lip) {
        box({-a - lip, y, -b - lip}, {a + lip, y + 0.22f, b + lip}, 5, 0);
        constexpr float kWide = 0.22f, kHigh = 0.9f;
        box({-a, y + 0.22f, b - kWide}, {a, y + kHigh, b}, 5, 0);
        box({-a, y + 0.22f, -b}, {a, y + kHigh, -b + kWide}, 5, 0);
        box({-a, y + 0.22f, -b + kWide}, {-a + kWide, y + kHigh, b - kWide}, 5, 0);
        box({a - kWide, y + 0.22f, -b + kWide}, {a, y + kHigh, b - kWide}, 5, 0);
    }

    // Windows spread evenly along a wall. [taken] says which stretch of it something else covers.
    std::vector<Opening> windows(float width, float height, int floor, float bay, float share, float tallness, float sill,
                                 float takenFrom = 1.0f, float takenTo = 0.0f) const {
        std::vector<Opening> holes;
        const int count = std::max(1, static_cast<int>((width - 0.5f) / bay));
        const float step = width / count;
        const float stray = plan.fantasy * (fine ? 1.0f : 0.5f);
        for (int i = 0; i < count; ++i) {
            const int key = 100 + floor * 17 + i;
            const float w = std::min(bay * share * (1.0f + stray * 0.6f * (roll(kThirdSeed, key) - 0.5f)), step - 0.35f);
            const float h = tallness * height * (1.0f + stray * 0.5f * (roll(kThirdSeed, key + 400) - 0.4f));
            const float low = sill * height * (1.0f - stray * 0.3f * roll(kThirdSeed, key + 800));
            const float x = step * (i + 0.5f);
            if (x + w * 0.5f > takenFrom - 0.15f && x - w * 0.5f < takenTo + 0.15f) continue;
            if (w < 0.3f) continue;
            holes.push_back({x - w * 0.5f, x + w * 0.5f, low, std::min(low + h, height - 0.22f)});
        }
        return holes;
    }

    // Lets the building lean and turn. A free one goes any way, one in a row only toward the street.
    void setMotion(float height, float free) {
        tall = height;
        const float amount = plan.motion;
        const float way = roll(kFirstSeed, 900) < 0.5f ? -1.0f : 1.0f;
        leanX = amount * height * free * way * roll(kFirstSeed, 901, 0.12f, 0.34f);
        leanZ = amount * height * mix(roll(kFirstSeed, 902, 0.06f, 0.16f), roll(kFirstSeed, 902, -0.1f, 0.2f), free);
        swayX = -amount * height * free * way * roll(kFirstSeed, 903, 0.02f, 0.07f);
        twist = amount * free * roll(kFirstSeed, 904, -0.45f, 0.45f);
        belly = amount * free * roll(kFirstSeed, 905, -0.12f, 0.16f);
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

    // Steps up to a door, on the outside of a wall.
    void steps(float x0, float x1, float drop) {
        const int count = std::max(1, static_cast<int>(std::lround(drop / 0.17f)));
        for (int i = 0; i < count; ++i) {
            const float high = -drop * i / count;
            box({x0 - 0.25f, -drop, 0}, {x1 + 0.25f, high - drop / count + 0.001f, 0.32f * (i + 1)}, 3, 0);
        }
    }

    RoofShape houseRoof(float half) const {
        RoofShape roof;
        const float pitch = roll(kSecondSeed, 1, 0.5f, 0.95f);
        roof.rise = (half + 0.45f) * pitch * (1.0f + plan.fantasy * roll(kSecondSeed, 2, 0.9f, 1.9f));
        roof.curve = plan.fantasy * roll(kSecondSeed, 3, 0.35f, 0.75f);
        roof.over = 0.45f + plan.fantasy * 0.3f;
        return roof;
    }

    // One house in its garden, around the middle of its site.
    void house() {
        const float F = plan.fantasy;
        const float slim = 1.0f - 0.26f * F;
        const float a = roll(kFirstSeed, 1, 3.7f, 5.4f) * slim, b = roll(kFirstSeed, 2, 3.0f, 4.1f) * slim;
        const float taller = 0.55f + plan.height * 1.3f;
        const int floors = std::clamp(static_cast<int>(std::lround((roll(kFirstSeed, 3) < 0.35f ? 1.0f : 2.0f) * taller + 0.1f)), 1, 5);
        constexpr float kFoot = 0.45f;
        std::vector<float> heights, grow;
        float top = kFoot;
        for (int i = 0; i < floors; ++i) {
            heights.push_back(stretched(kFirstSeed, 20 + i, 2.9f, 0.42f) * (1.0f + 0.08f * F));
            grow.push_back(i == 0 ? 1.0f - 0.1f * F : 1.0f + F * (0.07f * i + 0.1f * roll(kFirstSeed, 40 + i)));
            top += heights.back();
        }
        setMotion(top + 2.0f, 1.0f);

        // A wing to the front, on one side.
        const bool winged = roll(kFirstSeed, 5) < 0.62f;
        const float wingSide = roll(kFirstSeed, 6) < 0.5f ? -1.0f : 1.0f;
        const float wingHalf = a * roll(kFirstSeed, 7, 0.36f, 0.46f), wingOut = roll(kFirstSeed, 8, 1.5f, 2.8f);
        const float wingX = wingSide * (a - wingHalf - 0.55f);
        // A corner tower that grows out as the house gets fantastic.
        const float turret = ease(0.3f, 0.75f, F) * (roll(kFirstSeed, 11) < 0.7f ? roll(kFirstSeed, 12, 1.1f, 1.6f) : 0.0f);
        const int wingFloors = winged ? std::max(1, floors - (roll(kFirstSeed, 9) < 0.55f ? 1 : 0)) : 0;

        const float bay = roll(kThirdSeed, 1, 2.3f, 3.0f), share = roll(kThirdSeed, 2, 0.4f, 0.55f);
        const float tallness = roll(kThirdSeed, 3, 0.44f, 0.54f);
        box({-a * grow[0] - 0.08f, -0.6f, -b * grow[0] - 0.08f}, {a * grow[0] + 0.08f, kFoot, b * grow[0] + 0.08f}, 5, 0.08f);

        const bool shutters = roll(kFourthSeed, 1) < 0.45f;
        const auto dress = [&](const std::vector<Opening>& holes) {
            if (!shutters) return;
            for (const Opening& hole : holes) {
                const float w = (hole.x1 - hole.x0) * 0.42f;
                if (hole.door) continue;
                box({hole.x0 - w - 0.05f, hole.y0, 0}, {hole.x0 - 0.05f, hole.y1, 0.07f}, 6, kRoof);
                box({hole.x1 + 0.05f, hole.y0, 0}, {hole.x1 + w + 0.05f, hole.y1, 0.07f}, 6, kRoof);
            }
        };
        const float turretLow = kFoot + heights[0] * 0.95f;
        float y = kFoot;
        float doorX = 0.0f;
        for (int i = 0; i < floors; ++i) {
            const float ga = a * grow[i], gb = b * grow[i], h = heights[i];
            if (i > 0 && grow[i] > grow[i - 1]) {
                box({-ga, y - 0.16f, -gb}, {ga, y, gb}, 5, 0.05f);
            } else if (i > 0) {
                const float wa = a * grow[i - 1] + 0.05f, wb = b * grow[i - 1] + 0.05f;
                box({-wa, y - 0.07f, -wb}, {wa, y + 0.05f, wb}, 5, 0);
            }
            around(ga, gb, y, [&](int side, float width) {
                float from = 1.0f, to = 0.0f;
                if (side == 0 && winged && i <= wingFloors) from = ga + wingX - wingHalf - 0.2f, to = ga + wingX + wingHalf + 0.2f;
                auto holes = windows(width, h, i + side * 5, bay, share, tallness, 0.31f, from, to);
                // Nothing opens onto the corner tower.
                if (turret > 0.1f && (side == 0 || side == (wingSide > 0 ? 3 : 1))) {
                    const float corner = side == 0 ? (wingSide > 0 ? 0.0f : width) : (side == 3 ? width : 0.0f);
                    holes.erase(std::remove_if(holes.begin(), holes.end(), [&](const Opening& hole) {
                        return y + hole.y1 > turretLow - turret * 1.4f && hole.x1 > corner - turret - 0.6f && hole.x0 < corner + turret + 0.6f;
                    }), holes.end());
                }
                if (side == 0 && i == 0) {
                    // The door takes the place of the window nearest the middle.
                    const float w = 1.0f * (1.0f + 0.25f * F * (roll(kThirdSeed, 5) - 0.3f));
                    float x = winged ? ga - wingSide * ga * 0.32f : ga * roll(kThirdSeed, 6, 0.6f, 1.4f);
                    holes.erase(std::remove_if(holes.begin(), holes.end(), [&](const Opening& hole) {
                        return hole.x1 > x - w * 0.5f - 0.9f && hole.x0 < x + w * 0.5f + 0.9f;
                    }), holes.end());
                    doorX = x - ga;
                    const Opening door{x - w * 0.5f, x + w * 0.5f, 0.0f, std::min(2.15f * (1.0f + 0.2f * F), h - 0.3f), true};
                    holes.push_back(door);
                    steps(door.x0, door.x1, kFoot);
                    if (roll(kFourthSeed, 2) < 0.7f) {
                        // A small roof over the door, on two posts or held from the wall.
                        const float out = roll(kFourthSeed, 3, 0.9f, 1.5f), half = w * 0.5f + 0.5f;
                        const float under = door.y1 + 0.22f;
                        for (const float post : {-1.0f, 1.0f}) {
                            if (out > 1.1f) box({x + post * (half - 0.12f) - 0.07f, -kFoot, out - 0.2f}, {x + post * (half - 0.12f) + 0.07f, under, out - 0.06f}, 6, kTrim);
                        }
                        RoofShape little = houseRoof(half);
                        little.over = 0.12f;
                        little.rise *= 0.7f;
                        if (under + little.rise < h + (floors == 1 ? 0.6f : 0.0f)) {
                            within({{x, 0, out * 0.5f}, {0, 0, -1}, {0, 1, 0}, {1, 0, 0}}, [&] { gable(out * 0.5f, half, under, little); });
                        } else {
                            box({x - half, under, 0}, {x + half, under + 0.14f, out}, 5, kRoof);
                        }
                    }
                }
                wall(width, h, holes);
                dress(holes);
            });
            y += h;
        }
        const float ta = a * grow.back(), tb = b * grow.back();

        const RoofShape roof = houseRoof(std::min(ta, tb));
        const float kind = roll(kSecondSeed, 0);
        const bool gabled = kind < 0.58f;
        if (gabled) {
            if (ta >= tb) gable(ta, tb, y, roof);
            else within({{0, 0, 0}, {0, 0, -1}, {0, 1, 0}, {1, 0, 0}}, [&] { gable(tb, ta, y, roof); });
        } else if (kind < 0.84f) {
            hip(ta, tb, y, roof);
        } else {
            RoofShape cut = roof;
            cut.cut = 0.42f, cut.rise = 2.3f * (1.0f + F * 0.8f), cut.curve = 0.35f + 0.3f * F, cut.over = 0.3f;
            hip(ta, tb, y, cut);
        }

        if (winged) {
            float wingTop = kFoot;
            for (int i = 0; i < wingFloors; ++i) {
                const float h = heights[i];
                const float front = b * grow[i] + wingOut * (1.0f + 0.14f * F * i);
                const float half = wingHalf * (1.0f + 0.12f * F * i);
                if (i > 0 && F > 0.01f) box({wingX - half, wingTop - 0.16f, 0}, {wingX + half, wingTop, front}, 5, 0.05f);
                if (i == 0) box({wingX - half - 0.08f, -0.6f, 0}, {wingX + half + 0.08f, kFoot, front + 0.08f}, 5, 0.08f);
                within({{wingX, 0, front * 0.5f}}, [&] {
                    around(half, front * 0.5f, wingTop, [&](int side, float width) {
                        if (side == 2) return;
                        // Only the part that sticks out gets windows on its sides.
                        const float inner = b * grow[i] + 0.3f;
                        const auto holes = side == 0 ? windows(width, h, 30 + i, bay, share, tallness, 0.31f)
                            : side == 1 ? windows(width, h, 34 + i, bay, share * 0.8f, tallness, 0.31f, width - inner, width)
                                        : windows(width, h, 38 + i, bay, share * 0.8f, tallness, 0.31f, 0, inner);
                        wall(width, h, holes);
                        if (side == 0) dress(holes);
                    });
                });
                wingTop += h;
            }
            const float half = wingHalf * (1.0f + 0.12f * F * (wingFloors - 1));
            const float front = b * grow[wingFloors - 1] + wingOut * (1.0f + 0.14f * F * (wingFloors - 1));
            RoofShape over = houseRoof(half);
            over.rise = std::min(over.rise, slope(roof, 1.0f) * 0.95f);
            within({{wingX, 0, front * 0.5f}, {0, 0, -1}, {0, 1, 0}, {1, 0, 0}}, [&] { gable(front * 0.5f, half, wingTop, over); });
        }

        // Windows in the roof, where nothing stands before them.
        const float ridge = y + slope(roof, 1.0f);
        if (gabled && ta >= tb && roof.rise > 2.0f && turret <= 0.1f && roll(kSecondSeed, 5) < 0.65f) {
            const int count = winged ? 1 : 2;
            for (int i = 0; i < count; ++i) {
                const float x = winged ? -wingSide * ta * 0.38f : (i ? 1.0f : -1.0f) * ta * 0.45f;
                const float half = 0.72f, high = std::min(1.25f, roof.rise * 0.42f), z = tb * 0.72f;
                const float base = y + 0.1f + slope(roof, 1.0f - z / (tb + roof.over)) - slope(roof, roof.over / (tb + roof.over));
                within({{x, base, z * 0.5f}}, [&] {
                    around(half, z * 0.5f, 0, [&](int side, float width) {
                        if (side == 2) return;
                        wall(width, high, side == 0 ? std::vector<Opening>{{0.3f, width - 0.3f, 0.2f, high - 0.12f}} : std::vector<Opening>{});
                    });
                });
                RoofShape small = houseRoof(half);
                small.over = 0.16f, small.rise = std::min(small.rise, roof.rise * 0.4f);
                within({{x, 0, z * 0.5f}, {0, 0, -1}, {0, 1, 0}, {1, 0, 0}}, [&] { gable(z * 0.5f, half, base + high, small); });
            }
        }

        if (roll(kFourthSeed, 4) < 0.8f) {
            const float x = -wingSide * ta * roll(kFourthSeed, 5, 0.35f, 0.7f), z = -tb * roll(kFourthSeed, 6, 0.1f, 0.4f);
            const float w = stretched(kFourthSeed, 7, 0.42f, 0.4f), high = ridge + 0.7f + F * roll(kFourthSeed, 8, 0.6f, 2.6f);
            box({x - w, y, z - w * 0.8f}, {x + w, high, z + w * 0.8f}, 6, 0.1f);
            box({x - w - 0.1f, high, z - w * 0.8f - 0.1f}, {x + w + 0.1f, high + 0.18f, z + w * 0.8f + 0.1f}, 5, 0.1f);
            box({x - w * 0.45f, high + 0.18f, z - w * 0.45f}, {x + w * 0.45f, high + 0.6f, z + w * 0.45f}, 6, kRoof);
        }

        if (turret > 0.1f) roundTower(-wingSide * ta * 0.95f, tb * 0.95f, turretLow, ridge * roll(kFirstSeed, 13, 0.72f, 1.0f), turret, roof.curve);
        stand();

        // The garden: the plot, a path to the door, a hedge, and trees.
        const float gx = a + 3.6f, gzFront = b + (winged ? wingOut : 0.8f) + 3.2f, gzBack = b + 2.6f;
        box({-gx, -0.9f, -gzBack}, {gx, 0.0f, gzFront}, 8, 0.05f);
        const float doorZ = b * grow[0];
        box({doorX - 0.65f, 0, doorZ}, {doorX + 0.65f, 0.05f, gzFront}, 9, -0.02f);
        if (roll(kFourthSeed, 9) < 0.6f) {
            for (const float side : {-1.0f, 1.0f}) {
                const float x0 = side < 0 ? -gx + 0.3f : doorX + 1.1f, x1 = side < 0 ? doorX - 1.1f : gx - 0.3f;
                box({x0, 0, gzFront - 0.8f}, {x1, 0.75f + 0.5f * F * roll(kFourthSeed, 10), gzFront - 0.25f}, 7, kLeaves);
            }
        }
        tree(-wingSide * (gx - 1.4f), 0, gzFront - 2.2f, roll(kFourthSeed, 11, 4.2f, 6.0f), 20);
        tree(wingSide * (gx - 1.3f), 0, -gzBack + 1.4f, roll(kFourthSeed, 12, 5.0f, 8.0f), 30);
        if (roll(kFourthSeed, 13) < 0.5f) tree(-wingSide * (gx - 1.5f), 0, -gzBack + 1.5f, roll(kFourthSeed, 14, 4.0f, 6.5f), 40);
    }

    void roundTower(float x, float z, float low, float high, float radius, float curve) {
        const Vec3 at{x, 0, z};
        const int sides = fine ? 28 : 14;
        turned(at, [&](float t) { return Vec3{radius * std::pow(t, 0.55f), low - radius * 1.3f * (1 - t), 0}; }, sides, 8, 5, 0.04f);
        turned(at, [&](float t) { return Vec3{radius, mix(low, high, t), 0}; }, sides, std::max(3, static_cast<int>((high - low) / cell)), 0, 0);
        turned(at, [&](float t) { return Vec3{radius * mix(1.0f, 1.2f, t), high - 0.12f + 0.12f * t, 0}; }, sides, 1, 5, 0);
        const float cap = radius * (2.6f + 1.6f * roll(kSecondSeed, 7));
        turned(at, [&](float t) {
            return Vec3{radius * 1.24f * (1 - t), high + cap * ((1 - curve) * t + curve * t * t), 0};
        }, sides, 12, 4, kRoof);
        if (!fine) return;
        const int rows = std::max(1, static_cast<int>((high - low) / 2.6f));
        for (int row = 0; row < rows; ++row) {
            for (int i = 0; i < 5; ++i) {
                const float turn = (i - 1.5f) * 0.95f + (x < 0 ? -0.5f : 0.5f), y = mix(low, high, (row + 0.5f) / rows);
                Frame spot = turnedBy(at + Vec3{std::sin(turn) * radius, y, std::cos(turn) * radius}, turn);
                within(spot, [&] {
                    const float w = radius * 0.2f, h = 0.62f;
                    box({-w - 0.07f, -h - 0.07f, -0.2f}, {w + 0.07f, h + 0.07f, 0.03f}, 3, kTrim);
                    box({-w, -h, -0.2f}, {w, h, 0.045f}, 1, kGlass);
                });
            }
        }
    }

    // A building of several floors on a plot of 2a by 2b. [free] lets it move and turn any way; one in
    // a row keeps its sides closed.
    void tower(float a, float b, int floors, bool free, bool shop) {
        const float F = plan.fantasy;
        const float style = roll(kFirstSeed, 1);
        const bool classic = style < 0.4f, modern = !classic && style < 0.7f;
        const float base = classic ? 4.0f : 3.7f;
        const float real = roll(kFirstSeed, 2, 2.95f, 3.3f);
        // The body is three stacks of floors. Real ones keep in line or step back; others drift.
        const int sections = floors >= 3 ? 3 : 1;
        float height = 0.0f;
        std::vector<float> heights(floors);
        for (int i = 0; i < floors; ++i) {
            heights[i] = i == 0 ? base : stretched(kFirstSeed, 20 + i, real, 0.3f);
            height += heights[i];
        }
        setMotion(height, free ? 1.0f : 0.0f);

        const float bay = roll(kThirdSeed, 1, 2.3f, 3.3f);
        const float share = modern ? roll(kThirdSeed, 2, 0.66f, 0.86f) : roll(kThirdSeed, 2, 0.4f, 0.54f);
        const float tallness = modern ? roll(kThirdSeed, 3, 0.52f, 0.7f) : roll(kThirdSeed, 3, 0.5f, 0.62f);
        const float sill = modern ? 0.16f : 0.24f;
        const bool balconies = fine && roll(kFourthSeed, 1) < 0.5f;
        const float balconyBay = roll(kFourthSeed, 2);

        float y = 0.0f, ta = a, tb = b;
        int floor = 0;
        for (int part = 0; part < sections; ++part) {
            const int until = part + 1 == sections ? floors : std::max(floor + 1, floors * (part + 1) / sections);
            const float back = classic || modern || !free ? 1.0f : 1.0f - 0.17f * part;
            const float made = part == 0 ? roll(kFirstSeed, 40, 0.72f, 0.95f) : roll(kFirstSeed, 40 + part, 0.6f, 1.24f);
            const float size = mix(back, made, F * (free ? 1.0f : 0.3f));
            const float deep = mix(back, roll(kFirstSeed, 44 + part, 0.7f, 1.2f), F * (free ? 1.0f : 0.45f));
            const float pa = free ? a * size : a, pb = b * deep;
            const float turn = free && part > 0 ? F * roll(kFirstSeed, 48 + part, -0.55f, 0.55f) : 0.0f;
            const float shiftX = free && part > 0 ? F * a * roll(kFirstSeed, 52 + part, -0.3f, 0.3f) : 0.0f;
            const float shiftZ = free && part > 0 ? F * b * roll(kFirstSeed, 56 + part, -0.25f, 0.3f) : 0.0f;
            within(turnedBy({shiftX, 0, shiftZ}, turn), [&] {
                if (part > 0) flat({-pa, y, -pb}, {pa * 2, 0, 0}, {0, 0, pb * 2}, 5, 0);
                for (; floor < until; ++floor) {
                    const float h = heights[floor];
                    around(pa, pb, y, [&](int side, float width) {
                        std::vector<Opening> holes;
                        const bool closed = !free && side % 2 == 1 && side != endSide;
                        if (!closed && floor == 0 && side == 0 && shop) {
                            // The shop front: wide panes and a door.
                            const int count = std::max(2, static_cast<int>(width / 3.0f));
                            const int door = std::min(count - 1, static_cast<int>(roll(kThirdSeed, 6) * count));
                            for (int i = 0; i < count; ++i) {
                                const float x = width * i / count, w = width / count;
                                if (i == door) holes.push_back({x + w * 0.5f - 0.6f, x + w * 0.5f + 0.6f, 0.0f, 2.5f, true});
                                else holes.push_back({x + 0.28f, x + w - 0.28f, 0.45f, 2.9f});
                            }
                        } else if (!closed) {
                            holes = windows(width, h, floor * 4 + side, bay, share, tallness, sill);
                        }
                        wall(width, h, holes);
                        if (side != 0) return;
                        if (shop && floor == 0 && fine) {
                            if (roll(kFourthSeed, 3) < 0.6f) {
                                // An awning, sloping down over the sidewalk.
                                const float out = 1.3f, high = h - 0.45f;
                                patch([&](float s, float t) { return Vec3{0.2f + (width - 0.4f) * s, high - 0.55f * (1 - t), out * (1 - t)}; }, 4, 2, 6, kRoof);
                                patch([&](float s, float t) { return Vec3{0.2f + (width - 0.4f) * s, high - 0.55f - 0.22f * (1 - t), out}; }, 4, 1, 6, kRoof);
                            } else {
                                box({0, h - 0.7f, 0}, {width, h - 0.25f, 0.18f}, 5, 0.04f);
                            }
                        }
                        if (balconies && floor > 0 && !holes.empty()) {
                            const size_t which = std::min(holes.size() - 1, static_cast<size_t>(balconyBay * holes.size()));
                            const Opening& hole = holes[which];
                            const float out = 1.1f, x0 = hole.x0 - 0.35f, x1 = hole.x1 + 0.35f;
                            box({x0, 0.0f, 0}, {x1, 0.16f, out}, 5, 0);
                            box({x0, 1.0f, out - 0.07f}, {x1, 1.08f, out}, 6, 0.25f);
                            for (const float x : {x0, x1 - 0.07f}) box({x, 1.0f, 0}, {x + 0.07f, 1.08f, out}, 6, 0.25f);
                            const int bars = static_cast<int>((x1 - x0) / 0.32f);
                            for (int i = 0; i <= bars; ++i) {
                                const float x = mix(x0, x1 - 0.04f, static_cast<float>(i) / bars);
                                box({x, 0.16f, out - 0.05f}, {x + 0.04f, 1.0f, out - 0.01f}, 6, 0.25f);
                            }
                        }
                    });
                    y += h;
                    // A thin ledge above the first floor, and at each one on some.
                    const float lip = classic ? 0.2f : 0.08f;
                    if (floor == 0 || (classic && fine && floor + 1 < floors && roll(kFourthSeed, 4) < 0.5f)) {
                        const float left = free || endSide == 3 ? lip : -0.03f, right = free || endSide == 1 ? lip : -0.03f;
                        box({-pa - left, y - 0.13f, -pb - lip}, {pa + right, y + 0.07f, pb + lip}, 5, 0);
                    }
                }
                ta = pa, tb = pb;
                if (part + 1 < sections) flat({-pa, y, pb}, {pa * 2, 0, 0}, {0, 0, -pb * 2}, 5, 0.03f);
                else crown(ta, tb, y, free, classic, modern);
            });
        }
        stand();
    }

    void crown(float a, float b, float y, bool free, bool classic, bool modern) {
        const float F = plan.fantasy;
        const float kind = roll(kSecondSeed, 0);
        const float rare = roll(kSecondSeed, 1);
        if (classic && kind < 0.55f) {
            RoofShape roof;
            roof.cut = 0.4f, roof.rise = 3.0f * (1.0f + F * (0.5f + rare)), roof.curve = 0.3f + 0.4f * F, roof.over = free ? 0.35f : 0.05f;
            hip(a, b, y, roof);
            return;
        }
        if (!modern && kind < 0.72f) {
            RoofShape roof;
            roof.rise = std::min(a, b) * mix(0.55f, 1.6f + 1.6f * rare, F), roof.curve = 0.6f * F, roof.over = free ? 0.4f : 0.05f;
            hip(a, b, y, roof);
            return;
        }
        flatRoof(a, b, y, classic ? 0.4f : 0.0f);
        // A point that rises from the roof as the place gets fantastic.
        const float spire = ease(0.3f, 0.9f, F) * (rare < (free ? 0.55f : 0.3f) ? 1.0f : 0.0f);
        if (spire > 0.05f) {
            RoofShape point;
            const float half = std::min(a, b) * 0.62f;
            point.rise = half * (2.0f + 4.5f * roll(kSecondSeed, 3)) * spire, point.curve = 0.7f, point.over = 0.1f;
            box({-half, y, -half}, {half, y + 1.8f, half}, 0, 0);
            hip(half, half, y + 1.8f, point);
            return;
        }
        // The stair house, a tank on legs, and machines.
        const float w = std::min(a * 0.35f, 2.2f);
        box({-a * 0.5f - w * 0.5f, y + 0.2f, -b * 0.45f}, {-a * 0.5f + w, y + 2.6f, -b * 0.45f + w * 1.4f}, 6, 0.04f);
        if (roll(kFourthSeed, 5) < 0.5f && a > 3.0f) {
            const float r = std::min(1.3f, b * 0.3f), x = a * 0.42f, z = -b * 0.25f;
            for (const float sx : {-1.0f, 1.0f}) {
                for (const float sz : {-1.0f, 1.0f}) {
                    box({x + sx * r * 0.65f - 0.07f, y + 0.2f, z + sz * r * 0.65f - 0.07f}, {x + sx * r * 0.65f + 0.07f, y + 1.7f, z + sz * r * 0.65f + 0.07f}, 6, 0.25f);
                }
            }
            const int sides = fine ? 20 : 10;
            turned({x, y, z}, [&](float t) { return Vec3{r * t, 1.7f, 0}; }, sides, 1, 7, 0.12f);
            turned({x, y, z}, [&](float t) { return Vec3{r, mix(1.7f, 3.7f, t), 0}; }, sides, 2, 7, 0.12f);
            turned({x, y, z}, [&](float t) { return Vec3{r * 1.1f * (1 - t), 3.7f + 0.8f * t, 0}; }, sides, 2, 6, kRoof);
        } else if (fine) {
            box({a * 0.2f, y + 0.2f, -b * 0.3f}, {a * 0.2f + 1.5f, y + 1.3f, -b * 0.3f + 1.0f}, 6, 0.08f);
        }
    }

    int floorsFor(float low, float high, int key) const {
        const float real = roll(kFirstSeed, key, low, high);
        return std::clamp(static_cast<int>(std::lround(real * (0.4f + plan.height * 1.72f))), 1, 60);
    }

    void buildHouse() {
        cell = 1.0f;
        house();
    }

    void buildTower() {
        cell = 1.5f;
        const float a = roll(kFirstSeed, 10, 5.5f, 9.0f) * (1.0f - 0.2f * plan.fantasy), b = roll(kFirstSeed, 11, 5.0f, 8.0f) * (1.0f - 0.15f * plan.fantasy);
        const float gx = a + 3.4f, gz = b + 3.4f;
        box({-gx, -1.0f, -gz}, {gx, 0.0f, gz}, 8, 0.04f);
        tower(a, b, floorsFor(5.0f, 12.0f, 12), true, true);
        tree(-gx + 1.3f, 0, gz - 1.2f, roll(kFourthSeed, 11, 5.0f, 7.0f), 20);
        tree(gx - 1.3f, 0, gz - 1.2f, roll(kFourthSeed, 12, 5.0f, 7.0f), 30);
        lamp(0.6f - a, gz - 0.7f);
    }

    void lamp(float x, float z) {
        const float high = 4.6f * (1.0f + 0.4f * plan.fantasy);
        box({x - 0.05f, 0, z - 0.05f}, {x + 0.05f, high, z + 0.05f}, 6, 0.4f);
        box({x - 0.05f, high - 0.06f, z - 0.05f}, {x + 0.05f, high, z + 0.9f}, 6, 0.4f);
        box({x - 0.14f, high - 0.16f, z + 0.5f}, {x + 0.14f, high - 0.04f, z + 1.05f}, 6, 0.4f);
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
    void buildNature() {
        cell = 3.0f;
        fine = false;
        constexpr float kHalf = 60.0f;
        const float F = plan.fantasy, M = plan.motion;
        const float high = (12.0f + 62.0f * plan.height) * roll(kFirstSeed, 1, 0.8f, 1.2f) * (1.0f + 0.55f * F);
        const bool wet = roll(kFirstSeed, 2) < 0.75f;
        const float bendy = roll(kFirstSeed, 3, 6.0f, 14.0f) * (1.0f + 0.8f * F), phase = roll(kFirstSeed, 4, 0.0f, 2 * kPi);
        const float across = roll(kFirstSeed, 5, -16.0f, 16.0f), broad = roll(kFirstSeed, 6, 4.0f, 7.5f);
        const auto river = [&](float z) { return across + bendy * std::sin(z * 0.055f + phase); };
        const float level = -1.6f;
        const auto land = [&](float x, float z) {
            const float back = ease(0.35f, -0.85f, z / kHalf);
            float ridges = 0.0f, size = 1.0f, wide = 0.021f;
            for (int i = 0; i < 5; ++i) {
                const float ridge = 1.0f - std::fabs(bumps(kFirstSeed, 100 + i * 7, x * wide + 11.3f * i, z * wide - 5.7f * i));
                ridges += ridge * ridge * size * (i == 0 ? 1.0f : std::min(1.0f, ridges));
                size *= 0.4f, wide *= 2.1f;
            }
            float y = back * high * std::pow(ridges * 0.62f, 1.25f);
            // Fantastic mountains break into shelves, and lean the way they move.
            const float shelf = high * 0.17f, step = y / shelf, whole = std::floor(step);
            y = mix(y, (whole + ease(0.55f, 1.0f, step - whole)) * shelf, F * roll(kFirstSeed, 7, 0.25f, 0.85f));
            y += (1.0f - back * 0.6f) * (2.2f * bumps(kFirstSeed, 200, x * 0.05f, z * 0.05f) + 0.8f * bumps(kFirstSeed, 220, x * 0.13f, z * 0.13f) + 1.4f);
            if (wet) {
                const float off = std::fabs(x - river(z)) / (broad * (1.0f + 0.3f * z / kHalf));
                y = mix(level - 1.2f, y, ease(0.75f, 2.6f, off));
            }
            return y;
        };
        const auto swayed = [&](Vec3 p) {
            const float up = std::max(0.0f, p.y);
            return p + Vec3{M * up * 0.32f * std::sin(p.z * 0.03f + phase), 0, 0};
        };
        constexpr int kGrid = 120;
        patch([&](float s, float t) {
            const float x = mix(-kHalf, kHalf, s), z = mix(kHalf, -kHalf, t);
            return swayed({x, land(x, z), z});
        }, kGrid, kGrid, 9, 0.03f);
        constexpr float kFloor = -7.0f;
        const Vec3 corners[5] = {{-kHalf, 0, kHalf}, {kHalf, 0, kHalf}, {kHalf, 0, -kHalf}, {-kHalf, 0, -kHalf}, {-kHalf, 0, kHalf}};
        for (int i = 0; i < 4; ++i) {
            patch([&](float s, float t) {
                const float x = mix(corners[i].x, corners[i + 1].x, s), z = mix(corners[i].z, corners[i + 1].z, s);
                return swayed({x, mix(kFloor, land(x, z), t), z});
            }, kGrid, 4, 8, 0.1f);
        }
        if (wet) {
            // Flush with the edge of the land, where the river is cut.
            patch([&](float s, float t) { return Vec3{mix(-kHalf, kHalf, s), level, mix(kHalf, -kHalf, t)} * 0.999f; }, 40, 40, 10, kWater);
        }

        for (int i = 0; i < 16; ++i) {
            const float x = roll(kSecondSeed, 300 + i, -0.92f, 0.92f) * kHalf, z = roll(kSecondSeed, 330 + i, -0.35f, 0.92f) * kHalf;
            const float size = std::pow(roll(kSecondSeed, 360 + i), 2.2f) * 4.2f + 0.7f;
            rock({x, land(x, z) + size * 0.15f, z}, size * (1.0f + 0.5f * F), 400 + i);
        }
        // Standing stones that grow out of the ground as it gets fantastic.
        const float spires = ease(0.25f, 0.9f, F);
        for (int i = 0; spires > 0.02f && i < 4; ++i) {
            const float x = roll(kSecondSeed, 500 + i, -0.8f, 0.8f) * kHalf, z = roll(kSecondSeed, 510 + i, -0.3f, 0.5f) * kHalf;
            const float tallness = spires * roll(kSecondSeed, 520 + i, 12.0f, 34.0f), wide = roll(kSecondSeed, 530 + i, 2.2f, 4.6f);
            const float lean = (roll(kSecondSeed, 540 + i) - 0.5f) * (0.3f + M) * tallness * 0.6f, y = land(x, z);
            patch([&](float s, float t) {
                const float notch = 1.0f + 0.16f * bumps(kSecondSeed, 550 + i, s * 5.0f, t * 6.0f) + 0.12f * std::sin(t * 17.0f + i);
                const float radius = wide * std::pow(1.0f - t, 0.55f) * (1.0f - 0.35f * std::sin(t * kPi)) * notch * std::min(1.0f, spires * 1.5f);
                // Round the seam, so both ends of the ring agree.
                const float turn = s * 2 * kPi, seam = ease(0, 0.1f, s) * ease(1.0f, 0.9f, s);
                return Vec3{x + lean * t * t + std::sin(turn) * mix(radius / notch, radius, seam), y - 1.5f + t * tallness, z + std::cos(turn) * mix(radius / notch, radius, seam)};
            }, 26, 26, 12, kRock);
        }

        // Woods gather in a few places, thinner up the slopes.
        const int trees = 26 + static_cast<int>(roll(kThirdSeed, 1) * 44);
        const auto wood = [&](float x, float z) { return bumps(kThirdSeed, 40, x * 0.045f, z * 0.045f); };
        id = 1;
        for (int i = 0, tries = 0; i < trees && tries < 260; ++tries) {
            const float x = roll(kThirdSeed, 600 + tries, -0.94f, 0.94f) * kHalf, z = roll(kThirdSeed, 900 + tries, -0.55f, 0.94f) * kHalf;
            const float y = land(x, z);
            if (y < level + 1.0f || y > high * 0.55f + 4.0f || wood(x, z) < -0.1f + 0.4f * roll(kThirdSeed, 1200 + tries)) continue;
            const Vec3 at = swayed({x, y - 0.2f, z});
            tree(at.x, at.y, at.z, roll(kThirdSeed, 1500 + tries, 5.0f, 9.5f), 2000 + i * 50);
            ++i;
        }
        id = 0;

        // Islands lift off the ground, each with its own woods.
        const float afloat = ease(0.45f, 1.0f, F);
        for (int i = 0; afloat > 0.02f && i < 3; ++i) {
            const float radius = roll(kFourthSeed, 700 + i, 7.0f, 13.0f) * afloat;
            const Vec3 at{roll(kFourthSeed, 710 + i, -0.62f, 0.62f) * kHalf, high * 0.5f + roll(kFourthSeed, 720 + i, 14.0f, 34.0f) * afloat, roll(kFourthSeed, 730 + i, -0.45f, 0.35f) * kHalf};
            const float tilt = M * (roll(kFourthSeed, 740 + i) - 0.5f) * 0.5f;
            const auto rim = [&](float s) { return radius * (1.0f + 0.16f * std::sin(s * 6 * kPi + i) + 0.09f * std::sin(s * 14 * kPi + i * 2)); };
            patch([&](float s, float t) {
                const float turn = s * 2 * kPi, out = rim(s) * (1.0f - t);
                return at + Vec3{std::sin(turn) * out, std::sin(turn) * out * tilt + 1.3f * (1.0f - (1.0f - t) * (1.0f - t)), std::cos(turn) * out};
            }, 48, 8, 9, 0.03f);
            patch([&](float s, float t) {
                const float turn = s * 2 * kPi, down = 1.0f - t;
                const float ragged = 1.0f + 0.13f * std::sin(s * 22 * kPi + down * 9.0f) * down;
                const float out = rim(s) * std::pow(1.0f - down, 0.62f) * ragged;
                return at + Vec3{std::sin(turn) * out, std::sin(turn) * out * tilt - down * radius * 1.35f, std::cos(turn) * out};
            }, 48, 14, 11, kRock);
            id = 10 + i;
            for (int k = 0; k < 4; ++k) {
                const float turn = 2 * kPi * roll(kFourthSeed, 750 + k), out = radius * roll(kFourthSeed, 760 + k, 0.1f, 0.7f);
                tree(at.x + std::sin(turn) * out, at.y + 0.5f + std::sin(turn) * out * tilt, at.z + std::cos(turn) * out, roll(kFourthSeed, 770 + k, 4.0f, 7.0f) * afloat, 780 + k * 50);
            }
            id = 0;
        }

        // A cabin, on the flattest spot the dice find, to give it all a size.
        if (roll(kFourthSeed, 1) < 0.7f) {
            float best = 1e9f;
            Vec3 spot;
            for (int i = 0; i < 24; ++i) {
                const float x = roll(kFourthSeed, 10 + i, -0.7f, 0.7f) * kHalf, z = roll(kFourthSeed, 40 + i, 0.0f, 0.75f) * kHalf;
                float low = 1e9f, top = -1e9f;
                for (const float dx : {-4.0f, 0.0f, 4.0f}) for (const float dz : {-3.5f, 0.0f, 3.5f}) low = std::min(low, land(x + dx, z + dz)), top = std::max(top, land(x + dx, z + dz));
                const float bad = top - low + (low < level + 0.8f ? 50.0f : 0.0f);
                if (bad < best) best = bad, spot = {x, low, z};
            }
            if (best < 8.0f) {
                id = 60, fine = true, cell = 1.4f;
                site = turnedBy(spot, roll(kFourthSeed, 70, -0.7f, 0.7f));
                box({-3.7f, -2.0f, -3.2f}, {3.7f, best * 0.6f + 0.2f, 3.2f}, 5, kRock);
                site.origin.y += best * 0.6f + 0.2f;
                cabin();
                stand();
                site = {}, id = 0, fine = false;
            }
        }
    }

    void cabin() {
        const float F = plan.fantasy, h = 2.7f * (1.0f + 0.35f * F);
        setMotion(h + 2.0f, 1.0f);
        around(3.2f, 2.7f, 0.0f, [&](int side, float width) {
            std::vector<Opening> holes;
            if (side == 0) holes = {{0.8f, 2.0f, 1.0f, 2.1f}, {width - 2.2f, width - 1.1f, 0.0f, 2.1f, true}};
            else holes = {{width * 0.5f - 0.6f, width * 0.5f + 0.6f, 1.0f, 2.1f}};
            wall(width, h, holes);
        });
        RoofShape roof;
        roof.rise = 2.4f * (1.0f + 0.9f * F), roof.curve = 0.75f * F, roof.over = 0.6f;
        gable(3.2f, 2.7f, h, roof);
        box({1.5f, h, -1.4f}, {2.3f, h + roof.rise + 0.8f, -0.6f}, 6, 0.08f);
    }

    // Two rows of buildings that face each other across a street.
    void buildStreet() {
        // It runs away from you, so you look down it.
        const Frame down = turnedBy({}, kPi / 2);
        site = down;
        cell = 2.4f;
        constexpr float kRoad = 4.2f, kWalk = 2.6f, kDeep = 9.0f;
        constexpr int kLots = 5;
        float widths[2][kLots], total[2] = {0, 0};
        for (int row = 0; row < 2; ++row) {
            for (int i = 0; i < kLots; ++i) {
                id = 1 + row * 20 + i;
                widths[row][i] = roll(kFirstSeed, 70, 6.2f, 10.5f) * (1.0f + plan.fantasy * 0.45f * (roll(kFirstSeed, 71) - 0.6f));
                total[row] += widths[row][i];
            }
        }
        const float half = std::max(total[0], total[1]) * 0.5f + 1.5f;
        const float edge = kRoad + kWalk + kDeep + 1.0f;
        id = 0;
        box({-half, -1.2f, -edge}, {half, 0.0f, edge}, 8, kStreet);
        for (const float side : {-1.0f, 1.0f}) {
            box({-half, 0, side > 0 ? kRoad : -edge}, {half, 0.16f, side > 0 ? edge : -kRoad}, 9, 0.02f);
        }
        for (float x = -half + 1.5f; x + 1.6f < half; x += 3.6f) box({x, 0, -0.08f}, {x + 1.6f, 0.02f, 0.08f}, 10, 0);
        for (int row = 0; row < 2; ++row) {
            // The near row faces away from you, toward the far one.
            const float side = row == 0 ? -1.0f : 1.0f;
            float x = -total[row] * 0.5f;
            for (int i = 0; i < kLots; ++i) {
                id = 1 + row * 20 + i;
                paint = id;
                const float width = widths[row][i], b = kDeep * 0.5f - roll(kFirstSeed, 72) * 0.5f;
                site = down.inside(turnedBy({x + width * 0.5f, 0.16f, side * (kRoad + kWalk + b)}, side > 0 ? kPi : 0.0f));
                endSide = i == 0 ? (row == 0 ? 3 : 1) : i + 1 == kLots ? (row == 0 ? 1 : 3) : -1;
                tower(width * 0.5f, b, floorsFor(2.4f, 5.6f, 73), false, roll(kFirstSeed, 74) < 0.6f);
                x += width;
            }
        }
        site = down;
        endSide = -1;
        id = 0, paint = 0;
        for (int i = 0; i < 6; ++i) {
            const float x = mix(-half, half, (i + 0.5f) / 6.0f);
            const float z = (i % 2 ? 1.0f : -1.0f) * (kRoad + 0.7f);
            if (roll(kFourthSeed, 60 + i) < 0.75f) tree(x, 0.16f, z, roll(kFourthSeed, 70 + i, 3.6f, 5.4f), 80 + i * 10);
            within(turnedBy({x + half / 6.0f, 0.16f, -z}, z > 0 ? 0.0f : kPi), [&] { lamp(0, 0); });
        }
    }

    // Blocks on a grid of streets, taller toward the middle, on a hill if it's fantastic.
    void buildCity() {
        cell = 7.0f;
        fine = false;
        constexpr int kBlocks = 4;
        constexpr float kRoad = 9.0f;
        float columns[kBlocks], rows[kBlocks], wide = 0, deep = 0;
        for (int i = 0; i < kBlocks; ++i) {
            columns[i] = roll(kFirstSeed, 10 + i, 26.0f, 42.0f);
            rows[i] = roll(kFirstSeed, 20 + i, 24.0f, 36.0f);
            wide += columns[i] + kRoad, deep += rows[i] + kRoad;
        }
        const float halfX = wide * 0.5f, halfZ = deep * 0.5f;
        const float hill = plan.fantasy * roll(kFirstSeed, 30, 18.0f, 42.0f);
        const float peakX = roll(kFirstSeed, 31, -0.3f, 0.3f) * halfX, peakZ = roll(kFirstSeed, 32, -0.35f, 0.1f) * halfZ;
        const auto ground = [&](float x, float z) {
            const float dx = (x - peakX) / halfX, dz = (z - peakZ) / halfZ;
            return hill * std::exp(-2.6f * (dx * dx + dz * dz));
        };
        const auto land = [&](float x0, float x1, float z0, float z1, float up, float skirt, int part, float tone) {
            const int nx = std::max(2, static_cast<int>((x1 - x0) / 5.0f)), nz = std::max(2, static_cast<int>((z1 - z0) / 5.0f));
            patch([&](float s, float t) {
                const float x = mix(x0, x1, s), z = mix(z1, z0, t);
                return Vec3{x, ground(x, z) + up, z};
            }, nx, nz, part, tone);
            const Vec3 corners[5] = {{x0, 0, z1}, {x1, 0, z1}, {x1, 0, z0}, {x0, 0, z0}, {x0, 0, z1}};
            for (int i = 0; i < 4; ++i) {
                patch([&](float s, float t) {
                    const float x = mix(corners[i].x, corners[i + 1].x, s), z = mix(corners[i].z, corners[i + 1].z, s);
                    const float high = ground(x, z) + up;
                    return Vec3{x, mix(skirt < 0 ? skirt : high - skirt, high, t), z};
                }, i % 2 ? nz : nx, 1, part, tone);
            }
        };
        land(-halfX, halfX, -halfZ, halfZ, 0, -4.0f, 8, kStreet);

        const int plaza = static_cast<int>(roll(kFirstSeed, 33) * kBlocks * kBlocks);
        float z = -halfZ + kRoad * 0.5f;
        for (int row = 0; row < kBlocks; ++row) {
            float x = -halfX + kRoad * 0.5f;
            for (int column = 0; column < kBlocks; ++column) {
                const float bw = columns[column], bd = rows[row];
                const int block = row * kBlocks + column;
                id = 0, paint = 0, site = {};
                land(x, x + bw, z, z + bd, 0.3f, 0.5f, 9, 0.03f);
                if (block == plaza) {
                    for (int i = 0; i < 9; ++i) {
                        const float tx = x + bw * mix(0.12f, 0.88f, roll(kFourthSeed, 200 + i)), tz = z + bd * mix(0.12f, 0.88f, roll(kFourthSeed, 220 + i));
                        tree(tx, ground(tx, tz) + 0.3f, tz, roll(kFourthSeed, 240 + i, 8.0f, 12.0f), 260 + i * 6);
                    }
                    x += bw + kRoad;
                    continue;
                }
                constexpr int kAcross = 3;
                float cuts[kAcross + 1] = {0, 0, 0, 1};
                id = 500 + block;
                cuts[1] = roll(kFirstSeed, 1, 0.26f, 0.4f), cuts[2] = roll(kFirstSeed, 2, 0.6f, 0.74f);
                for (int lot = 0; lot < kAcross * 2; ++lot) {
                    id = 1000 + block * 8 + lot;
                    paint = 1 + lot + block * 6;
                    const int i = lot % kAcross;
                    const bool near = lot >= kAcross;
                    const float x0 = x + 1.6f + (bw - 3.2f) * cuts[i], x1 = x + 1.6f + (bw - 3.2f) * cuts[i + 1];
                    const float a = (x1 - x0) * 0.5f - 0.35f, b = bd * 0.25f - roll(kFirstSeed, 75, 1.0f, 2.4f);
                    const float cx = (x0 + x1) * 0.5f, cz = z + bd * (near ? 0.75f : 0.25f) + (near ? 0.6f : -0.6f);
                    if (roll(kFirstSeed, 76) < 0.1f) {
                        tree(cx, ground(cx, cz) + 0.3f, cz, roll(kFourthSeed, 1, 8.0f, 12.0f), 2);
                        continue;
                    }
                    const float dx = (cx - peakX) / halfX, dz = (cz - peakZ) / halfZ;
                    const float middle = std::exp(-3.2f * (dx * dx + dz * dz));
                    const float slim = 1.0f - 0.3f * plan.fantasy * roll(kFirstSeed, 77);
                    const int floors = std::max(2, static_cast<int>(floorsFor(3.0f, 7.0f, 73) * (1.0f + middle * roll(kFirstSeed, 78) * (2.6f + 2.4f * plan.fantasy))));
                    float low = 1e9f;
                    for (const float ex : {-a, a}) for (const float ez : {-b, b}) low = std::min(low, ground(cx + ex, cz + ez));
                    const float base = ground(cx, cz) + 0.3f;
                    site = turnedBy({cx, base, cz}, near ? 0.0f : kPi);
                    if (base - low > 0.4f) box({-a * slim, low - base - 0.5f, -b * slim}, {a * slim, 0.1f, b * slim}, 5, 0.03f);
                    tower(a * slim, b * slim, floors, true, false);
                    site = {};
                }
                x += bw + kRoad;
            }
            z += rows[row] + kRoad;
        }
    }
};

}  // namespace

SceneMesh buildScene(const ScenePlan& plan, bool fine) { return isPeople(plan.kind) ? buildPeople(plan, fine) : Builder(plan).build(); }

}  // namespace cappuccino
