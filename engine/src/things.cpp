// Things to set on a table, sit on, or hold: still lifes, furniture, and props.

#include "shapes.h"

namespace cappuccino {
namespace {

constexpr float kWood = 0.14f, kCloth = 0.05f, kMetal = 0.02f, kDark = 0.34f, kPage = -0.03f;
constexpr float kGolden = 2.39996f;

class ThingsBuilder : public ShapeBuilder {
public:
    using ShapeBuilder::ShapeBuilder;

    SceneMesh build() {
        switch (plan.kind) {
            case SceneKind::kStillLife: buildStillLife(); break;
            case SceneKind::kFurniture: buildFurniture(); break;
            default: buildProp(); break;
        }
        return std::move(mesh);
    }

private:
    float F() const { return plan.fantasy; }
    float M() const { return plan.motion; }
    bool odds(ScenePart part, int key, float chance) const { return roll(part, key) < chance; }
    int pick(ScenePart part, int key, int count) const { return std::min(static_cast<int>(roll(part, key) * count), count - 1); }

    using Points = std::vector<Vec3>;  // A side to turn: x out, y up.

    // A smooth line through points, at t from 0 to 1.
    static Vec3 through(const Points& points, float t) {
        const int last = static_cast<int>(points.size()) - 1;
        const float spot = std::clamp(t, 0.0f, 1.0f) * last;
        const int i = std::min(static_cast<int>(spot), last - 1);
        const float f = spot - i;
        const Vec3 a = points[std::max(i - 1, 0)], b = points[i], c = points[i + 1], d = points[std::min(i + 2, last)];
        return (b * 2.0f + (c - a) * f + (a * 2.0f - b * 5.0f + c * 4.0f - d) * (f * f) + (b * 3.0f - a - c * 3.0f + d) * (f * f * f)) * 0.5f;
    }
    void lathe(const Points& points, int sides, int part, float tone, float facets = 0.0f) {
        spun([&](float s, float t) {
            Vec3 p = through(points, t);
            p.x = std::max(p.x, 0.0f);
            if (facets > 0) p.x *= std::cos(kPi / facets) / std::cos(std::fmod(s * facets, 1.0f) * 2 * kPi / facets - kPi / facets);
            return p;
        }, sides, static_cast<int>(points.size()) * 7, part, tone);
    }
    void disk(Vec3 middle, float radius, int part, float tone) {
        spun([&](float, float t) { return Vec3{middle.x + radius * (1 - t), middle.y, 0}; }, 40, 2, part, tone);
    }
    void bar(Vec3 from, Vec3 to, float thick, int part, float tone, float ends = 1.0f, int sides = 12) {
        const Vec3 way = normalize(to - from) * 0.001f;
        tube({from, from + way, to - way, to}, {0, thick, thick * ends, 0}, steps(sides), part, tone);
    }
    void orb(Vec3 middle, float size, int part, float tone, int detail = 24) {
        ball(middle, [&](Vec3 way) { return way * size; }, detail, detail * 2 / 3, part, tone);
    }

    // A flat shape with a slanted edge, drawn by its outline and pushed out along z.
    // [side] gives its half width for each height t.
    template <typename Side, typename Thick>
    void slab(float low, float high, const Side& side, const Thick& thick, int across, int up, int part, float tone) {
        for (const float face : {1.0f, -1.0f}) {
            patch([&](float s, float t) {
                const float a = (2 * s - 1) * face;
                return Vec3{a * side(t), mix(low, high, t), face * thick(a, t)};
            }, across, up, part, tone);
        }
    }

    // --- Still life ------------------------------------------------------------------------------

    void bottle(float h, int key) {
        const float wide = h * roll(kFirstSeed, key, 0.14f, 0.26f), neck = wide * roll(kFirstSeed, key + 1, 0.26f, 0.42f), shoulder = h * roll(kFirstSeed, key + 2, 0.45f, 0.68f);
        const float facets = odds(kSecondSeed, key, 0.2f) ? 4.0f + pick(kSecondSeed, key + 1, 3) * 2 : 0.0f, swell = roll(kFirstSeed, key + 3, 0.85f, 1.12f + 0.5f * F());
        lathe({{wide * 0.9f, 0, 0}, {wide, h * 0.03f, 0}, {wide * swell, shoulder * 0.5f, 0}, {wide, shoulder, 0}, {mix(neck, wide, 0.4f), mix(shoulder, h, 0.3f), 0}, {neck, mix(shoulder, h, 0.55f), 0}, {neck, h * 0.93f, 0}, {neck * 1.18f, h * 0.95f, 0}, {neck * 1.18f, h * 0.985f, 0}}, 48, 2, 0.02f, facets);
        if (odds(kSecondSeed, key + 2, 0.55f)) bar({0, h * 0.94f, 0}, {0, h * 1.06f, 0}, neck * 0.9f, 3, kWood, 1.08f, 20);
        else spun([&](float, float t) { return Vec3{neck * 1.18f * (1 - t) + 0.0f, h * 0.985f - t * h * 0.02f, 0}; }, 30, 2, 3, kDark);
        if (facets == 0 && odds(kSecondSeed, key + 3, 0.5f)) spun([&](float, float t) { return Vec3{through({{wide * swell, 0, 0}, {wide * swell, 0, 0}}, t).x * 1.015f, mix(shoulder * 0.38f, shoulder * 0.68f, t), 0}; }, 48, 1, 4, kPage);
    }
    void vase(float h, int key) {
        const float wide = h * roll(kFirstSeed, key, 0.2f, 0.42f), foot = wide * roll(kFirstSeed, key + 1, 0.4f, 0.8f), neck = wide * roll(kFirstSeed, key + 2, 0.3f, 0.85f), lip = neck * roll(kFirstSeed, key + 3, 1.05f, 1.6f), belly = roll(kFirstSeed, key + 4, 0.28f, 0.66f);
        const float flutes = odds(kSecondSeed, key, 0.3f) ? 0.03f : 0.0f;
        const Points side{{foot, 0, 0}, {foot * 1.02f, h * 0.02f, 0}, {wide * 0.92f, h * belly * 0.55f, 0}, {wide, h * belly, 0}, {mix(neck, wide, 0.55f), h * mix(belly, 0.9f, 0.55f), 0}, {neck, h * 0.88f, 0}, {lip, h, 0}};
        spun([&](float s, float t) {
            Vec3 p = through(side, t);
            p.x *= 1 + flutes * std::sin(s * 2 * kPi * 18) * std::sin(t * kPi);
            return p;
        }, flutes > 0 ? 130 : 56, 44, 2, 0);
        const Points inside{{lip, h, 0}, {neck * 0.9f, h * 0.9f, 0}, {neck * 0.85f, h * 0.7f, 0}, {0, h * 0.66f, 0}};
        lathe(inside, 48, 3, kDark);
        if (odds(kSecondSeed, key + 1, 0.4f)) {
            for (const float hand : {1.0f, -1.0f}) {
                Points path;
                std::vector<float> radii;
                const Vec3 from = through(side, 0.9f), to = through(side, 0.52f);
                for (int i = 0; i <= 14; ++i) {
                    const float t = i / 14.0f, bow = std::sin(t * kPi);
                    const Vec3 p = from * (1 - t) + to * t;
                    path.push_back({hand * (p.x * 0.97f + bow * wide * 0.5f), p.y + bow * h * 0.04f, 0});
                    radii.push_back(h * 0.022f);
                }
                tube(path, radii, 12, 4, 0);
            }
        }
        if (odds(kThirdSeed, key + 2, 0.45f)) {
            // Dry branches, with a few leaves.
            const int stems = 3 + pick(kThirdSeed, key + 3, 4);
            for (int i = 0; i < stems; ++i) {
                const float turn = i * kGolden + roll(kThirdSeed, key + 10 + i), lean = roll(kThirdSeed, key + 20 + i, 0.2f, 0.7f), size = h * roll(kThirdSeed, key + 30 + i, 0.7f, 1.3f);
                const Vec3 out{std::sin(turn), 0, std::cos(turn)};
                Points path;
                std::vector<float> radii;
                for (int k = 0; k <= 9; ++k) {
                    const float t = k / 9.0f;
                    path.push_back(out * (size * lean * t * t + neck * 0.5f * t) + Vec3{0, h * 0.7f + size * t, 0} + Vec3{out.z, 0, -out.x} * (size * 0.05f * std::sin(t * 7 + i)));
                    radii.push_back(h * 0.012f * (1 - 0.7f * t));
                }
                tube(path, radii, 7, 5, kWood);
                for (int k = 4; k <= 9; ++k) {
                    for (const float hand : {1.0f, -1.0f}) {
                        const Vec3 y = normalize(Vec3{out.z * hand, 0.6f, -out.x * hand} + out * 0.3f), x = normalize(cross(y, out));
                        leaf({path[k], x, y, cross(x, y)}, size * 0.2f, size * 0.045f, 0.5f, 0.3f, 0.45f, 3, 6, 6, 0.1f);
                    }
                }
            }
        }
    }
    void fruit(int kind, float size, int key) {
        if (kind == 0 || kind == 1) {
            // An apple or a pear, with its stem.
            const bool pear = kind == 1;
            const uint32_t seed = seedOf(kFirstSeed, key);
            const float top = pear ? 2.35f : 1.62f;
            const Points side = pear ? Points{{0, 0.06f, 0}, {0.55f, 0.02f, 0}, {0.98f, 0.5f, 0}, {0.92f, 1.05f, 0}, {0.52f, 1.65f, 0}, {0.4f, 2.1f, 0}, {0.16f, 2.38f, 0}, {0, 2.32f, 0}}
                                     : Points{{0, 0.14f, 0}, {0.3f, 0.02f, 0}, {0.8f, 0.28f, 0}, {1.02f, 0.92f, 0}, {0.84f, 1.5f, 0}, {0.42f, 1.7f, 0}, {0.12f, 1.52f, 0}, {0, 1.4f, 0}};
            spun([&](float s, float t) {
                Vec3 p = through(side, t);
                p.x = std::max(0.0f, p.x) * (1 + 0.035f * std::cos(s * 10 * kPi) * (pear ? 0.3f : 1.0f) + 0.05f * noise3({std::sin(s * 2 * kPi), t * 2, std::cos(s * 2 * kPi)}, seed));
                return Vec3{p.x * size, p.y * size, 0};
            }, 40, 36, 2, 0.06f);
            tube({{0, (top - 0.28f) * size, 0}, {0.05f * size, (top + 0.1f) * size, 0}, {0.2f * size, (top + 0.42f) * size, 0}}, {0.05f * size, 0.04f * size, 0.06f * size}, 8, 3, kWood);
            if (odds(kSecondSeed, key, 0.5f)) leaf(standing({0.05f * size, (top + 0.1f) * size, 0}, {1, 0.5f, 0.3f}), 0.9f * size, 0.26f * size, 0.9f, 0.4f, 0.45f, 5, 9, 4, 0.16f);
        } else if (kind == 2) {
            const uint32_t seed = seedOf(kFirstSeed, key);
            ball({0, size * 0.95f, 0}, [&](Vec3 v) { return Vec3{v.x, v.y * 0.94f, v.z} * (size * (1 + 0.006f * noise3(v * 14.0f, seed) - 0.05f * std::exp(-14 * (1 - v.y)))); }, 44, 30, 2, 0.04f);
            orb({0, size * 1.84f, 0}, size * 0.09f, 3, 0.2f, 10);
        } else if (kind == 3) {
            ball({0, size * 0.8f, 0}, [&](Vec3 v) { return Vec3{v.x * (1.28f + 0.16f * std::pow(std::fabs(v.x), 8.0f)), v.y * 0.84f, v.z * 0.84f} * size; }, 36, 24, 2, 0.0f);
        } else {
            // Grapes, in a bunch.
            for (int i = 0; i < 26; ++i) {
                const float t = (i + 0.5f) / 26, turn = i * kGolden, wide = size * 1.05f * std::sqrt(1 - t) * mix(0.55f, 1.0f, t);
                paint = i % 13;
                orb({std::sin(turn) * wide + (t - 0.5f) * size * 2.2f, size * (0.38f + 0.75f * (1 - std::fabs(2 * t - 0.8f)) * (0.5f + 0.5f * std::cos(turn * 1.7f))), std::cos(turn) * wide}, size * 0.37f, 2, 0.08f, 16);
            }
            paint = 0;
            tube({{-size * 1.1f, size * 0.8f, 0}, {-size * 1.5f, size * 1.1f, 0}, {-size * 1.9f, size * 1.1f, 0.2f * size}}, {size * 0.08f, size * 0.07f, size * 0.1f}, 8, 3, kWood);
        }
    }
    void bowl(float size, int key) {
        const float deep = roll(kFirstSeed, key, 0.38f, 0.75f) * size, foot = size * 0.42f;
        lathe({{foot, 0, 0}, {foot, deep * 0.08f, 0}, {size * 0.72f, deep * 0.35f, 0}, {size * 0.94f, deep * 0.72f, 0}, {size, deep, 0}}, 56, 2, 0);
        lathe({{size, deep, 0}, {size * 0.95f, deep * 1.01f, 0}, {size * 0.86f, deep * 0.68f, 0}, {size * 0.55f, deep * 0.3f, 0}, {0, deep * 0.2f, 0}}, 56, 3, 0.06f);
        const int kind = pick(kThirdSeed, key, 4), count = 5 + pick(kThirdSeed, key + 1, 3);
        for (int i = 0; i < count; ++i) {
            const bool over = i >= count - 2;
            const float turn = i * 2 * kPi / (count - 2) + 0.4f, out = over ? size * 0.2f * (i == count - 1 ? 1 : -1) : size * 0.5f;
            paint = i + 1;
            const int what = odds(kThirdSeed, key + 10 + i, 0.65f) ? kind : pick(kThirdSeed, key + 20 + i, 4);
            const Vec3 up{roll(kThirdSeed, key + 30 + i) - 0.5f, 1, roll(kThirdSeed, key + 40 + i) - 0.5f};
            at(standing({std::sin(turn) * out, deep * (over ? 0.95f : 0.42f), over ? 0 : std::cos(turn) * out}, up, turn), [&] { fruit(what, size * roll(kThirdSeed, key + 50 + i, 0.27f, 0.33f) * (what == 1 ? 0.85f : 1.0f), key + 60 + i); });
        }
        paint = 0;
    }
    void handle(float at, float low, float high, float out, float thick, int part, float tone) {
        Points path;
        std::vector<float> radii;
        for (int i = 0; i <= 14; ++i) {
            const float a = (i / 14.0f - 0.5f) * kPi;
            path.push_back({at + std::cos(a) * out, mix(low, high, 0.5f + 0.5f * std::sin(a)), 0});
            radii.push_back(thick);
        }
        tube(path, radii, 12, part, tone);
    }
    void cup(float size, int key) {
        const float top = size * roll(kFirstSeed, key, 0.5f, 0.72f), foot = top * roll(kFirstSeed, key + 1, 0.5f, 0.92f), bulge = roll(kFirstSeed, key + 2, 0.9f, 1.1f);
        if (odds(kSecondSeed, key, 0.6f)) {
            lathe({{foot * 0.9f, 0, 0}, {top * 1.3f, size * 0.05f, 0}, {top * 1.65f, size * 0.15f, 0}}, 52, 4, 0);
            lathe({{top * 1.65f, size * 0.15f, 0}, {top * 1.25f, size * 0.08f, 0}, {foot * 0.9f, size * 0.06f, 0}, {0, size * 0.06f, 0}}, 52, 5, 0);
        }
        at({{0, size * 0.07f, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] {
            lathe({{foot, 0, 0}, {foot * 1.04f, size * 0.05f, 0}, {mix(foot, top, 0.6f) * bulge, size * 0.45f, 0}, {top, size, 0}}, 52, 2, 0);
            lathe({{top, size, 0}, {top * 0.93f, size, 0}, {top * 0.9f, size * 0.84f, 0}}, 52, 3, 0.03f);
            disk({0, size * 0.84f, 0}, top * 0.9f, 6, kDark);
            handle(top * 0.92f, size * 0.25f, size * 0.8f, size * 0.34f, size * 0.055f, 7, 0);
        });
    }
    void teapot(float size, int key) {
        const float wide = size * roll(kFirstSeed, key, 0.62f, 0.85f), h = size * roll(kFirstSeed, key + 1, 0.95f, 1.35f), mouth = wide * 0.5f;
        lathe({{wide * 0.5f, 0, 0}, {wide * 0.55f, h * 0.05f, 0}, {wide * 0.95f, h * 0.35f, 0}, {wide * 0.92f, h * 0.65f, 0}, {mouth, h * 0.93f, 0}, {mouth * 1.03f, h * 0.96f, 0}}, 56, 2, 0);
        lathe({{mouth * 1.08f, h * 0.95f, 0}, {mouth * 0.95f, h * 1.02f, 0}, {mouth * 0.4f, h * 1.13f, 0}, {mouth * 0.14f, h * 1.15f, 0}, {mouth * 0.2f, h * 1.22f, 0}, {mouth * 0.16f, h * 1.29f, 0}, {0, h * 1.31f, 0}}, 48, 3, 0);
        handle(wide * 0.8f, h * 0.22f, h * 0.82f, wide * 0.62f, size * 0.06f, 4, 0);
        Points path;
        std::vector<float> radii;
        for (int i = 0; i <= 12; ++i) {
            const float t = i / 12.0f;
            path.push_back({-wide * (0.72f + 0.85f * t), h * (0.35f + 0.62f * ease(0.1f, 1, t)), 0});
            radii.push_back(size * mix(0.19f, 0.075f, std::sqrt(t)));
        }
        tube(path, radii, 20, 5, 0);
    }
    void candle(float size, int key) {
        const float thick = size * roll(kFirstSeed, key, 0.08f, 0.17f), h = size * roll(kFirstSeed, key + 1, 0.5f, 1.2f);
        const float stand = odds(kSecondSeed, key, 0.6f) ? size * roll(kFirstSeed, key + 2, 0.2f, 0.8f) : 0.05f * size;
        lathe({{size * 0.36f, 0, 0}, {size * 0.37f, size * 0.03f, 0}, {size * 0.12f, size * 0.07f, 0}, {size * 0.06f, stand * 0.5f + size * 0.04f, 0}, {size * 0.09f, stand * 0.8f + size * 0.04f, 0}, {thick * 1.7f, stand + size * 0.03f, 0}, {thick * 1.75f, stand + size * 0.08f, 0}, {0, stand + size * 0.07f, 0}}, 40, 2, 0.1f);
        const uint32_t seed = seedOf(kSecondSeed, key + 1);
        spun([&](float s, float t) {
            const float a = s * 2 * kPi, melt = 0.5f + noise3({std::sin(a) * 2, 0, std::cos(a) * 2}, seed);
            const float side = std::min(1.0f, t / 0.8f), in = std::max(0.0f, (t - 0.8f) / 0.2f);
            return Vec3{thick * (1 + 0.16f * melt * ease(0.35f, 0.9f, side)) * (1 - in), stand + size * 0.06f + h * side - thick * (0.7f * melt * side * (1 - in) + 0.5f * in), 0};
        }, 36, 24, 3, kPage);
        const float top = stand + size * 0.06f + h - thick * 0.5f;
        tube({{0, top - 0.02f, 0}, {0.01f, top + thick * 0.5f, 0}}, {thick * 0.08f, thick * 0.07f}, 6, 4, kDark);
        lathe({{0, top + thick * 0.35f, 0}, {thick * 0.34f, top + thick * 0.9f, 0}, {thick * 0.2f, top + thick * 1.7f, 0}, {0, top + thick * 2.7f, 0}}, 20, 5, kPage);
    }
    void book(Vec3 size, int part, float tone, bool upright) {
        // The covers and the back, with the pages set in from them.
        const float board = size.y * 0.09f + 0.008f, lip = size.x * 0.03f;
        (void)upright;
        soft({-size.x * 0.5f, 0, -size.z * 0.5f}, {size.x * 0.5f, board, size.z * 0.5f}, board * 0.4f, part, tone);
        soft({-size.x * 0.5f, size.y - board, -size.z * 0.5f}, {size.x * 0.5f, size.y, size.z * 0.5f}, board * 0.4f, part, tone);
        patch([&](float s, float t) {
            const float a = (t - 0.5f) * kPi;
            return Vec3{-size.x * 0.5f - std::cos(a) * size.y * 0.16f, size.y * (0.5f + 0.5f * std::sin(a)), mix(-size.z * 0.5f, size.z * 0.5f, s)};
        }, 6, 10, part, tone);
        box({-size.x * 0.49f, board, -size.z * 0.5f + lip}, {size.x * 0.5f - lip, size.y - board, size.z * 0.5f - lip}, 9, kPage);
    }
    void books(float size, int key) {
        const int count = 2 + pick(kFirstSeed, key, 4);
        float y = 0;
        for (int i = 0; i < count; ++i) {
            const Vec3 dims{size * roll(kFirstSeed, key + 10 + i, 0.75f, 1.05f), size * roll(kFirstSeed, key + 20 + i, 0.1f, 0.26f), size * roll(kFirstSeed, key + 30 + i, 1.05f, 1.4f)};
            paint = i;
            at(turnedBy({(roll(kThirdSeed, key + 40 + i) - 0.5f) * 0.15f * size, y, 0}, (roll(kThirdSeed, key + 50 + i) - 0.5f) * (0.5f + M())), [&] { book(dims, 2, 0.05f * (i % 4), false); });
            y += dims.y;
        }
        paint = 0;
    }
    void skull(float size) {
        const auto pit = [](Vec3 v, Vec3 where, float wide, float deep) { return deep * std::exp(-dot(v - where, v - where) / (wide * wide)); };
        ball({0, size * 0.98f, -size * 0.1f}, [&](Vec3 v) {
            float reach = 1.0f;
            const Vec3 eye{std::fabs(v.x), v.y, v.z};
            reach -= pit(eye, normalize({0.4f, -0.22f, 0.88f}), 0.2f, 0.42f);          // Sockets.
            reach += pit(eye, normalize({0.4f, 0.06f, 0.95f}), 0.16f, 0.06f);           // The brow.
            reach -= pit(Vec3{v.x * 1.5f, v.y, v.z}, normalize({0, -0.5f, 0.86f}), 0.12f, 0.2f);  // The nose.
            reach += pit(eye, normalize({0.66f, -0.42f, 0.62f}), 0.2f, 0.1f);           // Cheekbones.
            reach -= pit(eye, normalize({0.85f, -0.62f, 0.25f}), 0.28f, 0.22f);         // In, under them.
            reach += pit(Vec3{v.x * 0.8f, v.y, v.z}, normalize({0, -0.8f, 0.62f}), 0.3f, 0.24f);  // The jaw.
            reach -= 0.16f * ease(0.3f, 0.95f, -v.y) * ease(0.3f, -0.4f, v.z);
            return Vec3{v.x * 0.74f, v.y * (v.y > 0 ? 0.74f : 0.98f), v.z * 0.98f} * (size * reach);
        }, 90, 64, 2, 0);
        for (int i = -4; i <= 4; ++i) {
            if (i == 0) continue;
            const float a = (i - (i > 0 ? 0.5f : -0.5f)) * 0.15f, spot = std::sin(a) * size * 0.5f;
            for (const float row : {0.155f, 0.03f}) soft({spot - size * 0.036f, size * row, size * (0.8f * std::cos(a * 1.4f) - 0.12f)}, {spot + size * 0.036f, size * (row + 0.115f), size * (0.8f * std::cos(a * 1.4f) - 0.03f)}, size * 0.025f, 3 + (i & 1), kPage);
        }
    }

    void cloth(float reach, float drop, float thick) {
        // A cloth over the edge, with its folds.
        const uint32_t seed = seedOf(kFourthSeed, 50);
        const float turn = roll(kFourthSeed, 51, -0.4f, 0.4f), wide = reach * roll(kFourthSeed, 52, 0.45f, 0.75f);
        patch([&](float s, float t) {
            const float a = 2 * s - 1, along = mix(-0.55f, 1.0f, t) * (reach + drop), x = a * wide * (1 + 0.1f * std::sin(t * 5)) + along * turn;
            const float round = 0.07f * reach, over = along - reach + round;
            const float fold = noise3({x * 4.2f / reach, along * 0.9f / reach, 0}, seed) + 0.5f * noise3({x * 8.0f / reach, along * 1.4f / reach, 3}, seed);
            if (over <= 0) return Vec3{x, thick + 0.012f * reach + 0.045f * reach * (0.5f + 0.5f * std::sin(fold * 2.2f)) * (0.4f + 0.6f * t), along};
            const float bend = std::min(over / round, kPi * 0.5f), down = std::max(0.0f, over - round * kPi * 0.5f);
            const float wave = fold * 0.1f * reach * ease(0, drop, down);
            return Vec3{x * (1 - 0.12f * down / drop), thick + 0.012f * reach - round * (1 - std::cos(bend)) - down + 0.045f * reach * (0.5f + 0.5f * std::sin(fold * 2.2f)) * std::cos(bend), reach - round + round * std::sin(bend) + 0.015f * reach + std::max(0.0f, wave + 0.03f * reach)};
        }, 70, 60, 12, 0.03f);
    }

    void buildStillLife() {
        const int kind = type(6);
        constexpr float kTable = 2.6f;
        // The table's top, or a round plinth.
        if (odds(kFourthSeed, 1, 0.5f)) soft({-kTable, -0.22f, -kTable * 0.72f}, {kTable, 0, kTable * 0.72f}, 0.05f, 0, kWood);
        else lathe({{kTable * 0.9f, -0.28f, 0}, {kTable * 0.93f, -0.26f, 0}, {kTable * 0.93f, -0.02f, 0}, {kTable * 0.91f, 0, 0}}, 72, 0, kWood), disk({0, 0, 0}, kTable * 0.91f, 0, kWood);
        const bool draped = odds(kFourthSeed, 2, 0.6f);
        if (draped) cloth(kTable * 0.72f, 0.8f, 0.03f);
        const float high = mix(0.8f, 1.35f, plan.height), ground = draped ? 0.07f : 0.0f;
        struct Spot { float x, z, wide; };
        std::vector<Spot> spots;
        int next = 0;
        // The tall things go at the back, and each one finds room beside the others.
        const auto put = [&](float wide, bool back, const auto& work) {
            const int key = 300 + next * 20;
            for (int k = 0; k < 18; ++k) {
                const float x = roll(kFourthSeed, key + k, -0.72f, 0.72f) * kTable, z = (back ? roll(kFourthSeed, key + k + 400, -0.45f, 0.02f) : roll(kFourthSeed, key + k + 400, 0.02f, 0.5f)) * kTable;
                bool clear = x * x + z * z * 1.4f < kTable * kTable * 0.62f;
                for (const Spot& s : spots) clear = clear && std::hypot(x - s.x, z - s.z) > (wide + s.wide) * 0.92f;
                if (!clear) continue;
                spots.push_back({x, z, wide});
                id = ++next;
                // Motion tips them, as if the table had been knocked.
                const float tip = M() * (roll(kFourthSeed, 900) - 0.5f) * 0.9f;
                at(standing({x, ground + std::fabs(tip) * wide * 0.3f + F() * ease(0.6f, 1, F()) * roll(kFourthSeed, 901, 0, 1.3f), z}, {tip, 1, tip * 0.5f}, roll(kFourthSeed, 902) * 6), work);
                id = 0;
                return;
            }
            ++next;
        };
        const auto loose = [&](int count, int fruits) {
            for (int i = 0; i < count; ++i) {
                put(0.34f, false, [&] { fruit(fruits >= 0 ? fruits : pick(kFirstSeed, 700, 5), roll(kFirstSeed, 701, 0.26f, 0.33f), 710); });
            }
        };
        if (kind == 1) {
            put(1.0f, true, [&] { bowl(roll(kFirstSeed, 1, 0.95f, 1.2f), 10); });
            if (odds(kThirdSeed, 1, 0.7f)) put(0.45f, true, [&] { bottle(high * roll(kFirstSeed, 2, 2.0f, 2.7f), 20); });
            loose(1 + pick(kThirdSeed, 2, 4), -1);
        } else if (kind == 2) {
            const int count = 3 + pick(kThirdSeed, 1, 3);
            for (int i = 0; i < count; ++i) put(0.5f, i < 3, [&] { bottle(high * roll(kFirstSeed, 2, 1.3f, 2.9f), 20); });
            loose(pick(kThirdSeed, 2, 3), -1);
        } else if (kind == 3) {
            put(0.8f, true, [&] { vase(high * roll(kFirstSeed, 2, 1.5f, 2.2f), 20); });
            if (odds(kThirdSeed, 1, 0.6f)) put(0.55f, true, [&] { vase(high * roll(kFirstSeed, 2, 0.9f, 1.5f), 20); });
            if (odds(kThirdSeed, 3, 0.5f)) put(0.7f, false, [&] { books(0.75f, 40); });
            loose(1 + pick(kThirdSeed, 2, 3), -1);
        } else if (kind == 4) {
            put(1.05f, true, [&] { teapot(high * roll(kFirstSeed, 2, 0.95f, 1.2f), 20); });
            const int cups = 1 + pick(kThirdSeed, 1, 3);
            for (int i = 0; i < cups; ++i) put(0.62f, i == 2, [&] { cup(0.55f, 20); });
            loose(pick(kThirdSeed, 2, 3), 3);
        } else if (kind == 5) {
            put(0.95f, true, [&] { books(1.15f, 40); });
            put(0.45f, true, [&] { candle(high * 1.3f, 20); });
            if (odds(kThirdSeed, 1, 0.5f)) put(0.6f, false, [&] { cup(0.55f, 20); });
            loose(pick(kThirdSeed, 2, 3), 0);
        } else {
            put(0.85f, false, [&] { at(turnedBy({0, 0.02f, 0}, roll(kFourthSeed, 902) * -6 + roll(kThirdSeed, 5, -0.2f, 0.9f)), [&] { skull(0.72f); }); });
            put(0.45f, true, [&] { candle(high * 1.4f, 20); });
            put(0.95f, true, [&] { books(1.05f, 40); });
            if (odds(kThirdSeed, 1, 0.6f)) put(0.45f, true, [&] { bottle(high * 2.0f, 20); });
        }
    }

    // --- Furniture -------------------------------------------------------------------------------

    // A leg from the floor up: square, turned, tapered, or bent out like an animal's.
    void leg(Vec3 top, float h, float thick, int shape, Vec3 out, int part) {
        if (shape == 0) {
            soft({top.x - thick, 0, top.z - thick}, {top.x + thick, h, top.z + thick}, thick * 0.25f, part, kWood);
        } else if (shape == 1) {
            at({{top.x, 0, top.z}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] {
                Points side{{0, 0, 0}, {thick * 0.6f, 0.01f * h, 0}, {thick * 0.85f, h * 0.06f, 0}, {thick * 0.55f, h * 0.13f, 0}};
                const int rings = 2 + pick(kSecondSeed, 30, 3);
                for (int i = 0; i < rings; ++i) {
                    const float y = mix(0.2f, 0.78f, static_cast<float>(i) / rings);
                    side.push_back({thick * roll(kSecondSeed, 31 + i, 0.85f, 1.3f), h * (y + 0.1f), 0});
                    side.push_back({thick * 0.6f, h * (y + 0.2f), 0});
                }
                side.push_back({thick * 1.05f, h * 0.92f, 0});
                side.push_back({thick * 1.05f, h, 0});
                lathe(side, 24, part, kWood);
            });
        } else {
            Points path;
            std::vector<float> radii;
            for (int i = 0; i <= 12; ++i) {
                const float t = i / 12.0f;
                const float push = shape == 2 ? (1 - t) * 0.16f * h : 0.13f * h * std::sin(t * 2 * kPi) * (t > 0.5f ? -0.9f : -0.5f) + 0.07f * h * std::pow(1 - t, 4.0f);
                path.push_back({top.x + out.x * push, h * t, top.z + out.z * push});
                radii.push_back(thick * (shape == 2 ? mix(0.5f, 1.05f, t) : mix(0.55f, 1.35f, t * t) + 0.35f * std::exp(-t * 16)));
            }
            tube(path, radii, 18, part, kWood);
            disk({0, 0, 0}, 0, part, kWood);
        }
    }
    void legs(float a, float b, float h, float thick, int shape, int part) {
        for (const float x : {-1.0f, 1.0f}) for (const float z : {-1.0f, 1.0f}) leg({x * (a - thick), h, z * (b - thick)}, h, thick, shape, {x * 0.7f, 0, z * 0.7f}, part);
    }
    // A cushion that bulges, pinched at its edges.
    void cushion(Vec3 low, Vec3 high, float soften, int part, float tone) {
        const Vec3 middle = (low + high) * 0.5f, half = (high - low) * 0.5f;
        const uint32_t seed = seedOf(kThirdSeed, static_cast<int>(mesh.parts.size() & 1023));
        for (const float face : {1.0f, -1.0f}) {
            patch([&](float s, float t) {
                const float a = 2 * s - 1, b = (2 * t - 1) * face;
                const float x = a * std::sqrt(1 - 0.12f * b * b), z = b * std::sqrt(1 - 0.12f * a * a);
                const float fat = std::pow(std::max(0.0f, (1 - a * a * a * a) * (1 - b * b * b * b)), 0.42f);
                const float dent = 1 - soften * 0.3f * std::exp(-2.5f * (a * a + b * b)) + 0.05f * soften * noise3({x * 3, z * 3, face}, seed);
                return middle + Vec3{x * half.x, face * half.y * fat * dent, z * half.z};
            }, 24, 24, part, tone);
        }
    }

    void buildFurniture() {
        const int kind = type(7);
        const float high = mix(0.85f, 1.25f, plan.height);
        const int style = pick(kSecondSeed, 1, 4);
        const float heavy = roll(kSecondSeed, 2, 0.75f, 1.35f) * (1 + 0.6f * F());
        // What makes it fantastic bends the whole piece.
        tall = 3.0f * high;
        leanX = (F() * 0.5f * (roll(kFirstSeed, 90) - 0.5f) + M() * 0.45f) * 1.6f, swayX = F() * 0.35f * (roll(kFirstSeed, 91) - 0.5f) * 2, twist = F() * 0.5f * (roll(kFirstSeed, 92) - 0.5f) + M() * 0.25f, belly = F() * roll(kFirstSeed, 93, -0.15f, 0.35f);
        cell = 0.3f;
        if (kind == 1) chair(high, heavy, style);
        else if (kind == 2) armchair(high, heavy, style);
        else if (kind == 3) table(high, heavy, style);
        else if (kind == 4) shelf(high, heavy);
        else if (kind == 5) bed(high, heavy, style);
        else if (kind == 6) lamp(high, heavy);
        else stool(high, heavy, style);
        stand();
    }

    void chair(float high, float heavy, int style) {
        const float a = roll(kFirstSeed, 1, 0.42f, 0.56f), b = roll(kFirstSeed, 2, 0.42f, 0.54f), seat = 0.98f * high, thick = 0.05f * heavy;
        const float back = seat + high * roll(kFirstSeed, 3, 0.85f, 1.5f), tip = roll(kFirstSeed, 4, 0.06f, 0.24f);
        const int look = pick(kThirdSeed, 1, 5);
        const bool padded = odds(kThirdSeed, 2, 0.55f);
        legs(a, b, seat, thick, style, 2);
        soft({-a, seat, -b}, {a, seat + 0.08f, b}, 0.03f, 1, kWood);
        if (padded) cushion({-a * 0.95f, seat + 0.04f, -b * 0.9f}, {a * 0.95f, seat + 0.2f, b * 0.95f}, 0.6f, 4, kCloth);
        const auto post = [&](float x, float t) { return Vec3{x * (1 + 0.05f * t), mix(seat, back, t), -b + thick - tip * t * t}; };
        for (const float x : {-a + thick, a - thick}) {
            Points path;
            std::vector<float> radii;
            for (int i = 0; i <= 8; ++i) path.push_back(post(x, i / 8.0f)), radii.push_back(thick * mix(1.0f, 0.8f, i / 8.0f));
            tube(path, radii, 14, 2, kWood);
            orb(post(x, 1), thick * 1.1f, 2, kWood, 14);
        }
        const auto rail = [&](float t, float tallness, float crown, int part) {
            patch([&](float s, float u) {
                const float x = mix(-a + thick, a - thick, s), turn = u * 2 * kPi, arch = crown * std::sin(s * kPi);
                const Vec3 p = post(x, t);
                return Vec3{p.x, p.y + std::cos(turn) * tallness * 0.5f + arch * (0.5f + 0.5f * std::cos(turn)), p.z - 0.04f * std::sin(s * kPi) + std::sin(turn) * thick * 0.45f};
            }, 16, 14, part, kWood);
        };
        const float crown = roll(kThirdSeed, 3) < 0.5f ? 0.0f : roll(kThirdSeed, 4, 0.08f, 0.26f);
        rail(0.94f, 0.16f, crown, 5);
        if (look == 0) {
            for (int i = 1, n = 2 + pick(kThirdSeed, 5, 3); i <= n; ++i) rail(mix(0.2f, 0.94f, static_cast<float>(i - 1) / n), 0.11f, crown * 0.6f, 5);
        } else if (look == 1 || look == 2) {
            rail(0.14f, 0.09f, 0, 5);
            const int n = look == 1 ? 4 + pick(kThirdSeed, 5, 4) : 1;
            for (int i = 0; i < n; ++i) {
                const float x = look == 1 ? mix(-a, a, (i + 1.0f) / (n + 1)) : 0;
                const float wide = look == 1 ? thick * 0.5f : a * 0.34f;
                patch([&](float s, float t) {
                    const float turn = s * 2 * kPi, swell = look == 2 ? 0.75f + 0.4f * std::sin(t * 2.4f * kPi) : 1 + 0.5f * std::sin(t * kPi);
                    const Vec3 p = post(0, mix(0.14f, 0.92f, t));
                    return Vec3{x + std::sin(turn) * wide * swell, p.y, p.z - 0.04f + std::cos(turn) * thick * 0.5f};
                }, 16, 20, 6, kWood);
            }
        } else if (look == 3) {
            rail(0.14f, 0.09f, 0, 5);
            for (const float hand : {1.0f, -1.0f}) bar(post(-a * 0.85f * hand, 0.16f), post(a * 0.85f * hand, 0.9f), thick * 0.5f, 6 + (hand > 0), kWood);
        } else {
            at(standing(post(0, 0.52f), {0, 1, -tip * 0.5f}), [&] { at({{}, {1, 0, 0}, {0, 0, 1}, {0, -1, 0}}, [&] { cushion({-a * 0.84f, -0.09f, -(back - seat) * 0.36f}, {a * 0.84f, 0.09f, (back - seat) * 0.36f}, 0.3f, 7, kCloth); }); });
        }
        if (odds(kFourthSeed, 1, 0.55f)) {
            for (const float x : {-a + thick, a - thick}) bar({x, seat * 0.35f, -b + thick}, {x, seat * 0.35f, b - thick}, thick * 0.5f, 8, kWood);
            bar({-a + thick, seat * 0.35f, 0}, {a - thick, seat * 0.35f, 0}, thick * 0.5f, 9, kWood);
        }
        if (odds(kFourthSeed, 2, 0.3f)) {
            for (const float x : {-a + thick, a - thick}) {
                tube({post(x, 0.45f), {x, mix(seat, back, 0.47f), 0}, {x, mix(seat, back, 0.43f), b * 0.75f}, {x, mix(seat, back, 0.36f), b * 0.85f}}, {thick * 0.7f, thick * 0.8f, thick * 0.9f, thick * 0.7f}, 14, 10, kWood);
                bar({x, seat, b * 0.6f}, {x, mix(seat, back, 0.43f), b * 0.6f}, thick * 0.6f, 11, kWood);
            }
        }
    }

    void armchair(float high, float heavy, int style) {
        const int seats = odds(kFirstSeed, 1, 0.5f) ? 1 : 2 + pick(kFirstSeed, 2, 2);
        const float each = roll(kFirstSeed, 3, 0.62f, 0.78f), arm = roll(kFirstSeed, 4, 0.14f, 0.3f) * heavy, a = each * seats * 0.5f + arm, b = roll(kFirstSeed, 5, 0.58f, 0.75f), foot = high * roll(kFirstSeed, 6, 0.1f, 0.34f);
        const float seat = foot + 0.34f * high, back = seat + high * roll(kFirstSeed, 7, 0.75f, 1.2f), armTop = seat + high * roll(kFirstSeed, 8, 0.28f, 0.48f);
        legs(a, b, foot + 0.03f, 0.05f, style, 2);
        soft({-a + 0.05f, foot, -b + 0.03f}, {a - 0.05f, seat, b}, 0.05f, 1, kCloth);
        const bool rolled = odds(kThirdSeed, 1, 0.5f);
        for (const float x : {-1.0f, 1.0f}) {
            soft({x > 0 ? a - arm : -a, foot + 0.02f, -b}, {x > 0 ? a : -a + arm, armTop, b + 0.02f}, arm * (rolled ? 0.2f : 0.45f), 3, kCloth);
            if (rolled) bar({x * (a - arm * 0.42f), armTop, -b}, {x * (a - arm * 0.42f), armTop, b + 0.05f}, arm * 0.68f, 4, kCloth, 1, 28);
        }
        const float crown = odds(kThirdSeed, 2, 0.5f) ? roll(kThirdSeed, 3, 0.1f, 0.3f) : 0.0f;
        const int tufts = odds(kThirdSeed, 4, 0.5f) ? 3 : 0;
        // The back, all in one piece, with buttons pulled in on some.
        for (const float face : {1.0f, -1.0f}) {
            patch([&](float s, float t) {
                const float u = (2 * s - 1) * face, top = back + crown * std::cos(u * kPi * 0.5f) * 1.0f;
                const float edge = std::pow(std::max(0.0f, (1 - std::pow(std::fabs(u), 10.0f)) * (1 - std::pow(t, 12.0f))), 0.4f);
                float fat = 0.13f * edge;
                if (tufts > 0 && face > 0) fat *= 0.7f + 0.55f * std::pow(std::cos(u * a * 5.0f + t * 9.0f) * std::cos(u * a * 5.0f - t * 9.0f), 2.0f);
                return Vec3{u * (a - arm * 0.3f) * (1 - 0.03f * t), mix(foot + 0.05f, top, t), -b + 0.1f - 0.16f * t + face * fat};
            }, tufts > 0 ? 70 : 36, 34, 5, kCloth);
        }
        for (int i = 0; i < seats; ++i) {
            const float x = -a + arm + each * i;
            paint = i;
            cushion({x + 0.005f, seat - 0.06f, -b + 0.18f}, {x + each - 0.005f, seat + 0.17f, b + 0.05f}, 0.7f, 6, 0);
        }
        paint = 0;
        if (odds(kFourthSeed, 1, 0.5f)) {
            const float x = (a - arm) * (odds(kFourthSeed, 2, 0.5f) ? 0.5f : -0.5f);
            at(standing({x, seat + 0.42f, -b + 0.36f}, {0.25f, 0.35f, 1}, 0.3f), [&] { cushion({-0.24f, -0.1f, -0.24f}, {0.24f, 0.1f, 0.24f}, 0.3f, 8, 0.12f); });
        }
    }

    void table(float high, float heavy, int style) {
        const bool round = odds(kFirstSeed, 1, 0.45f);
        const float h = 1.5f * high * (odds(kFirstSeed, 2, 0.25f) ? 0.6f : 1.0f), a = roll(kFirstSeed, 3, 0.9f, 1.7f), b = roll(kFirstSeed, 4, 0.6f, 0.95f), thick = 0.07f * heavy;
        if (round) lathe({{0, h - 0.09f, 0}, {a * 0.6f, h - 0.09f, 0}, {a * 0.76f, h - 0.07f, 0}, {a * 0.8f, h - 0.03f, 0}, {a * 0.78f, h, 0}, {0, h, 0}}, 72, 1, kWood);
        else {
            const int planks = odds(kThirdSeed, 1, 0.5f) ? 4 + pick(kThirdSeed, 2, 3) : 1;
            for (int i = 0; i < planks; ++i) soft({-a, h - 0.08f, mix(-b, b, static_cast<float>(i) / planks) + 0.004f}, {a, h, mix(-b, b, (i + 1.0f) / planks) - 0.004f}, 0.02f, 1 + i % 2 * 8, kWood);
        }
        const int base = round ? pick(kSecondSeed, 3, 2) : 1 + pick(kSecondSeed, 3, 2);
        if (base == 0) {
            lathe({{0.16f * heavy, 0.12f, 0}, {0.1f * heavy, h * 0.25f, 0}, {0.19f * heavy, h * 0.42f, 0}, {0.08f * heavy, h * 0.62f, 0}, {0.1f * heavy, h * 0.8f, 0}, {0.3f, h - 0.09f, 0}}, 36, 2, kWood);
            for (int i = 0, n = 3 + pick(kSecondSeed, 4, 2); i < n; ++i) {
                const float turn = 2 * kPi * i / n + 0.3f;
                const Vec3 out{std::sin(turn), 0, std::cos(turn)};
                tube({out * 0.05f + Vec3{0, h * 0.3f, 0}, out * (a * 0.2f) + Vec3{0, h * 0.28f, 0}, out * (a * 0.38f) + Vec3{0, h * 0.14f, 0}, out * (a * 0.52f) + Vec3{0, 0.05f, 0}, out * (a * 0.62f) + Vec3{0, 0.05f, 0}}, {thick, thick, thick * 0.9f, thick * 0.8f, thick * 0.4f}, 14, 3, kWood);
            }
        } else if (base == 1) {
            const float w = round ? a * 0.56f : a * 0.92f, d = round ? a * 0.56f : b * 0.9f;
            legs(w, d, h - 0.08f, thick, style, 2);
            for (const float side : {-1.0f, 1.0f}) {
                if (round) break;
                box({-w + thick, h - 0.26f, side * (d - thick) - 0.02f}, {w - thick, h - 0.08f, side * (d - thick) + 0.02f}, 3, kWood);
                box({side * (w - thick) - 0.02f, h - 0.26f, -d + thick}, {side * (w - thick) + 0.02f, h - 0.08f, d - thick}, 4, kWood);
            }
            if (!round && odds(kFourthSeed, 1, 0.5f)) {
                box({-0.28f, h - 0.24f, d - thick + 0.02f}, {0.28f, h - 0.1f, d - thick + 0.05f}, 5, kWood);
                orb({0, h - 0.17f, d - thick + 0.075f}, 0.03f, 6, kMetal, 12);
            }
        } else {
            for (const float side : {-1.0f, 1.0f}) {
                const float x = side * a * 0.72f;
                for (const float hand : {1.0f, -1.0f}) bar({x + 0.02f * hand, 0, hand * b * 0.85f}, {x + 0.02f * hand, h - 0.08f, -hand * b * 0.6f}, thick, 2 + (hand > 0), kWood, 1, 4);
            }
            bar({-a * 0.72f, h * 0.55f, 0}, {a * 0.72f, h * 0.55f, 0}, thick * 0.8f, 4, kWood, 1, 4);
        }
        if (odds(kFourthSeed, 2, 0.35f)) {
            // Something left on it.
            id = 7;
            const int what = pick(kFourthSeed, 3, 3);
            at(turnedBy({round ? 0.1f : a * 0.4f, h, 0}, roll(kFourthSeed, 4) * 6), [&] {
                if (what == 0) vase(0.55f, 20);
                else if (what == 1) books(0.38f, 40);
                else bowl(0.32f, 20);
            });
            id = 0;
        }
    }

    void shelf(float high, float heavy) {
        const float a = roll(kFirstSeed, 1, 0.5f, 1.15f), h = high * roll(kFirstSeed, 2, 1.7f, 2.9f), b = 0.26f, wood = 0.035f * heavy;
        const int rows = std::max(2, static_cast<int>(h / roll(kFirstSeed, 3, 0.45f, 0.6f)));
        for (const float x : {-a, a}) box({x - wood, 0, -b}, {x + wood, h, b}, 1, kWood);
        box({-a + wood, 0.05f, -b}, {a - wood, h, -b + 0.02f}, 2, kWood + 0.08f);
        soft({-a - wood * 2.4f, h, -b}, {a + wood * 2.4f, h + wood * 2, b + wood * 1.5f}, wood * 0.5f, 3, kWood);
        for (int r = 0; r < rows; ++r) {
            const float y = mix(0.1f, h, static_cast<float>(r) / rows), room = (h - 0.1f) / rows - wood * 2;
            box({-a + wood, y - wood, -b + 0.02f}, {a - wood, y + wood, b * 0.97f}, 4, kWood);
            float x = -a + wood + 0.02f;
            id = r + 1;
            for (int k = 0; k < 40 && x < a - wood - 0.06f; ++k) {
                const float luck = roll(kThirdSeed, k);
                if (luck < 0.1f) {
                    x += roll(kThirdSeed, 50 + k, 0.08f, 0.35f);
                } else if (luck < 0.17f && a - wood - x > 0.34f) {
                    const int what = pick(kFourthSeed, k, 3);
                    at(turnedBy({x + 0.17f, y + wood, 0}, k), [&] {
                        if (what == 0) vase(room * 0.7f, 200 + k * 20);
                        else if (what == 1) orb({0, 0.11f, 0}, 0.11f, 8, 0.05f);
                        else candle(room * 0.45f, 200 + k * 20);
                    });
                    x += 0.34f;
                } else {
                    const float thick = roll(kThirdSeed, 100 + k, 0.04f, 0.1f), tallness = std::min(room * 0.94f, room * roll(kThirdSeed, 150 + k, 0.6f, 0.92f)), deep = b * roll(kThirdSeed, 200 + k, 1.2f, 1.6f);
                    const float lean = roll(kThirdSeed, 250 + k) < 0.12f ? 0.16f : 0.0f;
                    if (x + thick + lean * tallness > a - wood) break;
                    paint = k % 15;
                    // A book standing up: its back faces you.
                    at({{x + thick * 0.5f, y + wood, b * 0.8f}, normalize(Vec3{0, 0, -1}), normalize(Vec3{1, -lean, 0}), normalize(Vec3{lean, 1, 0})}, [&] {
                        at({{deep * 0.5f, -thick * 0.5f, tallness * 0.5f}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { book({deep, thick, tallness}, 5, 0.03f * (k % 6), true); });
                    });
                    paint = 0;
                    x += thick + 0.004f + lean * tallness;
                }
            }
        }
        id = 0;
    }

    void bed(float high, float heavy, int style) {
        const float a = roll(kFirstSeed, 1, 0.75f, 1.25f), b = 1.45f, foot = 0.32f * high, top = foot + 0.3f, wood = 0.06f * heavy, head = top + high * roll(kFirstSeed, 2, 0.45f, 1.1f), end = odds(kFirstSeed, 3, 0.5f) ? top + 0.25f * high : foot + 0.16f;
        const bool canopy = odds(kFourthSeed, 1, 0.25f);
        legs(a + wood, b + wood, foot, wood, style, 2);
        soft({-a, foot - 0.02f, -b}, {a, foot + 0.12f, b}, 0.02f, 1, kWood);
        const float arch = odds(kSecondSeed, 5, 0.5f) ? 0.3f : 0.0f;
        for (const float z : {-1.0f, 1.0f}) {
            const float h = z < 0 ? head : end, y0 = foot - 0.05f, front = z * (b + wood);
            for (const float face : {1.0f, -1.0f}) {
                patch([&](float s, float t) { const float u = (2 * s - 1) * face; return Vec3{u * a, mix(y0, h + arch * (z < 0 ? 1 : 0.4f) * std::cos(u * kPi * 0.5f), t), front + face * wood * 0.5f}; }, 24, 6, 3, kWood);
            }
            patch([&](float s, float t) { const float u = 2 * s - 1; return Vec3{u * a, h + arch * (z < 0 ? 1 : 0.4f) * std::cos(u * kPi * 0.5f), front + (0.5f - t) * wood}; }, 24, 1, 3, kWood);
            for (const float x : {-1.0f, 1.0f}) {
                const float up = canopy ? 2.5f * high : h + 0.08f;
                bar({x * (a + wood * 0.5f), 0, front}, {x * (a + wood * 0.5f), up, front}, wood * 0.8f, 2, kWood, 1, 16);
                orb({x * (a + wood * 0.5f), up + wood * 0.7f, front}, wood * 1.05f, 2, kWood, 16);
            }
            if (canopy) bar({-a, 2.45f * high, front}, {a, 2.45f * high, front}, wood * 0.5f, 5, kWood);
        }
        if (canopy) for (const float x : {-1.0f, 1.0f}) bar({x * (a + wood * 0.5f), 2.45f * high, -b}, {x * (a + wood * 0.5f), 2.45f * high, b}, wood * 0.5f, 5, kWood);
        cushion({-a * 0.99f, foot + 0.06f, -b}, {a * 0.99f, top + 0.06f, b}, 0.2f, 6, kPage);
        const int pillows = a > 0.95f ? 2 : 1;
        for (int i = 0; i < pillows; ++i) {
            const float x = pillows == 1 ? 0 : (i ? 0.48f : -0.48f) * a;
            at(standing({x, top + 0.17f, -b + 0.38f}, {0.05f, 1, 0.35f}, (roll(kThirdSeed, 10 + i) - 0.5f) * 0.3f), [&] { cushion({-a * (pillows == 1 ? 0.6f : 0.43f), -0.14f, -0.27f}, {a * (pillows == 1 ? 0.6f : 0.43f), 0.14f, 0.27f}, 0.6f, 7, kPage); });
        }
        // A blanket, wrinkled, that hangs over the sides.
        const uint32_t seed = seedOf(kThirdSeed, 1);
        const float from = -b + roll(kThirdSeed, 2, 0.75f, 1.3f), drop = roll(kThirdSeed, 3, 0.22f, 0.42f), messy = 0.5f + M() + F() * 0.5f;
        patch([&](float s, float t) {
            const float u = (2 * s - 1) * (a + drop + 0.05f), z = mix(from + 0.16f * messy * noise3({u * 1.6f, 1, 0}, seed + 4), b + 0.02f, t), side = u < 0 ? -1.0f : 1.0f, off = std::fabs(u) - a;
            const float fold = noise3({u * 2.2f, z * 1.5f, 0}, seed) + 0.6f * noise3({u * 4.5f + z, z * 2.5f, 4}, seed + 1), ridge = 0.5f + 0.5f * std::cos(fold * 3.2f);
            const float lip = 0.05f * ease(0.08f, 0, t);
            const float y = top + 0.18f + lip + 0.045f * messy * ridge;
            if (off <= 0) return Vec3{u, y, z};
            return Vec3{side * (a + 0.06f + 0.05f * messy * std::max(0.0f, fold) + lip * 0.5f) * (1 - 0.0f), y - off * 1.05f, z};
        }, 64, 54, 8, kCloth + 0.03f);
    }

    void lamp(float high, float heavy) {
        const int shape = pick(kFirstSeed, 1, 3);
        const float h = high * (shape == 0 ? 2.6f : 1.5f), foot = roll(kFirstSeed, 2, 0.3f, 0.44f), thick = 0.03f * heavy;
        const float wide = roll(kThirdSeed, 1, 0.34f, 0.6f), top = wide * roll(kThirdSeed, 2, 0.35f, 1.0f), deep = roll(kThirdSeed, 3, 0.35f, 0.62f), pleats = odds(kThirdSeed, 4, 0.4f) ? 0.03f : 0.0f;
        const auto shade = [&] {
            spun([&](float s, float t) { return Vec3{mix(wide, top, std::pow(t, 0.85f)) * (1 + pleats * std::sin(s * 2 * kPi * 32)), deep * t, 0}; }, pleats > 0 ? 160 : 48, 10, 3, kPage);
            for (const float t : {0.0f, 1.0f}) spun([&](float s, float u) { const float a = u * 2 * kPi; (void)s; return Vec3{(t > 0 ? top : wide) + std::cos(a) * 0.012f, deep * t + std::sin(a) * 0.012f, 0}; }, 48, 8, 4, 0.15f);
            orb({0, deep * 0.45f, 0}, 0.09f, 5, kPage, 18);
        };
        if (shape == 2) {
            // A desk lamp with arms and a bell.
            lathe({{foot, 0, 0}, {foot, 0.05f, 0}, {foot * 0.9f, 0.08f, 0}, {0, 0.08f, 0}}, 48, 1, kMetal);
            const float first = roll(kFirstSeed, 3, -0.5f, -0.15f), second = roll(kFirstSeed, 4, 0.5f, 1.15f), size = h * 0.48f;
            const Vec3 knee{std::sin(first) * size, 0.08f + std::cos(first) * size, 0}, tip = knee + Vec3{std::sin(second) * size, std::cos(second) * size, 0};
            for (const float z : {-0.035f, 0.035f}) bar({0, 0.08f, z}, {knee.x, knee.y, z}, thick * 0.6f, 2, kMetal), bar({knee.x, knee.y, z}, {tip.x, tip.y, z}, thick * 0.6f, 2, kMetal);
            for (const Vec3& joint : {Vec3{0, 0.08f, 0}, knee, tip}) bar(joint - Vec3{0, 0, 0.07f}, joint + Vec3{0, 0, 0.07f}, thick * 1.5f, 6, kDark, 1, 18);
            at(standing(tip, {-0.55f, 1, 0}), [&] {
                lathe({{0, 0.14f, 0}, {0.08f, 0.13f, 0}, {0.1f, 0, 0}, {0.14f, -0.08f, 0}, {0.27f, -0.2f, 0}, {0.3f, -0.34f, 0}}, 44, 3, kMetal);
                orb({0, -0.24f, 0}, 0.1f, 5, kPage, 18);
            });
            return;
        }
        if (shape == 0) {
            if (odds(kSecondSeed, 5, 0.5f)) {
                for (int i = 0; i < 3; ++i) { const float a = i * 2 * kPi / 3; bar({std::sin(a) * 0.5f, 0, std::cos(a) * 0.5f}, {0, h * 0.82f, 0}, thick * 1.1f, 2, kWood); }
            } else {
                lathe({{foot, 0, 0}, {foot, 0.04f, 0}, {foot * 0.5f, 0.09f, 0}, {thick * 1.2f, 0.16f, 0}, {thick, h * 0.4f, 0}, {thick * 2.2f, h * 0.46f, 0}, {thick, h * 0.52f, 0}, {thick, h * 0.88f, 0}}, 44, 2, kMetal);
            }
        } else {
            const float belly2 = roll(kSecondSeed, 6, 0.14f, 0.36f), at2 = roll(kSecondSeed, 7, 0.25f, 0.7f);
            lathe({{foot * 0.6f, 0, 0}, {foot * 0.62f, 0.05f, 0}, {foot * 0.3f, 0.09f, 0}, {belly2, h * 0.62f * at2, 0}, {mix(0.05f, belly2, 0.5f), h * 0.62f * mix(at2, 1, 0.6f), 0}, {0.05f, h * 0.62f, 0}, {0.03f, h * 0.8f, 0}}, 44, 2, 0.04f);
        }
        at({{0, h * 0.78f, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, shade);
    }

    void stool(float high, float heavy, int style) {
        // A stool, or a bench when it's wide.
        const bool bench = odds(kFirstSeed, 1, 0.4f);
        const float h = high * (bench ? 0.95f : roll(kFirstSeed, 2, 0.8f, 1.75f)), a = bench ? roll(kFirstSeed, 3, 1.0f, 1.6f) : roll(kFirstSeed, 4, 0.3f, 0.44f), thick = 0.05f * heavy;
        if (bench) {
            legs(a * 0.94f, 0.3f, h, thick, style, 2);
            soft({-a, h, -0.32f}, {a, h + 0.08f, 0.32f}, 0.03f, 1, kWood);
            if (odds(kThirdSeed, 1, 0.5f)) cushion({-a * 0.97f, h + 0.04f, -0.3f}, {a * 0.97f, h + 0.22f, 0.3f}, 0.4f, 3, kCloth);
            return;
        }
        const int count = 3 + pick(kSecondSeed, 3, 2);
        const float spread = roll(kSecondSeed, 4, 1.0f, 1.35f);
        for (int i = 0; i < count; ++i) {
            const float turn = 2 * kPi * (i + 0.5f) / count;
            const Vec3 out{std::sin(turn), 0, std::cos(turn)}, next{std::sin(turn + 2 * kPi / count), 0, std::cos(turn + 2 * kPi / count)};
            bar(out * (a * spread), out * (a * 0.68f) + Vec3{0, h, 0}, thick * 0.75f, 2, kWood, 1.25f, 16);
            const float t = 0.3f + 0.12f * (i & 1), reach = a * mix(spread, 0.68f, t);
            bar(out * reach + Vec3{0, h * t, 0}, next * reach + Vec3{0, h * t, 0}, thick * 0.45f, 3, kWood);
        }
        lathe({{0, h, 0}, {a * 0.9f, h, 0}, {a, h + 0.04f, 0}, {a * 0.96f, h + 0.09f, 0}, {a * 0.5f, h + 0.075f, 0}, {0, h + 0.065f, 0}}, 56, 1, kWood);
        if (odds(kThirdSeed, 1, 0.4f)) lathe({{a * 0.94f, h + 0.07f, 0}, {a * 1.03f, h + 0.13f, 0}, {a * 0.85f, h + 0.21f, 0}, {0, h + 0.2f, 0}}, 56, 4, kCloth);
    }

    // --- Props -----------------------------------------------------------------------------------

    void buildProp() {
        const int kind = type(8);
        const float high = mix(0.8f, 1.3f, plan.height);
        const float tip = M() * 0.7f * (odds(kFirstSeed, 70, 0.5f) ? 1.0f : -1.0f);
        cell = 0.4f;
        at(standing({}, {tip, 1, 0}), [&] {
            if (kind == 1) sword(high);
            else if (kind == 2) shield(high);
            else if (kind == 3) axe(high);
            else if (kind == 4) chest(high);
            else if (kind == 5) barrel(high);
            else if (kind == 6) lantern(high);
            else if (kind == 7) potion(high);
            else crown(high);
        });
    }

    void grip(float low, float high, float thick, int part) {
        // Leather wound around a handle.
        spun([&](float s, float t) {
            const float wind = std::fabs(std::sin((t * (high - low) / (thick * 1.5f) + s) * kPi));
            return Vec3{thick * (0.9f + 0.16f * std::sqrt(wind)) * (1 + 0.12f * std::sin(t * kPi)), mix(low, high, t), 0};
        }, 24, fine ? 90 : 40, part, kDark);
    }
    void sword(float high) {
        const float size = mix(2.6f, 4.6f, plan.height) * roll(kFirstSeed, 1, 0.85f, 1.15f), wide = roll(kFirstSeed, 2, 0.1f, 0.24f) * (1 + 1.3f * F()), thick = 0.045f, hilt = roll(kSecondSeed, 1, 0.55f, 1.1f);
        const float curve = odds(kFirstSeed, 3, 0.35f) ? roll(kFirstSeed, 4, 0.15f, 0.55f) : 0.0f, leafy = odds(kFirstSeed, 5, 0.3f) ? 0.35f : 0.0f, waves = odds(kFirstSeed, 6, 0.12f + 0.25f * F()) ? 0.18f : 0.0f, point = roll(kFirstSeed, 7, 0.08f, 0.32f);
        (void)high;
        const float groove = odds(kThirdSeed, 1, 0.55f) ? roll(kThirdSeed, 2, 0.5f, 0.8f) : 0.0f;
        for (const float face : {1.0f, -1.0f}) {
            patch([&](float s, float t) {
                const float a = (2 * s - 1) * face, tipped = curve > 0 ? std::pow(std::min(1.0f, (1 - t) / point), 0.5f) : std::min(1.0f, (1 - t) / point);
                float half = wide * tipped * (1 + leafy * std::sin(t * kPi * 1.5f - 0.9f)) * (1 - 0.18f * t);
                const float wave = waves * wide * std::sin(t * 9 * kPi) * (1 - t * 0.5f);
                float fat = thick * (1 - std::pow(std::fabs(a), 1.5f)) * tipped;
                if (groove > t && std::fabs(a) < 0.3f) fat -= thick * 0.4f * (1 - a * a / 0.09f) * ease(groove, groove - 0.08f, t);
                return Vec3{a * half + wave + curve * size * 0.3f * t * t, size * t, face * fat};
            }, 14, fine ? 90 : 40, 2 + (face > 0), face > 0 ? kMetal : kMetal + 0.04f);
        }
        // The guard: straight, drooped, raised, or a round plate.
        const int guard = pick(kSecondSeed, 2, 4);
        const float reach = wide + roll(kSecondSeed, 3, 0.2f, 0.55f) * (1 + 0.6f * F());
        if (guard == 3) lathe({{0, -0.05f, 0}, {reach * 0.5f, -0.05f, 0}, {reach * 0.62f, -0.01f, 0}, {reach * 0.5f, 0.03f, 0}, {0, 0.03f, 0}}, 44, 4, 0.12f);
        else {
            Points path;
            std::vector<float> radii;
            const float bend = guard == 0 ? 0 : guard == 1 ? 0.3f : -0.3f;
            for (int i = 0; i <= 20; ++i) {
                const float a = i / 10.0f - 1;
                path.push_back({a * reach, bend * reach * a * a - 0.02f, 0});
                radii.push_back(0.055f + 0.03f * std::pow(std::fabs(a), 6.0f) + 0.02f * (1 - std::fabs(a)));
            }
            tube(path, radii, 16, 4, 0.12f);
            for (const float side : {-1.0f, 1.0f}) orb({side * reach, bend * reach - 0.02f, 0}, 0.085f, 5, 0.12f, 18);
        }
        grip(-hilt, -0.04f, 0.055f, 6);
        const int end = pick(kSecondSeed, 4, 3);
        if (end == 0) orb({0, -hilt - 0.07f, 0}, 0.11f, 7, 0.12f);
        else if (end == 1) bar({0, -hilt - 0.09f, -0.04f}, {0, -hilt - 0.09f, 0.04f}, 0.13f, 7, 0.12f, 1, 36);
        else lathe({{0, -hilt - 0.24f, 0}, {0.06f, -hilt - 0.17f, 0}, {0.1f, -hilt - 0.06f, 0}, {0.05f, -hilt, 0}}, 8, 7, 0.12f);
        if (F() > 0.25f && odds(kFourthSeed, 1, 0.7f)) at({{0, -0.01f, 0.07f}, {1, 0, 0}, {0, 0, 1}, {0, -1, 0}}, [&] { lathe({{0.075f, -0.02f, 0}, {0.07f, 0.02f, 0}, {0.03f, 0.05f, 0}, {0, 0.05f, 0}}, 6, 8, 0.28f); });
    }

    void shield(float high) {
        const int shape = pick(kFirstSeed, 1, 4);
        const float size = 1.5f * high, dome = roll(kFirstSeed, 2, 0.16f, 0.42f) * (1 + F());
        // Its edge, as a reach for each way from the middle.
        const auto rim = [&](float turn) {
            const float x = std::sin(turn), y = std::cos(turn);
            if (shape == 0) return Vec3{x, y, 0};
            if (shape == 1) { const float d = y > 0 ? 1 - 0.0f : 1.0f; return Vec3{x * 0.8f * (y < 0 ? std::pow(std::fabs(1 + y * 0.98f), 0.45f) : 1.0f), (y > 0 ? 0.62f * std::pow(y, 0.35f) : y * 1.3f) * d, 0}; }
            if (shape == 2) { const float k = std::pow(std::max(1e-9f, std::pow(std::fabs(x), 8.0f) + std::pow(std::fabs(y), 8.0f)), -0.125f); return Vec3{x * k * 0.7f, y * k * 1.15f, 0}; }
            return Vec3{x * 0.78f * (1 - 0.35f * std::pow(std::max(0.0f, -y), 2.0f)), y * (y > 0 ? 0.9f : 1.35f) + 0.12f * std::fabs(x) * (y > 0), 0};
        };
        const auto face = [&](float turn, float out, float lift) {
            const Vec3 edge = rim(turn) * size * out;
            const float bulge = shape == 2 ? 1 - std::pow(edge.x / (size * 0.72f), 2.0f) : 1 - out * out;
            return Vec3{edge.x, edge.y + size * 1.25f, dome * size * bulge + lift};
        };
        const int pattern = pick(kThirdSeed, 1, 5), rays = 2 * (2 + pick(kThirdSeed, 2, 4));
        const auto raised = [&](float turn, float out) {
            const Vec3 p = rim(turn) * out;
            if (pattern == 0) return ease(0.13f, 0.1f, std::min(std::fabs(p.x), std::fabs(p.y)));
            if (pattern == 1) return ease(-0.15f, 0.15f, std::sin(turn * rays * 0.5f) * (out > 0.25f ? 1.0f : -1.0f));
            if (pattern == 2) return ease(0.17f, 0.14f, std::fabs(p.x - p.y) * 0.7f);
            if (pattern == 3) return ease(0.16f, 0.12f, std::fabs(p.y - 0.1f + std::fabs(p.x) * 0.7f - 0.15f));
            return ease(0.06f, 0.03f, std::fabs(out - 0.6f));
        };
        patch([&](float s, float t) { const float out = 0.93f * (1 - t); return face(s * 2 * kPi, out, 0.035f * raised(s * 2 * kPi, out)); }, fine ? 150 : 60, fine ? 56 : 24, 2, 0.03f);
        patch([&](float s, float t) { return face(-s * 2 * kPi, 1 - t, -0.07f); }, 64, 16, 3, kWood);
        patch([&](float s, float t) {
            const float a = t * 2 * kPi;
            return face(s * 2 * kPi, 0.965f + 0.05f * std::cos(a), -0.02f + 0.055f * std::sin(a));
        }, 120, 12, 4, 0.14f);
        const float boss = roll(kFourthSeed, 1, 0.12f, 0.26f) * size;
        at({face(0, 0, 0), {1, 0, 0}, {0, 0, 1}, {0, -1, 0}}, [&] {
            const float spike = odds(kFourthSeed, 2, 0.3f + 0.4f * F()) ? boss * 1.9f : boss * 0.75f;
            lathe({{boss * 1.25f, -0.05f, 0}, {boss * 1.2f, 0.04f, 0}, {boss * 0.9f, 0.07f, 0}, {boss * 0.5f, spike * 0.55f, 0}, {0, spike, 0}}, 40, 5, 0.1f);
        });
        const int rivets = 8 + 4 * pick(kFourthSeed, 3, 4);
        for (int i = 0; i < rivets; ++i) orb(face((i + 0.5f) * 2 * kPi / rivets, 0.965f, 0.04f), 0.035f * size, 6, kMetal, 12);
    }

    void axe(float high) {
        const float size = 3.2f * high, thick = 0.07f;
        const int head = pick(kFirstSeed, 1, 4);
        const float bow = roll(kSecondSeed, 1, 0.0f, 0.18f);
        Points path;
        std::vector<float> radii;
        for (int i = 0; i <= 16; ++i) {
            const float t = i / 16.0f;
            path.push_back({bow * std::sin(t * kPi * 1.3f), size * t, 0});
            radii.push_back(thick * (1 + 0.45f * std::exp(-t * 14)));
        }
        tube(path, radii, 18, 2, kWood, 0.06f);
        orb(path.back(), thick, 2, kWood, 14);
        at({{path[2].x, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { grip(size * 0.06f, size * 0.3f, thick * 1.05f, 3); });
        const Vec3 eye{path[14].x, size * 0.88f, 0};
        const float big = roll(kThirdSeed, 1, 0.55f, 0.9f) * (1 + F());
        const auto blade = [&](float hand, float reach, float up, float down) {
            // From the eye it widens into a curved edge.
            for (const float face : {1.0f, -1.0f}) {
                patch([&](float s, float t) {
                    const float u = face * hand > 0 ? s : 1 - s, edge = u * u;
                    const float v = face * hand > 0 ? t : t;
                    const float y = mix(mix(-0.17f, -down, edge * u), mix(0.17f, up, edge * u), v), bulge = std::sin(v * kPi) * 0.2f * reach * u * u;
                    return eye + Vec3{hand * (0.04f + (reach - 0.2f * reach) * u + bulge), y, face * 0.1f * (1 - u) * (0.5f + 0.5f * std::sin(v * kPi)) * 1.0f};
                }, 24, 24, 4 + (face > 0), face > 0 ? kMetal : kMetal + 0.05f);
            }
        };
        if (head == 0) {
            blade(1, big, big * 0.45f, big * 0.85f);
            soft(eye + Vec3{-0.24f, -0.15f, -0.1f}, eye + Vec3{0.1f, 0.15f, 0.1f}, 0.03f, 6, kMetal);
        } else if (head == 1) {
            blade(1, big, big * 0.8f, big * 0.8f);
            blade(-1, big, big * 0.8f, big * 0.8f);
            bar(eye - Vec3{0, 0.2f, 0}, eye + Vec3{0, 0.2f, 0}, 0.13f, 6, kMetal, 1, 24);
            lathe({{0, 0, 0}, {0, 0, 0}}, 3, 6, kMetal);
            bar(path.back(), path.back() + Vec3{0, 0.4f * big, 0}, 0.06f, 7, kMetal, 0.05f);
        } else if (head == 2) {
            // A hammer.
            const float w = big * 0.75f, h = big * 0.34f;
            soft(eye + Vec3{-w * 0.72f, -h * 0.8f, -h * 0.8f}, eye + Vec3{w * 0.72f, h * 0.8f, h * 0.8f}, 0.05f, 4, kMetal);
            for (const float side : {-1.0f, 1.0f}) soft(eye + Vec3{side > 0 ? w * 0.7f : -w, -h, -h}, eye + Vec3{side > 0 ? w : -w * 0.7f, h, h}, 0.06f, 5, kMetal + 0.05f);
            if (odds(kFourthSeed, 1, 0.5f)) bar(eye + Vec3{0, h * 0.8f, 0}, eye + Vec3{0, h * 0.8f + 0.35f, 0}, 0.08f, 6, kMetal, 0.05f);
        } else {
            // A mace, with spikes or ridges.
            const float r = big * 0.42f;
            const Vec3 top = path.back();
            orb(top, r, 4, kMetal, 30);
            const bool spikes = odds(kFourthSeed, 1, 0.6f);
            const int n = spikes ? 22 : 8;
            for (int i = 0; i < n; ++i) {
                if (spikes) {
                    const float up = 1 - 1.75f * (i + 0.5f) / n, side = std::sqrt(1 - up * up), turn = i * kGolden;
                    const Vec3 way{side * std::sin(turn), up, side * std::cos(turn)};
                    bar(top + way * (r * 0.9f), top + way * (r * 1.55f), r * 0.17f, 5, kMetal, 0.03f, 10);
                } else {
                    const float turn = i * 2 * kPi / n;
                    const Vec3 out{std::sin(turn), 0, std::cos(turn)}, side{out.z, 0, -out.x};
                    for (const float face : {1.0f, -1.0f}) {
                        patch([&](float s, float t) { const float v = face > 0 ? s : 1 - s; return top + Vec3{0, r * 1.5f * (2 * t - 1), 0} + out * (r * (0.7f + v * (0.95f * std::pow(std::max(0.0f, std::sin(t * kPi)), 0.6f)))) + side * (face * 0.05f * (1 - v)); }, 5, 12, 5, kMetal);
                    }
                }
            }
        }
        for (const float t : {0.36f, 0.72f}) at({{bow * std::sin(t * kPi * 1.3f), 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { spun([&](float, float u) { const float a = u * 2 * kPi; return Vec3{thick * 1.15f + 0.02f * std::cos(a), size * t + 0.05f * std::sin(a), 0}; }, 24, 8, 8, kMetal); });
    }

    void chest(float high) {
        const float a = roll(kFirstSeed, 1, 0.95f, 1.35f), b = roll(kFirstSeed, 2, 0.58f, 0.78f), h = high * roll(kFirstSeed, 3, 0.65f, 0.95f), arch = b * roll(kFirstSeed, 4, 0.35f, 1.0f);
        const float open = odds(kThirdSeed, 1, 0.55f) ? roll(kThirdSeed, 2, 0.7f, 1.6f) : 0.0f, wall = 0.07f;
        const int planks = 3 + pick(kSecondSeed, 1, 2), straps = 2 + pick(kSecondSeed, 2, 2);
        for (int i = 0; i < planks; ++i) {
            const float y0 = h * i / planks + 0.005f, y1 = h * (i + 1) / planks - 0.005f;
            for (const float z : {-1.0f, 1.0f}) soft({-a, y0, z > 0 ? b - wall : -b}, {a, y1, z > 0 ? b : -b + wall}, 0.018f, 2 + i % 2, kWood);
            for (const float x : {-1.0f, 1.0f}) soft({x > 0 ? a - wall : -a, y0, -b + wall}, {x > 0 ? a : -a + wall, y1, b - wall}, 0.018f, 2 + i % 2, kWood);
        }
        box({-a + wall, 0.02f, -b + wall}, {a - wall, 0.06f, b - wall}, 4, kWood + 0.1f);
        const auto strap = [&](float x, float wide) {
            box({x - wide, 0, b}, {x + wide, h, b + 0.025f}, 5, kMetal + 0.1f);
            box({x - wide, 0, -b - 0.025f}, {x + wide, h, -b}, 5, kMetal + 0.1f);
            for (int k = 0; k < 3; ++k) orb({x, h * (0.2f + 0.3f * k), b + 0.03f}, 0.028f, 6, kMetal, 10);
        };
        const auto where = [&](int i) { return mix(-a * 0.88f, a * 0.88f, straps == 1 ? 0.5f : static_cast<float>(i) / (straps - 1)); };
        for (int i = 0; i < straps; ++i) strap(where(i), 0.065f);
        // The lid turns about its back edge.
        const float c = std::cos(open), s0 = std::sin(open);
        at({{0, h + 0.01f, -b}, {1, 0, 0}, {0, c, -s0}, {0, s0, c}}, [&] {
            const auto bow = [&](float t, float grow) { const float turn = t * kPi; return Vec3{0, std::sin(turn) * (arch + grow) + 0.1f, b - std::cos(turn) * (b + grow)}; };
            const int slats = 6;
            for (int i = 0; i < slats; ++i) {
                patch([&](float s, float t) {
                    const float in = 0.012f * std::pow(std::fabs(2 * t - 1), 8.0f);
                    const Vec3 p = bow(1 - (i + t) / slats, -in);
                    return Vec3{mix(-a, a, s), p.y, p.z};
                }, 8, 8, 7 + i % 2, kWood);
            }
            patch([&](float s, float t) { const Vec3 p = bow(t, -wall); return Vec3{mix(-a, a, s), p.y, p.z}; }, 8, 24, 9, kWood + 0.1f);
            for (const float x : {-1.0f, 1.0f}) {
                patch([&](float s, float t) { const Vec3 p = bow(x > 0 ? 1 - s : s, 0); return Vec3{x * a, mix(0.0f, p.y, t), p.z}; }, 24, 3, 9, kWood);
            }
            for (const float z : {0.0f, 2 * b}) box({-a, 0, z > 0 ? z - wall : 0}, {a, 0.1f, z > 0 ? z : wall}, 9, kWood);
            for (int i = 0; i < straps; ++i) {
                const float x = where(i);
                patch([&](float s, float t) { const Vec3 p = bow(1 - t, 0.025f); return Vec3{x + (s - 0.5f) * 0.13f, p.y, p.z}; }, 2, 28, 5, kMetal + 0.1f);
                box({x - 0.065f, 0, 2 * b}, {x + 0.065f, 0.1f, 2 * b + 0.025f}, 5, kMetal + 0.1f);
            }
            box({-0.12f, -0.1f, 2 * b}, {0.12f, 0.12f, 2 * b + 0.05f}, 10, kMetal);
        });
        box({-0.15f, h * 0.55f, b}, {0.15f, h * 0.9f, b + 0.045f}, 11, kMetal);
        orb({0, h * 0.72f, b + 0.045f}, 0.035f, 12, kDark, 10);
        for (const float x : {-1.0f, 1.0f}) {
            at({{x * a, h * 0.6f, 0}, {0, 0, x}, {1, 0, 0}, {0, 1, 0}}, [&] {
                Points path;
                std::vector<float> radii;
                for (int i = 0; i <= 14; ++i) { const float t = i / 14.0f * kPi; path.push_back({std::cos(t) * 0.2f, x * 0.05f, -std::sin(t) * 0.16f}), radii.push_back(0.024f); }
                tube(path, radii, 10, 13, kMetal);
            });
        }
        if (open > 0) {
            // A heap of coins.
            const uint32_t seed = seedOf(kFourthSeed, 1);
            const float full = h * roll(kFourthSeed, 2, 0.6f, 1.0f);
            patch([&](float s, float t) { const float u = 2 * s - 1, v = 1 - 2 * t; return Vec3{u * (a - wall), full * 0.8f + 0.28f * h * (1 - u * u) * (1 - v * v) + 0.04f * noise3({u * 7, v * 5, 0}, seed), v * (b - wall)}; }, 30, 20, 14, 0.12f);
            for (int i = 0; i < (fine ? 90 : 40); ++i) {
                const float u = roll(kFourthSeed, 100 + i, -0.92f, 0.92f), v = roll(kFourthSeed, 300 + i, -0.9f, 0.9f);
                const Vec3 spot{u * (a - wall), full * 0.8f + 0.28f * h * (1 - u * u) * (1 - v * v) + 0.02f, v * (b - wall)};
                paint = i % 7;
                at(standing(spot, {roll(kFourthSeed, 500 + i) - 0.5f, 0.8f, roll(kFourthSeed, 700 + i) - 0.5f}), [&] { spun([&](float, float t) { return Vec3{t < 0.34f ? 0.075f : 0.075f * (1 - (t - 0.34f) / 0.66f), t < 0.34f ? 0.02f * t / 0.34f : 0.02f, 0}; }, 14, 3, 15, 0.02f); });
            }
            paint = 0;
        }
    }

    void barrel(float high) {
        const float h = 2.0f * high, wide = roll(kFirstSeed, 1, 0.62f, 0.85f), bulge = roll(kFirstSeed, 2, 0.1f, 0.24f) * (1 + F());
        const int staves = 14 + pick(kSecondSeed, 1, 8), hoops = 4 + 2 * pick(kSecondSeed, 2, 2);
        const bool lying = odds(kFourthSeed, 1, 0.3f), open = !lying && odds(kFourthSeed, 2, 0.4f);
        const auto side = [&](float y, float grow) { return wide * (1 + bulge * std::sin(y * kPi)) + grow; };
        const auto work = [&] {
            for (int i = 0; i < staves; ++i) {
                patch([&](float s, float t) {
                    const float turn = (i + 0.02f + 0.96f * s) * 2 * kPi / staves, r = side(t, -0.012f * std::pow(std::fabs(2 * s - 1), 6.0f) - 0.015f * roll(kThirdSeed, i));
                    return Vec3{std::sin(turn) * r, h * t, std::cos(turn) * r};
                }, 4, 18, 2 + i % 2, kWood + 0.05f * (roll(kThirdSeed, 40 + i) - 0.5f));
            }
            for (int i = 0; i < hoops; ++i) {
                const float k = (i < hoops / 2 ? i : hoops - 1 - i) * 0.15f + 0.07f, y = i < hoops / 2 ? k : 1 - k;
                spun([&](float, float t) { const float v = y + (t - 0.5f) * 0.055f; return Vec3{side(v, 0.022f), h * v, 0}; }, 64, 2, 4, kMetal + 0.1f);
                for (const float e : {-0.5f, 0.5f}) spun([&](float, float t) { const float v = y + e * 0.055f; return Vec3{side(v, e < 0 ? -0.01f + 0.032f * t : 0.022f - 0.032f * t), h * v, 0}; }, 64, 1, 4, kMetal + 0.1f);
            }
            for (const float end : {0.0f, 1.0f}) {
                if (end > 0 && open) {
                    spun([&](float, float t) { return Vec3{side(1, -0.07f) + (1 - t) * 0.0f, h * (1 - 0.25f * t), 0}; }, 48, 3, 5, kWood + 0.08f);
                    spun([&](float, float t) { return Vec3{side(1, -0.07f * t), h, 0}; }, 48, 1, 6, kWood);
                    spun([&](float s, float t) { return Vec3{side(0.8f, -0.07f) * (1 - t), h * 0.78f + 0.012f * std::sin(t * 22 + s * 12), 0}; }, 48, 14, 7, 0.28f);
                    continue;
                }
                const float y = end > 0 ? h * 0.955f : h * 0.045f;
                spun([&](float, float t) { return Vec3{side(end, -0.055f * t), end * h + (y - end * h) * std::max(0.0f, 2 * t - 1), 0}; }, 48, 4, 6, kWood);
                for (int i = 0; i < 5; ++i) {
                    patch([&](float s, float t) {
                        const float r = side(end, -0.05f), x = mix(-r, r, (i + 0.01f + 0.98f * s) / 5), z = std::sqrt(std::max(0.0f, r * r - x * x));
                        return Vec3{x, y, mix(z, -z, t) * (end > 0 ? 1.0f : -1.0f)};
                    }, 4, 2, 7 + i % 2, kWood);
                }
            }
            if (!open) bar({0, h * 0.5f, side(0.5f, -0.02f)}, {0, h * 0.5f, side(0.5f, 0.06f)}, 0.07f, 9, kWood + 0.1f, 0.85f, 18);
        };
        if (lying) {
            at({{-h * 0.5f, wide * (1 + bulge) + 0.1f, 0}, {0, 0.6f, -0.8f}, {1, 0, 0}, {0, 0.8f, 0.6f}}, work);
            for (const float x : {-0.28f, 0.28f}) {
                patch([&](float s, float t) { const float z = mix(-wide, wide, s); return Vec3{x * h - 0.09f, mix(0.0f, 0.12f + 0.42f * z * z / wide, t), z}; }, 16, 2, 10, kWood);
                patch([&](float s, float t) { const float z = mix(wide, -wide, s); return Vec3{x * h + 0.09f, mix(0.0f, 0.12f + 0.42f * z * z / wide, t), z}; }, 16, 2, 10, kWood);
                patch([&](float s, float t) { const float z = mix(wide, -wide, t); return Vec3{x * h + (s - 0.5f) * 0.18f, 0.12f + 0.42f * z * z / wide, z}; }, 2, 16, 11, kWood);
                for (const float z : {-wide, wide}) box({x * h - 0.09f, 0, z - 0.01f}, {x * h + 0.09f, 0.12f + 0.42f * wide, z + 0.01f}, 10, kWood);
            }
        } else {
            work();
        }
    }

    void lantern(float high) {
        const int sides = odds(kFirstSeed, 1, 0.35f) ? 6 : odds(kFirstSeed, 2, 0.5f) ? 4 : 8;
        const float wide = roll(kFirstSeed, 3, 0.42f, 0.62f), h = high * roll(kFirstSeed, 4, 0.95f, 1.45f), flare = roll(kFirstSeed, 5, 0.75f, 1.2f), roof = roll(kSecondSeed, 1, 0.3f, 0.75f) * (1 + 0.8f * F()), over = roll(kSecondSeed, 2, 1.1f, 1.45f);
        const float facets = static_cast<float>(sides);
        const auto corner = [&](int i, float r, float y) { const float a = (i + 0.5f) * 2 * kPi / sides; return Vec3{std::sin(a) * r, y, std::cos(a) * r}; };
        const auto stack = [&](const std::vector<Vec3>& rings, int part, float tone) {
            for (size_t k = 0; k + 1 < rings.size(); ++k) {
                for (int i = 0; i < sides; ++i) {
                    patch([&](float s, float t) { return corner(i, mix(rings[k].x, rings[k + 1].x, t), mix(rings[k].y, rings[k + 1].y, t)) * (1 - s) + corner(i + 1, mix(rings[k].x, rings[k + 1].x, t), mix(rings[k].y, rings[k + 1].y, t)) * s; }, 2, 2, part + static_cast<int>(k % 2), tone);
                }
            }
        };
        stack({{0, 0, 0}, {wide * 1.2f, 0, 0}, {wide * 1.2f, 0.08f, 0}, {wide * 1.02f, 0.14f, 0}, {wide * 1.02f, 0.2f, 0}, {0, 0.2f, 0}}, 1, kMetal + 0.06f);
        const float low = 0.2f, top = low + h;
        for (int i = 0; i < sides; ++i) {
            const Vec3 a = corner(i, wide * 0.95f, low), b = corner(i, wide * 0.95f * flare, top), c = corner(i + 1, wide * 0.95f, low), d = corner(i + 1, wide * 0.95f * flare, top);
            bar(a, b, 0.035f, 3, kMetal + 0.06f);
            const int bars = pick(kThirdSeed, 1, 3);
            for (int k = 1; k <= bars; ++k) { const float t = static_cast<float>(k) / (bars + 1); bar(a * (1 - t) + b * t, c * (1 - t) + d * t, 0.016f, 4, kMetal + 0.06f, 1, 8); }
            if (odds(kThirdSeed, 2, 0.4f)) bar((a + c) * 0.5f, (b + d) * 0.5f, 0.016f, 4, kMetal + 0.06f, 1, 8);
        }
        const float eave = wide * flare;
        stack({{0, top, 0}, {eave * over, top, 0}, {eave * over, top + 0.05f, 0}, {eave * 0.55f, top + roof * 0.62f, 0}, {eave * 0.34f, top + roof * 0.7f, 0}, {eave * 0.3f, top + roof, 0}, {0, top + roof * 1.12f, 0}}, 5, kMetal + 0.1f);
        const float ring = 0.17f;
        at({{0, top + roof * 1.1f + ring * 0.9f, 0}, {1, 0, 0}, {0, 0, 1}, {0, 1, 0}}, [&] { spun([&](float, float t) { const float a = t * 2 * kPi; return Vec3{ring + 0.026f * std::cos(a), 0.026f * std::sin(a), 0}; }, 36, 10, 7, kMetal); });
        (void)facets;
        at({{0, low, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { candle(h * 0.5f, 20); });
    }

    void potion(float high) {
        const int shape = pick(kFirstSeed, 1, 5);
        const float size = high, neck = roll(kFirstSeed, 2, 0.13f, 0.24f), tallness = size * roll(kFirstSeed, 3, 0.35f, 0.8f), wide = size * roll(kFirstSeed, 4, 0.6f, 0.85f);
        const float body = shape == 1 ? wide * 1.9f : shape == 3 ? wide * 1.1f : wide * 1.7f, facets = shape == 4 ? 5.0f + pick(kFirstSeed, 5, 3) : 0.0f;
        Points side;
        if (shape == 0 || shape == 4) side = {{wide * 0.45f, 0, 0}, {wide * 0.9f, body * 0.2f, 0}, {wide, body * 0.5f, 0}, {wide * 0.78f, body * 0.83f, 0}, {neck * 1.15f, body, 0}};
        else if (shape == 1) side = {{wide * 0.92f, 0, 0}, {wide, body * 0.05f, 0}, {wide * 0.72f, body * 0.4f, 0}, {neck * 1.5f, body * 0.85f, 0}, {neck, body, 0}};
        else if (shape == 2) side = {{wide * 0.35f, 0, 0}, {wide * 0.5f, body * 0.12f, 0}, {wide * 0.42f, body * 0.3f, 0}, {wide * 0.95f, body * 0.6f, 0}, {wide * 0.6f, body * 0.92f, 0}, {neck * 1.1f, body, 0}};
        else side = {{wide * 0.95f, 0, 0}, {wide * 1.1f, body * 0.1f, 0}, {wide * 1.1f, body * 0.45f, 0}, {wide * 0.8f, body * 0.75f, 0}, {neck * 1.1f, body, 0}};
        lathe(side, 64, 2, 0.02f, facets);
        disk({0, 0, 0}, side[0].x, 2, 0.02f);
        const float top = body + tallness;
        lathe({{side.back().x, body, 0}, {neck, body + tallness * 0.15f, 0}, {neck, top * 0.97f, 0}, {neck * 1.35f, top, 0}, {neck * 1.35f, top + 0.06f, 0}, {neck * 0.9f, top + 0.06f, 0}}, 40, 3, 0);
        // A cork, a cut stone, or a ball in its mouth.
        const int stopper = pick(kSecondSeed, 1, 3);
        if (stopper == 0) bar({0, top, 0}, {0, top + 0.28f, 0}, neck * 0.9f, 4, kWood, 1.15f, 24);
        else if (stopper == 1) lathe({{neck * 0.8f, top + 0.05f, 0}, {neck * 1.9f, top + 0.3f, 0}, {neck * 1.2f, top + 0.5f, 0}, {0, top + 0.72f, 0}}, 6, 4, kPage);
        else orb({0, top + 0.06f + neck * 1.3f, 0}, neck * 1.5f, 4, kPage, 28);
        for (int i = 0; i < 2; ++i) spun([&](float, float t) { const float a = t * 2 * kPi; return Vec3{neck * 1.12f + 0.024f * std::cos(a), body + tallness * 0.5f + i * 0.05f + 0.024f * std::sin(a), 0}; }, 32, 8, 5, 0.2f);
        if (odds(kThirdSeed, 1, 0.6f)) {
            // A tag on a string.
            const Vec3 from{neck * 1.1f, body + tallness * 0.5f, neck * 0.4f}, to{wide * 0.55f, body * 0.72f, wide * 1.08f};
            Points path;
            std::vector<float> radii;
            for (int i = 0; i <= 14; ++i) {
                const float t = i / 14.0f;
                path.push_back(from * (1 - t) + to * t + Vec3{0, 0.12f * std::sin(t * kPi), 0.3f * neck * std::sin(t * kPi)}), radii.push_back(0.013f);
            }
            tube(path, radii, 6, 6, 0.2f);
            at({to - Vec3{0, 0.17f, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { soft({-0.15f, -0.2f, -0.012f}, {0.15f, 0.2f, 0.012f}, 0.01f, 7, kPage); });
        }
        if (odds(kThirdSeed, 2, 0.45f)) {
            // Small ones beside it.
            const int count = 1 + pick(kThirdSeed, 3, 2);
            for (int i = 0; i < count; ++i) {
                id = 3 + i;
                at({{(i ? -1.0f : 1.0f) * wide * 1.7f, 0, 0.35f}, {1, 0, 0}, {0, 1, 0}, {0, 0, 1}}, [&] { bottle(size * roll(kFirstSeed, 50, 0.9f, 1.5f), 20); });
            }
            id = 0;
        }
    }

    void crown(float high) {
        const int points = 5 + pick(kFirstSeed, 1, 6), shape = pick(kFirstSeed, 2, 4);
        const float r = 1.0f, band = roll(kFirstSeed, 3, 0.2f, 0.36f), rise = high * roll(kFirstSeed, 4, 0.45f, 1.0f) * (1 + F()), flare = roll(kFirstSeed, 5, 1.0f, 1.3f), front = odds(kFirstSeed, 6, 0.4f) ? 0.6f : 0.0f;
        const auto tooth = [&](float s) {
            const float a = std::fabs(2 * (s * points - std::floor(s * points)) - 1);  // 1 between points, 0 at each.
            const float size = 1 + front * std::cos((s - 0.0f) * 2 * kPi);
            if (shape == 0) return rise * size * (1 - a);
            if (shape == 1) return rise * size * std::pow(1 - a, 2.2f);
            if (shape == 2) return rise * 0.75f * size * std::sqrt(std::max(0.0f, 1 - a * a));
            return rise * size * (0.3f * (1 - a) + 0.7f * ease(0.32f, 0.2f, a));
        };
        for (const float face : {1.0f, -1.0f}) {
            patch([&](float s, float t) {
                const float u = face > 0 ? s : 1 - s, turn = (u - 0.5f / points) * 2 * kPi, y = (band + tooth(u)) * t, out = r * (1 + (flare - 1) * y / (band + rise)) + face * 0.025f;
                return Vec3{std::sin(turn) * out, y, std::cos(turn) * out};
            }, points * (fine ? 24 : 12), 12, 2 + (face < 0), 0.05f);
        }
        // The edge of the metal, along the top.
        patch([&](float s, float t) {
            const float turn = (s - 0.5f / points) * 2 * kPi, y = band + tooth(s), out = r * (1 + (flare - 1) * y / (band + rise)) + 0.05f * (0.5f - t);
            return Vec3{std::sin(turn) * out, y, std::cos(turn) * out};
        }, points * (fine ? 24 : 12), 1, 2, 0.0f);
        for (const float y : {0.02f, band}) spun([&](float, float t) { const float a = t * 2 * kPi; return Vec3{r * (1 + (flare - 1) * y / (band + rise)) + 0.05f * std::cos(a), y + 0.04f * std::sin(a), 0}; }, 96, 10, 4, 0.1f);
        for (int i = 0; i < points; ++i) {
            // The points sit halfway along each tooth.
            const float s = (i + 0.5f) / points, turn = (s - 0.5f / points) * 2 * kPi, top = band + tooth(s), out = r * (1 + (flare - 1) * top / (band + rise));
            if (odds(kSecondSeed, 1, 0.75f)) orb({std::sin(turn) * out, top + 0.05f, std::cos(turn) * out}, roll(kSecondSeed, 2, 0.07f, 0.12f), 5, kPage, 16);
            const Vec3 way{std::sin(turn), 0, std::cos(turn)};
            const bool big = i % 2 == 0;
            at(standing(way * (r * 1.03f) + Vec3{0, band * 0.5f, 0}, way), [&] {
                const float g = band * (big ? 0.34f : 0.2f);
                lathe({{g * 1.25f, 0, 0}, {g * 1.2f, 0.03f, 0}, {g, 0.03f, 0}, {g * 0.9f, 0.07f, 0}, {g * 0.5f, 0.11f, 0}, {0, 0.11f, 0}}, big ? 8 : 20, 6, 0.24f);
            });
        }
        if (odds(kThirdSeed, 1, 0.35f)) {
            // A cap of cloth inside, and arches over it.
            ball({0, band * 0.8f, 0}, [&](Vec3 v) { return Vec3{v.x * r * 0.93f, std::max(0.0f, v.y) * rise * 0.85f * (1 + 0.1f * std::sin(std::atan2(v.x, v.z) * 8)), v.z * r * 0.93f}; }, 72, 36, 7, 0.16f);
        } else if (odds(kThirdSeed, 2, 0.5f)) {
            // On a cushion.
            cushion({-1.55f, -0.62f, -1.55f}, {1.55f, 0.06f, 1.55f}, 0.9f, 8, kCloth);
            for (const float x : {-1.0f, 1.0f}) for (const float z : {-1.0f, 1.0f}) orb({x * 1.47f, -0.28f, z * 1.47f}, 0.11f, 9, 0.16f, 16);
        }
    }
};

}  // namespace

SceneMesh buildThings(const ScenePlan& plan, bool fine) { return ThingsBuilder(plan, fine).build(); }

}  // namespace cappuccino
