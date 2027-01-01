// Rocks, trees, plants, and lakes.

#include "shapes.h"

namespace cappuccino {
namespace {

constexpr float kBark = 0.3f, kLeaf = 0.14f, kEarth = 0.08f, kPetal = -0.01f;
constexpr float kGolden = 2.39996f;

class GrowthBuilder : public ShapeBuilder {
public:
    using ShapeBuilder::ShapeBuilder;

    SceneMesh build() {
        switch (plan.kind) {
            case SceneKind::kRocks: buildRocks(); break;
            case SceneKind::kTree: buildTree(); break;
            case SceneKind::kPlant: buildPlant(); break;
            default: buildLake(); break;
        }
        return std::move(mesh);
    }

private:
    float F() const { return plan.fantasy; }
    float M() const { return plan.motion; }

    // --- Rocks -----------------------------------------------------------------------------------

    void pebbles(float from, float to, int count, int key, float size) {
        for (int i = 0; i < count; ++i) {
            const float turn = roll(kThirdSeed, key + i) * 2 * kPi, out = mix(from, to, std::sqrt(roll(kThirdSeed, key + 100 + i)));
            const float big = size * mix(0.35f, 1.0f, std::pow(roll(kThirdSeed, key + 200 + i), 2.0f));
            paint = 1 + i % 12;
            stone({std::sin(turn) * out, big * 0.28f, std::cos(turn) * out}, Vec3{big * 1.2f, big * 0.75f, big}, {roll(kSecondSeed, 40, 0.1f, 0.9f), 0, 0, 10}, kThirdSeed, key + 300 + i, 16, 10, 3, 0.1f);
        }
        paint = 0;
    }

    void buildRocks() {
        const int kind = type(7);
        const float high = mix(0.6f, 1.7f, plan.height);
        const float lean = M() * (roll(kFirstSeed, 3) < 0.5f ? -1.0f : 1.0f);
        const float sharp = roll(kSecondSeed, 1, 0.45f, 1.0f), cracks = roll(kSecondSeed, 2, 0.2f, 1.2f);
        const int grass = static_cast<int>(roll(kFourthSeed, 2) * 7);
        const float ground = kind == 5 || kind == 3 ? 3.0f : 2.7f;
        mound(ground, 0.12f, 0.1f, 1, kEarth);
        if (kind == 1) {
            const float beds = roll(kSecondSeed, 3) < 0.35f ? roll(kSecondSeed, 4, 0.3f, 0.8f) : 0.0f;
            const int count = 1 + static_cast<int>(roll(kThirdSeed, 1) * 4);
            const float turn = roll(kThirdSeed, 2) * 2 * kPi;
            for (int i = 0; i < count; ++i) {
                const float size = i == 0 ? 1.35f : roll(kThirdSeed, 10 + i, 0.35f, 0.85f), out = i == 0 ? 0.0f : 1.05f + size * 0.55f;
                const float way = turn + i * roll(kThirdSeed, 20 + i, 1.3f, 2.3f);
                const Vec3 reach{size * roll(kFirstSeed, 30 + i, 0.9f, 1.3f), size * high * roll(kFirstSeed, 40 + i, 0.65f, 1.05f) * (1 + F() * roll(kFirstSeed, 50 + i)), size * roll(kFirstSeed, 60 + i, 0.8f, 1.15f)};
                const float afloat = i > 0 ? ease(0.5f, 1.0f, F()) * roll(kThirdSeed, 70 + i, 0.4f, 1.8f) : 0.0f;
                paint = i;
                at(standing({std::sin(way) * out, reach.y * 0.52f + afloat, std::cos(way) * out * 0.9f}, {lean * 0.4f, 1, 0.1f * lean}, roll(kFirstSeed, 80 + i) * 6), [&] {
                    stone({}, reach, {sharp, beds, cracks, 13 + static_cast<int>(roll(kSecondSeed, 90 + i) * 9)}, kFirstSeed, 100 + i, i == 0 ? 110 : 64, i == 0 ? 72 : 42, 2, kRock);
                });
            }
        } else if (kind == 2) {
            // Beds of stone, each a little out of line with the one under it.
            const int beds = 4 + static_cast<int>(roll(kFirstSeed, 10) * 5 + plan.height * 3);
            float y = 0.0f, x = 0.0f, z = 0.0f, size = roll(kFirstSeed, 11, 1.35f, 1.8f);
            const float tilt = roll(kFirstSeed, 12, -0.16f, 0.16f) + lean * 0.3f;
            for (int i = 0; i < beds; ++i) {
                const float thick = roll(kFirstSeed, 20 + i, 0.16f, 0.5f) * high;
                x += (roll(kSecondSeed, 30 + i) - 0.5f) * (0.35f + F() * 0.8f) + lean * 0.12f, z += (roll(kSecondSeed, 50 + i) - 0.5f) * 0.3f;
                paint = i;
                at(standing({x, y + thick * 0.5f, z}, {tilt, 1, tilt * 0.4f}, roll(kSecondSeed, 70 + i) * 0.7f), [&] {
                    stone({}, {size * roll(kFirstSeed, 40 + i, 0.85f, 1.15f), thick * 0.72f, size * roll(kFirstSeed, 60 + i, 0.65f, 0.9f)}, {std::max(sharp, 0.75f), 0.5f, cracks * 0.7f, 18}, kFirstSeed, 80 + i, 90, 26, 2, i % 2 ? kRock + 0.03f : kRock - 0.03f);
                });
                y += thick * 0.94f, size *= roll(kSecondSeed, 90 + i, 0.82f, 1.02f);
            }
        } else if (kind == 3) {
            // Columns of basalt: six-sided, packed together, each broken off at its own height.
            const float wide = roll(kFirstSeed, 10, 0.26f, 0.4f), peakX = roll(kFirstSeed, 11, -0.8f, 0.8f), peakZ = roll(kFirstSeed, 12, -0.9f, 0.1f);
            int count = 0;
            for (int row = -6; row <= 6; ++row) {
                for (int column = -6; column <= 6; ++column) {
                    const float x = (column + (row & 1) * 0.5f) * wide * 1.74f, z = row * wide * 1.51f;
                    const int key = 100 + (row + 8) * 20 + column + 8;
                    const float off = std::sqrt((x - peakX) * (x - peakX) + (z - peakZ) * (z - peakZ));
                    if (x * x + z * z > 4.4f || roll(kThirdSeed, key) < 0.12f + off * 0.1f) continue;
                    const float top = high * (2.5f * std::exp(-off * off * 0.55f) + 0.25f) * roll(kSecondSeed, key, 0.72f, 1.12f) * (1 + F() * 0.8f * roll(kSecondSeed, key + 400));
                    const Vec3 to{x + (x - peakX) * F() * 0.35f + lean * top * 0.3f, top, z + (z - peakZ) * F() * 0.2f};
                    paint = 1 + count++ % 13;
                    const float turn = (roll(kSecondSeed, key + 800) - 0.5f) * 0.3f, slopeX = (roll(kSecondSeed, key + 900) - 0.5f) * 0.5f, slopeZ = (roll(kSecondSeed, key + 950) - 0.5f) * 0.5f;
                    const auto corner = [&](int i, float t) {
                        const float a = turn + i * kPi / 3;
                        const Vec3 rim{std::sin(a) * wide * 0.97f, 0, std::cos(a) * wide * 0.97f};
                        const Vec3 foot{x, -0.1f, z};
                        return foot + (to - foot) * t + rim + Vec3{0, t * (rim.x * slopeX + rim.z * slopeZ), 0};
                    };
                    for (int i = 0; i < 6; ++i) {
                        patch([&](float s, float t) { return corner(i, t) * (1 - s) + corner(i + 1, t) * s; }, 1, 4, 2 + i % 2, kRock);
                        patch([&](float s, float t) {
                            const Vec3 middle = to + Vec3{0, 0.02f, 0};
                            return (corner(i, 1) * (1 - s) + corner(i + 1, 1) * s) * (1 - t) + middle * t;
                        }, 1, 1, 4, kRock - 0.06f);
                    }
                }
            }
        } else if (kind == 4) {
            // A cairn: stones balanced on each other, smaller as it climbs.
            const int count = 4 + static_cast<int>(roll(kFirstSeed, 10) * 3 + plan.height * 3);
            float y = 0.02f, x = 0, size = roll(kFirstSeed, 11, 0.95f, 1.3f);
            for (int i = 0; i < count; ++i) {
                const float flat = roll(kFirstSeed, 20 + i, 0.3f, 0.62f) * mix(0.8f, 1.2f, plan.height);
                paint = i;
                at(standing({x, y + size * flat * 0.8f, 0}, {lean * 0.25f + (roll(kSecondSeed, 30 + i) - 0.5f) * 0.25f, 1, (roll(kSecondSeed, 40 + i) - 0.5f) * 0.2f}, roll(kSecondSeed, 50 + i) * 6), [&] {
                    stone({}, {size, size * flat, size * roll(kFirstSeed, 60 + i, 0.7f, 1.0f)}, {roll(kSecondSeed, 1, 0.0f, 0.4f), 0, 0.15f, 9}, kFirstSeed, 70 + i, 72, 44, 2, kRock + 0.03f * (i % 3 - 1));
                });
                y += size * flat * 1.52f * (1 + 0.35f * F() * ease(0.5f, 1, F()));
                x += (roll(kSecondSeed, 80 + i) - 0.5f) * size * (0.25f + 0.3f * F()) + lean * 0.1f;
                size *= roll(kFirstSeed, 90 + i, 0.66f, 0.92f);
            }
        } else if (kind == 5) {
            // An arch worn through by wind: a thick, uneven bow of stone.
            const float span = roll(kFirstSeed, 10, 1.25f, 1.75f), rise = high * roll(kFirstSeed, 11, 1.7f, 2.3f) * (1 + 0.5f * F()), thick = roll(kFirstSeed, 12, 0.42f, 0.62f);
            const float beds = roll(kSecondSeed, 3, 0.2f, 1.0f), skew = roll(kFirstSeed, 13, -0.5f, 0.5f);
            const uint32_t seed = seedOf(kFirstSeed, 14);
            patch([&](float s, float t) {
                const float a = (t * 1.1f - 0.05f) * kPi, turn = s * 2 * kPi;
                const float x = -std::cos(a) * span, y = std::sin(a) * rise;
                const Vec3 out = normalize({-std::cos(a) * rise, std::sin(a) * span, 0});
                const float foot = std::pow(std::fabs(std::cos(a)), 3.0f);
                const float heavy = thick * (1 + 0.9f * foot + 0.35f * std::sin(a * 1.5f + skew * 4));
                const Vec3 middle{x + skew * y * 0.35f + lean * y * 0.25f, y - 0.15f, 0.25f * skew * std::sin(a * 2)};
                const Vec3 way = out * std::sin(turn) + Vec3{0, 0, 1} * std::cos(turn);
                const Vec3 p = middle + way * heavy;
                const float bed = std::sin(p.y * 7.0f + 1.5f * noise3(p * 0.7f, seed + 4));
                const float crack = std::pow(1 - std::fabs(noise3(p * 1.1f, seed + 8)), 14.0f);
                const Vec3 worn = p + way * (heavy * (0.5f * rough3(p * 1.3f, seed) * mix(0.6f, 1.0f, sharp) + 0.08f * beds * bed - 0.12f * cracks * crack));
                return Vec3{worn.x, std::max(worn.y, -0.12f), worn.z};
            }, steps(64), steps(130), 2, kRock);
        } else if (kind == 6) {
            // Crystals: six-sided spears that fan out of one rock.
            paint = 15;
            stone({0, 0.15f, 0}, {1.25f, 0.55f, 1.1f}, {1, 0, cracks, 16}, kSecondSeed, 10, 70, 40, 2, kRock + 0.05f);
            const int count = 7 + static_cast<int>(roll(kThirdSeed, 1) * 12);
            for (int i = 0; i < count; ++i) {
                const float turn = i * kGolden + roll(kFirstSeed, 20 + i), out = std::sqrt((i + 0.3f) / count) * 0.95f;
                const float size = high * mix(2.3f, 0.6f, out) * roll(kFirstSeed, 50 + i, 0.6f, 1.15f) * (1 + 0.7f * F() * roll(kFirstSeed, 70 + i));
                const float wide = size * roll(kSecondSeed, 80 + i, 0.1f, 0.17f), fan = out * mix(0.55f, 1.0f, M());
                const Vec3 foot{std::sin(turn) * out * 0.75f, 0.1f, std::cos(turn) * out * 0.7f};
                paint = 1 + i % 13;
                at(standing(foot, {std::sin(turn) * fan + lean * 0.3f, 1, std::cos(turn) * fan}, roll(kSecondSeed, 100 + i) * 3), [&] {
                    const float shoulder = size * roll(kSecondSeed, 120 + i, 0.68f, 0.86f), offX = (roll(kSecondSeed, 140 + i) - 0.5f) * wide, offZ = (roll(kSecondSeed, 160 + i) - 0.5f) * wide;
                    for (int k = 0; k < 6; ++k) {
                        const auto rim = [&](int c, float y, float w) {
                            const float a = c * kPi / 3, uneven = 1 + 0.22f * ((stir(static_cast<uint32_t>(i * 6 + c % 6)) & 0xFF) / 255.0f - 0.5f);
                            return Vec3{std::sin(a) * w * uneven, y, std::cos(a) * w * uneven};
                        };
                        const Vec3 tip{offX, size, offZ};
                        patch([&](float s, float t) { return (rim(k, 0, wide * 0.85f) * (1 - s) + rim(k + 1, 0, wide * 0.85f) * s) * (1 - t) + (rim(k, shoulder, wide) * (1 - s) + rim(k + 1, shoulder, wide) * s) * t; }, 1, 5, 3 + k % 2, 0.02f + 0.05f * (k % 3));
                        patch([&](float s, float t) { return (rim(k, shoulder, wide) * (1 - s) + rim(k + 1, shoulder, wide) * s) * (1 - t) + tip * t; }, 1, 2, 5 + k % 2, 0.05f * (k % 3) - 0.02f);
                    }
                });
            }
        } else {
            // River stones, heaped by the water.
            const int count = 16 + static_cast<int>(roll(kThirdSeed, 1) * 16);
            for (int i = 0; i < count; ++i) {
                const float out = std::sqrt((i + 0.5f) / count) * 1.9f, turn = i * kGolden + roll(kThirdSeed, 10 + i) * 0.8f;
                const float size = roll(kFirstSeed, 50 + i, 0.3f, 0.72f) * mix(1.1f, 0.8f, out / 1.9f);
                const float y = std::max(0.0f, 1 - out / 1.5f) * 0.65f * high;
                paint = 1 + i % 13;
                at(standing({std::sin(turn) * out, y + size * 0.3f, std::cos(turn) * out}, {roll(kSecondSeed, 90 + i) - 0.5f + lean * 0.5f, 1.3f, roll(kSecondSeed, 130 + i) - 0.5f}, turn), [&] {
                    stone({}, {size, size * roll(kFirstSeed, 170 + i, 0.42f, 0.75f), size * roll(kFirstSeed, 210 + i, 0.65f, 0.95f)}, {roll(kSecondSeed, 1, 0.0f, 0.25f), 0, 0, 7}, kFirstSeed, 250 + i, 40, 24, 2, kRock + 0.1f * (roll(kThirdSeed, 300 + i) - 0.5f));
                });
            }
        }
        paint = 0;
        pebbles(1.3f, ground * 0.86f, static_cast<int>(roll(kThirdSeed, 5) * 14), 500, 0.24f);
        for (int i = 0; i < grass; ++i) {
            const float turn = roll(kFourthSeed, 10 + i) * 2 * kPi, out = roll(kFourthSeed, 20 + i, 1.5f, ground * 0.85f);
            tuft({std::sin(turn) * out, 0.02f, std::cos(turn) * out}, roll(kFourthSeed, 30 + i, 0.35f, 0.7f), fine ? 14 : 7, 40 + i, 14, kLeaf, lean * 0.4f);
        }
    }

    // --- Trees -----------------------------------------------------------------------------------

    struct Species {
        float trunk, thick;      // The trunk's length and its radius.
        int levels, children;
        float spread, shorter;   // How far branches turn from their parent, and how much shorter they get.
        float climb, wander;     // Toward the sky or the ground, and how crooked.
        float from;              // Where along a branch the next ones start.
        float clump, flat;       // The size of the leaves' clumps, 0 for none, and how flat they are.
    };
    struct Tip {
        Vec3 place, way;
        float size;
    };
    std::vector<Tip> tips;
    float trunkTop = 0.0f;  // How high the trunk got.

    // Whether it grew. It doesn't where it would end too low.
    bool branch(const Species& kind, Vec3 from, Vec3 way, float size, float thick, int level, uint32_t seed) {
        const auto dice = [&](uint32_t k) { return (stir(seed * 31u + k) & 0xFFFF) / 65535.0f; };
        const int joints = level == 0 ? 12 : std::max(4, 8 - level);
        std::vector<Vec3> path{from}, ways{way};
        std::vector<float> radii{thick * (level == 0 ? 1.55f : 1.1f)};
        const Vec3 wind{M() * 0.42f, 0, 0};
        const float ends = level + 1 >= kind.levels ? 0.25f : 0.62f;
        for (int i = 1; i <= joints; ++i) {
            const float t = static_cast<float>(i) / joints;
            const Vec3 off{noise3(path.back() * (1.3f / kind.trunk), seed), noise3(path.back() * (1.3f / kind.trunk), seed + 1), noise3(path.back() * (1.3f / kind.trunk), seed + 2)};
            const float crooked = kind.wander * (1 + 1.2f * F()) * (level == 0 ? 0.5f : 1.0f);
            // A trunk that leans finds its way up again, and nothing grows into the ground.
            const float low = level == 0 ? 0.55f * std::max(0.0f, 0.9f - way.y) : 0.5f * ease(0.42f, 0.2f, path.back().y / kind.trunk);
            way = normalize(way + off * (crooked * 0.42f) + Vec3{0, low + (level == 0 ? 0.06f : kind.climb * 0.16f), 0} + wind * (0.05f + 0.06f * level));
            path.push_back(path.back() + way * (size / joints));
            ways.push_back(way);
            radii.push_back(thick * mix(1.0f, ends, t) * (level == 0 ? 1 + 0.5f * std::exp(-t * 9) : 1.0f));
        }
        // One that ends this low would only carry leaves that hide the trunk.
        if (level == 0) trunkTop = path.back().y;
        if (level > 0 && kind.clump > 0.0f && path.back().y < std::min(0.42f * kind.trunk, 0.7f * trunkTop)) return false;
        const auto bark = [&] { tube(path, radii, std::max(5, steps(level == 0 ? 26 : 15 - level * 3)), 2, kBark, level < 2 ? 0.3f / (1 + level) : 0.0f); };
        if (level + 1 >= kind.levels) {
            bark();
            tips.push_back({path.back(), way, size});
            return true;
        }
        const int count = std::max(2, kind.children + static_cast<int>(std::lround((dice(5) - 0.5f) * 1.6f)) + (level == 0 ? 2 : 0));
        const float start = dice(6) * 2 * kPi;
        bool carriesOn = false;
        for (int i = 0; i < count; ++i) {
            const bool leader = level > 0 ? i == 0 : i == count - 1;  // Carries on from the end, which would show its cut.
            const float t = leader ? 1.0f : mix(kind.from, 1.0f, (i + 0.6f * dice(20 + i)) / count);
            const float place = t * joints;
            const int k = std::min(static_cast<int>(place), joints - 1);
            const Vec3 root = path[k] * (1 - place + k) + path[k + 1] * (place - k);
            const Frame around = standing({}, ways[k], start + i * kGolden);
            const float turn = kind.spread * (leader ? 0.35f : mix(0.75f, 1.2f, dice(40 + i)));
            const Vec3 to = normalize(around.y * std::cos(turn) + around.x * std::sin(turn));
            const float next = size * kind.shorter * mix(0.8f, 1.15f, dice(60 + i)) * (level == 0 ? mix(1.15f, 0.8f, (t - kind.from) / (1.001f - kind.from)) : 1.0f);
            const bool grew = branch(kind, root, to, next, radii[k] * (leader ? 0.85f : mix(0.5f, 0.72f, dice(80 + i))), level + 1, stir(seed + 977u * static_cast<uint32_t>(i + 1)));
            carriesOn |= leader && grew;
        }
        if (!carriesOn) {
            // Nothing goes on from the end, so it comes to a point with leaves of its own.
            for (int i = joints / 2; i <= joints; ++i) radii[i] *= std::sqrt(std::max(0.02f, 2.0f - 2.0f * i / joints));
            tips.push_back({path.back(), way, size});
        }
        bark();
        return true;
    }

    // Leaves seen from afar: a lump with smaller lumps on it, and loose leaves around its edge.
    void clump(Vec3 middle, float size, float flat, uint32_t seed, int loose) {
        const Vec3 off{static_cast<float>(seed & 63), static_cast<float>(seed >> 6 & 63), static_cast<float>(seed >> 12 & 63)};
        ball(middle, [&](Vec3 way) {
            const float lumps = 1 - std::fabs(noise3(way * 2.4f + off, 5));
            const float reach = size * (0.72f + 0.3f * lumps * lumps + 0.07f * noise3(way * 8.0f + off, 6));
            return Vec3{way.x * reach, way.y * reach * flat * (way.y < 0 ? 0.6f : 1.0f), way.z * reach};
        }, 26, 16, 4, kLeaf);
        if (!fine) return;
        for (int i = 0; i < loose; ++i) {
            const uint32_t h = stir(seed + 131u * static_cast<uint32_t>(i));
            const float up = 1 - 1.7f * (i + 0.5f) / loose, turn = i * kGolden + (h & 0xFF) / 255.0f, side = std::sqrt(std::max(0.0f, 1 - up * up));
            const Vec3 way{side * std::sin(turn), up, side * std::cos(turn)};
            const float tilt = ((h >> 8) & 0xFF) / 255.0f;
            const Vec3 root = middle + Vec3{way.x * size * 0.93f, way.y * size * 0.93f * flat * (up < 0 ? 0.6f : 1.0f), way.z * size * 0.93f};
            const Frame lie = standing(root, way * 0.7f + Vec3{0, -0.5f + tilt, 0} + Vec3{way.z, 0, -way.x} * (tilt - 0.5f) * 1.5f, turn);
            leaf(lie, size * mix(0.2f, 0.34f, tilt), size * 0.07f, 0.5f, 0.3f, 0.45f, 2, 3, 5, kLeaf - 0.04f);
        }
    }

    void roots(float thick, float reach, int count) {
        for (int i = 0; i < count; ++i) {
            const float turn = 2 * kPi * (i + 0.6f * roll(kFirstSeed, 800 + i)) / count, far = reach * roll(kFirstSeed, 820 + i, 0.6f, 1.15f);
            std::vector<Vec3> path;
            std::vector<float> radii;
            for (int k = 0; k <= 7; ++k) {
                const float t = k / 7.0f, bend = turn + 0.5f * (roll(kFirstSeed, 840 + i) - 0.5f) * t;
                path.push_back({std::sin(bend) * (thick * 0.3f + far * t), thick * 1.25f * std::pow(1 - t, 2.6f) + 0.03f - 0.1f * t * t, std::cos(bend) * (thick * 0.3f + far * t)});
                radii.push_back(thick * mix(0.52f, 0.06f, std::sqrt(t)));
            }
            tube(path, radii, steps(11), 2, kBark, 0.2f);
        }
    }

    void groundOfTree(float reach) {
        mound(reach, reach * 0.07f, reach * 0.04f, 7, kEarth);
        const int grass = static_cast<int>(roll(kFourthSeed, 3) * 9), rocks = static_cast<int>(roll(kFourthSeed, 4) * 4);
        for (int i = 0; i < grass; ++i) {
            const float turn = roll(kFourthSeed, 10 + i) * 2 * kPi, out = reach * roll(kFourthSeed, 30 + i, 0.3f, 0.88f);
            tuft({std::sin(turn) * out, reach * 0.05f * (1 - out * out / reach / reach), std::cos(turn) * out}, reach * roll(kFourthSeed, 50 + i, 0.13f, 0.24f), fine ? 12 : 6, 70 + i, 9, kLeaf, M() * 0.4f);
        }
        for (int i = 0; i < rocks; ++i) {
            const float turn = roll(kFourthSeed, 110 + i) * 2 * kPi, out = reach * roll(kFourthSeed, 120 + i, 0.4f, 0.8f), size = reach * roll(kFourthSeed, 130 + i, 0.06f, 0.15f);
            stone({std::sin(turn) * out, size * 0.3f, std::cos(turn) * out}, {size * 1.2f, size * 0.8f, size}, {0.7f, 0, 0.4f, 12}, kFourthSeed, 140 + i, 26, 16, 10, kRock);
        }
    }

    void buildTree() {
        const int kind = type(8);
        const float high = mix(0.72f, 1.45f, plan.height) * roll(kFirstSeed, 2, 0.9f, 1.12f);
        const uint32_t seed = seedOf(kSecondSeed, 1);
        const float fat = roll(kFirstSeed, 3, 0.8f, 1.3f) * (1 + 0.7f * F() * roll(kFirstSeed, 4));
        const Vec3 up = normalize({(roll(kFirstSeed, 5) - 0.5f) * (0.2f + 0.5f * F()) + M() * 0.1f, 1, (roll(kFirstSeed, 6) - 0.5f) * 0.2f});
        if (kind == 2) return buildPine(high, fat, up);
        if (kind == 3) return buildPalm(high, fat);
        // Oak, birch, willow, bare, windswept, and baobab.
        Species how{2.6f, 0.34f, 4, 3, 0.82f, 0.66f, 0.35f, 0.75f, 0.45f, 0.95f, 0.82f};
        float root = 2.2f;
        if (kind == 4) how = {2.9f, 0.3f, 4, 3, 0.9f, 0.62f, 0.15f, 0.6f, 0.5f, 0.55f, 0.8f};
        if (kind == 5) how = {5.4f, 0.17f, 3, 6, 0.62f, 0.34f, 0.7f, 0.3f, 0.34f, 0.5f, 1.0f};
        if (kind == 6) how = {2.7f, 0.36f, 6, 2, 0.72f, 0.72f, 0.1f, 1.15f, 0.42f, 0.0f, 1.0f};
        if (kind == 7) how = {2.9f, 0.34f, 3, 3, 1.1f, 0.6f, 0.15f, 1.9f, 0.5f, 0.9f, 0.34f};
        if (kind == 8) how = {4.6f, 0.8f, 4, 4, 1.05f, 0.42f, 0.35f, 0.7f, 0.86f, 0.55f, 0.5f};
        if (kind == 5) root = 1.6f;
        if (kind == 8) root = 3.0f;
        how.trunk *= high * mix(0.9f, 1.15f, roll(kFirstSeed, 7));
        how.thick *= fat;
        how.spread *= roll(kSecondSeed, 2, 0.8f, 1.25f);
        how.wander *= roll(kSecondSeed, 3, 0.6f, 1.35f);
        how.shorter *= roll(kSecondSeed, 4, 0.92f, 1.08f);
        groundOfTree(root);
        roots(how.thick, how.thick * (kind == 8 ? 0.55f : 1.0f) * roll(kFirstSeed, 9, 2.6f, 4.2f), 5 + static_cast<int>(roll(kFirstSeed, 8) * 4));
        branch(how, {0, -0.05f, 0}, up, how.trunk, how.thick, 0, seed);
        const float full = roll(kThirdSeed, 1, 0.8f, 1.2f);
        const size_t most = fine ? 70 : 40;
        const size_t skip = std::max<size_t>(1, (tips.size() + most - 1) / most);
        for (size_t i = 0; i < tips.size(); i += skip) {
            const Tip& tip = tips[i];
            const float stray = roll(kThirdSeed, 10 + static_cast<int>(i), 0.75f, 1.2f);
            if (kind == 4) {
                // Strands that hang from every tip.
                clump(tip.place, 0.68f * full * stray, 0.6f, seedOf(kThirdSeed, 400 + static_cast<int>(i)), 6);
                for (int k = 0; k < (fine ? 11 : 5); ++k) {
                    const int key = 10000 + static_cast<int>(i) * 12 + k;
                    const float turn = roll(kThirdSeed, key) * 2 * kPi, out = 0.62f * std::sqrt(roll(kThirdSeed, key + 1000));
                    const Vec3 top = tip.place + Vec3{std::sin(turn) * out, 0.05f, std::cos(turn) * out};
                    const float length = std::min(top.y - 0.25f, how.trunk * roll(kThirdSeed, key + 2000, 0.45f, 1.05f) * full);
                    if (length < 0.2f) continue;
                    std::vector<Vec3> path;
                    std::vector<float> radii;
                    for (int j = 0; j <= 10; ++j) {
                        const float t = j / 10.0f;
                        path.push_back(top + Vec3{std::sin(turn) * 0.22f * std::sin(t * 2) + M() * 0.9f * t * t * length * 0.5f, -length * t, std::cos(turn) * 0.22f * std::sin(t * 2)});
                        radii.push_back(0.065f * (1 - 0.75f * t) * (j % 2 ? 1.15f : 0.8f));
                    }
                    tube(path, radii, 6, 4, kLeaf, 0.5f);
                }
            } else if (how.clump > 0.0f) {
                // Leaves that would hide the trunk down to the ground stay small, or off.
                const float wide = how.clump * full * stray, room = (tip.place.y - std::min(0.34f * how.trunk, 0.55f * trunkTop)) / (0.6f * how.flat);
                if (room < 0.4f * wide) continue;
                clump(tip.place + Vec3{0, 0.1f, 0}, std::min(wide, room), how.flat, seedOf(kThirdSeed, 400 + static_cast<int>(i)), kind == 5 ? 14 : 22);
            }
        }
    }

    // A conifer: rings of boughs that hang lower the older they are.
    void buildPine(float high, float fat, Vec3 up) {
        groundOfTree(1.9f);
        const float tallness = 6.2f * high, thick = 0.24f * fat, wide = roll(kSecondSeed, 2, 1.25f, 2.0f) * (1 + 0.35f * F());
        const float droop = roll(kSecondSeed, 3, 0.15f, 0.95f), bare = roll(kSecondSeed, 4, 0.14f, 0.34f);
        roots(thick, thick * 3, 5);
        std::vector<Vec3> path;
        std::vector<float> radii;
        for (int i = 0; i <= 14; ++i) {
            const float t = i / 14.0f;
            path.push_back(Vec3{up.x * t * tallness, tallness * t - 0.05f, up.z * t * tallness} + Vec3{M() * 0.9f * t * t, 0, 0} + Vec3{std::sin(t * 7), 0, std::cos(t * 5)} * (0.3f * F() * t));
            radii.push_back(thick * (1 - 0.93f * t) * (1 + 0.5f * std::exp(-t * 14)));
        }
        tube(path, radii, steps(18), 2, kBark, 0.3f);
        const int rings = fine ? 17 : 10;
        const float full = roll(kThirdSeed, 1, 0.8f, 1.25f);
        for (int r = 0; r < rings; ++r) {
            const float t = mix(bare, 0.985f, std::pow((r + 0.3f) / rings, 0.9f));
            const float spot = t * 14;
            const int k = std::min(static_cast<int>(spot), 13);
            const Vec3 middle = path[k] * (1 - spot + k) + path[k + 1] * (spot - k);
            const float length = wide * std::pow(1 - t, 0.78f) * roll(kSecondSeed, 20 + r, 0.82f, 1.15f) + 0.12f;
            const int count = std::max(5, static_cast<int>(mix(11, 6, t)));
            for (int i = 0; i < count; ++i) {
                const int key = 100 + r * 16 + i;
                const float turn = 2 * kPi * (i + 0.5f * (r & 1) + 0.5f * roll(kThirdSeed, key)) / count, size = length * roll(kThirdSeed, key + 400, 0.75f, 1.15f);
                const float lift = mix(0.05f, 0.9f, t * t) - droop * (1 - t) * 0.5f;
                const Vec3 out{std::sin(turn), 0, std::cos(turn)};
                const Vec3 y = normalize(out + Vec3{M() * 0.3f, lift, 0}), x = normalize(cross(y, Vec3{0, 1, 0}));
                const Frame bough{middle, x, y, cross(x, y)};
                // Two layers of needles, the lower one smaller, so a bough has some body.
                leaf(bough, size, size * 0.27f * full, droop * 0.9f, -0.55f, 0.52f, 4, fine ? 14 : 8, 4, kLeaf + 0.02f, 0.42f);
                Frame under = bough;
                under.origin = under.origin - Vec3{0, 0.07f * size, 0};
                leaf(under, size * 0.86f, size * 0.24f * full, droop * 1.2f, -0.9f, 0.5f, 4, fine ? 12 : 6, 5, kLeaf + 0.1f, 0.42f);
            }
        }
        // The leader, straight up at the top.
        pod(standing(path.back() - Vec3{0, 0.1f, 0}, path[14] - path[13]), 0.5f * high, 0.05f, 0.05f, 0, 0.3f, 8, 6, 4, kLeaf);
    }

    void buildPalm(float high, float fat) {
        groundOfTree(1.7f);
        const int trunks = roll(kFirstSeed, 20) < 0.25f ? 2 : 1;
        for (int n = 0; n < trunks; ++n) {
            id = n;
            const float tallness = high * (n == 0 ? 4.6f : 3.3f), turn = roll(kFirstSeed, 21) * 2 * kPi + n * 2.4f, bend = roll(kFirstSeed, 22, 0.15f, 1.3f) * (1 + F()) + M() * 0.5f;
            const Vec3 way{std::sin(turn) * 0.9f, 0, std::cos(turn) * 0.35f};
            std::vector<Vec3> path;
            std::vector<float> radii;
            const int joints = 34;
            for (int i = 0; i <= joints; ++i) {
                const float t = static_cast<float>(i) / joints;
                path.push_back(way * (bend * std::pow(t, 1.7f) + n * 0.35f) + Vec3{M() * 0.5f * t * t, tallness * t - 0.05f, 0});
                // Rings where old leaves fell.
                radii.push_back(0.15f * fat * (1 - 0.4f * t) * (i % 2 ? 1.09f : 0.95f) * (1 + 0.7f * std::exp(-t * 12)));
            }
            tube(path, radii, steps(18), 2, kBark - 0.08f);
            const Vec3 crown = path.back();
            const int fronds = (fine ? 15 : 9) + static_cast<int>(roll(kThirdSeed, 1) * 7);
            const float full = roll(kThirdSeed, 2, 1.9f, 2.7f) * mix(0.9f, 1.15f, plan.height) * (1 + 0.3f * F());
            for (int i = 0; i < fronds; ++i) {
                const float around = i * kGolden + roll(kThirdSeed, 10 + i) * 0.4f, age = (i + 0.5f) / fronds;
                const float lift = mix(1.3f, mix(0.1f, -0.45f, roll(kThirdSeed, 3)), age), sag = mix(0.7f, mix(1.2f, 1.9f, roll(kThirdSeed, 4)), age), size = full * roll(kThirdSeed, 40 + i, 0.85f, 1.12f);
                const Vec3 out{std::sin(around), 0, std::cos(around)}, side{out.z, 0, -out.x};
                const auto rib = [&](float t) {
                    const float a = lift - sag * t;
                    const float flat = sag > 0.01f ? (std::sin(lift) - std::sin(a)) / sag : t, rise = sag > 0.01f ? (std::cos(a) - std::cos(lift)) / sag : 0;
                    return crown + out * (size * flat) + Vec3{M() * 0.6f * t * t * size, size * rise, 0};
                };
                std::vector<Vec3> stem;
                std::vector<float> thin;
                for (int k = 0; k <= 9; ++k) stem.push_back(rib(k / 9.0f)), thin.push_back(mix(0.035f, 0.006f, k / 9.0f));
                tube(stem, thin, 5, 3, kLeaf + 0.06f);
                const int pairs = fine ? 24 : 10;
                for (int k = 1; k <= pairs; ++k) {
                    const float t = mix(0.16f, 0.99f, static_cast<float>(k) / pairs);
                    const Vec3 root = rib(t), ahead = normalize(rib(std::min(1.0f, t + 0.02f)) - rib(t - 0.02f));
                    const float length = size * 0.27f * std::sin(std::pow(t, 0.7f) * kPi * 0.93f) + 0.05f;
                    for (const float hand : {1.0f, -1.0f}) {
                        const Vec3 y = normalize(side * hand + ahead * 0.75f + Vec3{0, -0.35f - 0.3f * age, 0}), x = normalize(ahead - y * dot(ahead, y));
                        leaf({root, x * hand, y, cross(x * hand, y)}, length, size * 0.0125f, 0.9f, 0, 0.35f, 1, 4, 4, kLeaf);
                    }
                }
            }
            for (int i = 0, nuts = static_cast<int>(roll(kFourthSeed, 200) * 6); i < nuts; ++i) {
                const float a = i * 2.1f;
                ball(crown + Vec3{std::sin(a) * 0.16f, -0.13f, std::cos(a) * 0.16f}, [](Vec3 v) { return v * 0.11f; }, 14, 10, 6, 0.25f);
            }
        }
        id = 0;
    }

    // --- Plants ----------------------------------------------------------------------------------

    // A pot, or a patch of ground. Gives back how high the soil is.
    float bed(float size, bool potted) {
        if (!potted) {
            mound(size * 2.1f, size * 0.2f, size * 0.12f, 1, kEarth);
            return size * 0.14f;
        }
        const int shape = static_cast<int>(roll(kThirdSeed, 2) * 5);
        const float h = size * roll(kThirdSeed, 3, 0.9f, 1.5f), top = size * roll(kThirdSeed, 4, 0.95f, 1.15f), foot = top * roll(kThirdSeed, 5, 0.55f, 0.95f);
        const float rim = roll(kThirdSeed, 6) < 0.6f ? 0.1f * size : 0.0f, ribs = roll(kThirdSeed, 7) < 0.3f ? 0.035f : 0.0f, facets = roll(kThirdSeed, 8) < 0.2f ? 6.0f : 0.0f;
        spun([&](float s, float t) {
            float wide = mix(foot, top, t);
            if (shape == 1) wide = mix(foot, top, std::sin(t * kPi * 0.62f) / std::sin(kPi * 0.62f));
            if (shape == 2) wide = top * (0.72f + 0.42f * std::sin(t * kPi * 0.85f + 0.2f));
            if (shape == 3) wide = foot + (top - foot) * t * t + 0.1f * size * std::sin(t * 2 * kPi);
            if (ribs > 0) wide *= 1 + ribs * std::sin(s * 2 * kPi * 20);
            if (facets > 0) wide *= std::cos(kPi / facets) / std::cos(std::fmod(s * facets, 1.0f) * 2 * kPi / facets - kPi / facets);
            return Vec3{wide, h * t, 0};
        }, ribs > 0 ? 120 : 64, 24, 1, 0);
        const float mouth = shape == 2 ? top * (0.72f + 0.42f * std::sin(kPi * 0.85f + 0.2f)) : top;
        if (rim > 0) {
            spun([&](float, float t) { return Vec3{mouth + 0.05f * size, h - rim * 1.4f + rim * 1.5f * t, 0}; }, 64, 2, 2, kTrim);
            spun([&](float, float t) { return Vec3{mixed(mouth * 0.96f, mouth + 0.05f * size, t), h - rim * 1.4f, 0}; }, 64, 1, 2, kTrim);
        }
        spun([&](float, float t) { return Vec3{mixed(mouth + (rim > 0 ? 0.05f * size : 0), mouth * 0.88f, t), h + rim * 0.1f, 0}; }, 64, 1, 2, kTrim);
        spun([&](float, float t) { return Vec3{mouth * 0.88f, h + rim * 0.1f - 0.16f * size * t, 0}; }, 64, 2, 3, 0.1f);
        spun([&](float s, float t) { return Vec3{mouth * 0.88f * (1 - t), h - 0.12f * size + 0.03f * size * std::sin(s * 40 + t * 13), 0}; }, 40, 8, 4, 0.34f);
        return h - 0.14f * size;
    }
    static float mixed(float a, float b, float t) { return mix(a, b, t); }

    void stalk(Vec3 from, Vec3 to, Vec3 bulge, float thick, int part, float tone, std::vector<Vec3>* kept = nullptr) {
        std::vector<Vec3> path;
        std::vector<float> radii;
        for (int i = 0; i <= 10; ++i) {
            const float t = i / 10.0f;
            path.push_back(from * (1 - t) + to * t + bulge * (4 * t * (1 - t)));
            radii.push_back(thick * mix(1.0f, 0.7f, t));
        }
        tube(path, radii, steps(10), part, tone);
        if (kept) *kept = path;
    }

    void flowerHead(const Frame& head, float size, int shape, int key) {
        if (shape == 0) {
            // A daisy, a sunflower, or anything between: petals around a raised middle.
            const int petals = 8 + static_cast<int>(roll(kSecondSeed, key) * 16), rows = 1 + static_cast<int>(roll(kSecondSeed, key + 1) * 2.4f);
            const float middle = size * roll(kSecondSeed, key + 2, 0.22f, 0.5f), open = roll(kSecondSeed, key + 3, 0.75f, 1.7f);
            for (int r = 0; r < rows; ++r) {
                for (int i = 0; i < petals; ++i) {
                    const float turn = 2 * kPi * (i + 0.5f * r) / petals, c = std::cos(turn), s = std::sin(turn), lift = open - r * 0.35f;
                    const Vec3 out = head.x * s + head.z * c, side = head.x * c - head.z * s;
                    const Vec3 y = normalize(out * std::sin(lift) + head.y * std::cos(lift));
                    leaf({head.origin + out * middle * 0.8f, side * -1.0f, y, cross(side * -1.0f, y)}, size * roll(kSecondSeed, key + 20 + i, 0.88f, 1.08f) * (1 - 0.15f * r), size * 2.4f / petals, 0.5f, 0.35f, roll(kSecondSeed, key + 4, 0.5f, 0.72f), 4, 7, 5 + i % 2, kPetal);
                }
            }
            at(head, [&] { ball({0, middle * 0.1f, 0}, [&](Vec3 v) { return Vec3{v.x, v.y * 0.5f, v.z} * (middle * (1 + 0.07f * std::sin(v.x * 50) * std::sin(v.z * 50))); }, 40, 24, 7, 0.28f); });
        } else if (shape == 1) {
            // A tulip: petals that close into a cup.
            for (int i = 0; i < 6; ++i) {
                const float turn = 2 * kPi * i / 6, tight = (i % 2 ? 0.9f : 1.0f) * roll(kSecondSeed, key, 0.7f, 1.05f);
                const Vec3 out = head.x * std::sin(turn) + head.z * std::cos(turn), side = head.x * std::cos(turn) - head.z * std::sin(turn);
                patch([&](float s, float t) {
                    const float a = 2 * s - 1, half = 0.62f * std::pow(std::max(0.0f, std::sin(std::pow(t, 0.75f) * kPi * 0.97f + 0.03f)), 0.6f);
                    const float round = size * 0.55f * tight * (std::sin(std::min(t * 1.25f, 1.0f) * kPi * 0.5f) * (1 - 0.3f * t * t) + 0.25f * (1 - tight) * t);
                    const float swing = a * half;
                    return head.origin + head.y * (size * 1.35f * t) + out * (std::cos(swing) * round) + side * (std::sin(swing) * round * 1.15f);
                }, 8, 12, 5 + i % 2, kPetal + 0.02f * (i % 2));
            }
        } else if (shape == 2) {
            // A rose: petals wrapped around each other, looser the further out.
            const int petals = fine ? 26 : 16;
            for (int i = 0; i < petals; ++i) {
                const float age = static_cast<float>(i) / petals, turn = i * kGolden, radius = size * mix(0.08f, 0.78f, std::pow(age, 0.9f)), tall = size * mix(0.95f, 0.5f, age * age);
                const Vec3 out = head.x * std::sin(turn) + head.z * std::cos(turn), side = head.x * std::cos(turn) - head.z * std::sin(turn);
                patch([&](float s, float t) {
                    const float a = (2 * s - 1) * mix(1.5f, 0.85f, age), lip = std::pow(t, 5.0f) * size * 0.3f * age;
                    const float round = radius * (0.35f + 0.65f * std::sin(std::min(1.0f, t * 1.3f) * kPi * 0.5f)) + lip;
                    return head.origin + head.y * (tall * t * (1 - 0.12f * std::pow(std::fabs(2 * s - 1), 3.0f)) - lip * 0.5f) + out * (std::cos(a) * round) + side * (std::sin(a) * round);
                }, 9, 9, 5 + i % 3, kPetal + 0.04f * (1 - age));
            }
        } else {
            // A lily: six petals that bend back, and threads from the middle.
            for (int i = 0; i < 6; ++i) {
                const float turn = 2 * kPi * i / 6, lift = 0.55f;
                const Vec3 out = head.x * std::sin(turn) + head.z * std::cos(turn), side = head.x * std::cos(turn) - head.z * std::sin(turn);
                const Vec3 y = normalize(out * std::sin(lift) + head.y * std::cos(lift));
                leaf({head.origin, side * -1.0f, y, cross(side * -1.0f, y)}, size * 1.45f, size * (i % 2 ? 0.26f : 0.34f), -roll(kSecondSeed, key, 1.0f, 1.9f) * -1.0f, 0.3f, 0.5f, 6, 12, 5 + i % 2, kPetal);
                const Vec3 tip = head.origin + head.y * size * 0.95f + out * size * 0.28f;
                stalk(head.origin, tip, {}, size * 0.018f, 7, 0.1f);
                ball(tip, [&](Vec3 v) { return v * (size * 0.05f); }, 8, 6, 8, 0.35f);
            }
        }
    }

    void buildPlant() {
        const int kind = type(7);
        const float high = mix(0.7f, 1.45f, plan.height);
        const bool potted = kind != 3 && kind != 7 ? roll(kThirdSeed, 1) < 0.62f : false;
        const float sway = M() * 0.6f * (roll(kFirstSeed, 2) < 0.5f ? -1.0f : 1.0f);
        const float soil = bed(1.0f, potted);
        if (kind == 1) {
            cactus(soil, high, sway);
        } else if (kind == 2) {
            const int shape = static_cast<int>(roll(kFirstSeed, 3) * 4), stems = 1 + static_cast<int>(roll(kFirstSeed, 4) * 5);
            for (int i = 0; i < stems; ++i) {
                const float turn = i * kGolden + roll(kFirstSeed, 5) * 6, out = stems == 1 ? 0.0f : 0.45f, tallness = high * roll(kFirstSeed, 10 + i, 2.2f, 3.6f);
                const Vec3 foot{std::sin(turn) * out * 0.5f, soil, std::cos(turn) * out * 0.5f};
                const Vec3 top{std::sin(turn) * (out * 1.8f + F() * 0.6f) + sway * tallness * 0.4f, soil + tallness, std::cos(turn) * out * 1.8f};
                const Vec3 bow{-std::sin(turn) * 0.25f + (roll(kFirstSeed, 20 + i) - 0.5f) * (0.3f + F()), 0, 0.2f * (roll(kFirstSeed, 30 + i) - 0.5f)};
                std::vector<Vec3> path;
                stalk(foot, top, bow, 0.05f, 2, kLeaf + 0.05f, &path);
                Vec3 way = normalize(path[10] - path[9]);
                // Flowers look toward you, a little.
                way = normalize(way + Vec3{0.2f * (roll(kFirstSeed, 40 + i) - 0.5f), 0, shape == 1 ? 0.1f : 0.85f});
                paint = i % 4;
                flowerHead(standing(top, way, roll(kFirstSeed, 50 + i) * 6), roll(kFirstSeed, 60, 0.55f, 0.95f) * (1 + 0.6f * F()) * roll(kFirstSeed, 70 + i, 0.8f, 1.1f), shape, 100);
                paint = 0;
                const int leaves = 2 + static_cast<int>(roll(kSecondSeed, 5) * 4);
                for (int k = 0; k < leaves; ++k) {
                    const int spot = 1 + k * 6 / leaves;
                    const float round = turn + k * 2.6f;
                    const Vec3 y = normalize({std::sin(round), 0.75f, std::cos(round)}), x = normalize(cross(y, Vec3{0, 1, 0}));
                    leaf({path[spot], x, y, cross(x, y)}, roll(kSecondSeed, 80 + k, 0.8f, 1.5f) * (shape == 1 ? 1.5f : 1.0f), shape == 1 ? 0.14f : 0.24f, 0.9f, 0.4f, 0.42f, 6, 10, 4, kLeaf);
                }
            }
        } else if (kind == 3) {
            const int count = 3 + static_cast<int>(roll(kFirstSeed, 4) * 7), cap = static_cast<int>(roll(kFirstSeed, 5) * 4);
            for (int i = 0; i < count; ++i) {
                const float turn = i * kGolden + roll(kFirstSeed, 6), out = i == 0 ? 0.0f : 0.5f + 0.8f * std::sqrt(static_cast<float>(i) / count);
                const float size = (i == 0 ? 1.0f : roll(kFirstSeed, 10 + i, 0.3f, 0.75f)), tallness = size * high * 2.1f * (1 + F() * roll(kFirstSeed, 30 + i));
                const Vec3 foot{std::sin(turn) * out, soil - 0.1f, std::cos(turn) * out}, top = foot + Vec3{std::sin(turn) * 0.25f * size + sway * tallness * 0.4f, tallness, std::cos(turn) * 0.25f * size};
                const float wide = size * roll(kFirstSeed, 50 + i, 0.75f, 1.05f) * (1 + 0.35f * F()), stem = size * roll(kSecondSeed, 7, 0.13f, 0.28f);
                paint = 1 + i;
                std::vector<Vec3> path;
                std::vector<float> radii;
                for (int k = 0; k <= 12; ++k) {
                    const float t = k / 12.0f;
                    path.push_back(foot * (1 - t) + top * t + Vec3{0.12f * size * std::sin(t * kPi), 0, 0});
                    radii.push_back(stem * (1 + 0.7f * std::exp(-t * 6) - 0.25f * t));
                }
                tube(path, radii, steps(20), 2, 0.0f, 0.08f);
                at(standing(top, path[12] - path[11] + Vec3{0.15f * (roll(kSecondSeed, 60 + i) - 0.5f), 0, 0.1f}), [&] {
                    // The cap's side, from its rim up to its top.
                    const auto side = [&](float t) {
                        const float a = t * kPi * 0.5f;
                        if (cap == 1) return Vec3{wide * (0.55f * (1 - t) + 0.55f * std::pow(1 - t, 4.0f)), wide * 1.25f * std::pow(t, 1.25f), 0};
                        if (cap == 2) return Vec3{wide * 1.2f * std::cos(a), wide * 0.3f * std::sin(a) + 0.12f * wide * std::exp(-9 * (1 - t) * (1 - t)), 0};
                        if (cap == 3) return Vec3{wide * (0.58f * std::pow(std::max(0.0f, std::cos(a)), 0.55f) + 0.28f * std::pow(1 - t, 7.0f)), wide * 1.15f * std::sin(a), 0};
                        return Vec3{wide * std::cos(a), wide * 0.55f * std::sin(a), 0};
                    };
                    spun([&](float s, float t) {
                        Vec3 p = side(t);
                        p.x *= 1 + 0.04f * std::sin(s * 6 * kPi + i) * (1 - t);
                        p.y += wide * 0.05f * std::sin(s * 4 * kPi + i * 2) * std::pow(1 - t, 3.0f);
                        return p;
                    }, 56, 22, 3, 0.1f);
                    // Gills, under it.
                    spun([&](float s, float t) {
                        const float out = mix(stem * 0.6f, side(0).x, t), fold = std::sin(s * 2 * kPi * 30);
                        return Vec3{out, wide * (0.05f * std::sin(s * 4 * kPi + i * 2) * t * t * t - 0.02f * (1 - t) + 0.016f * fold * std::sin(t * kPi)), 0};
                    }, fine ? 180 : 60, 5, 4, 0.16f);
                    const int spots = roll(kSecondSeed, 8) < 0.55f ? 11 : 0;
                    for (int k = 0; k < spots; ++k) {
                        const float t = std::sqrt((k + 0.5f) / spots), a = k * kGolden;
                        const Vec3 p = side(1 - 0.8f * t), q = side(1 - 0.8f * t + 0.02f);
                        const Vec3 up = normalize({p.y < q.y ? q.y - p.y : 0.0f, std::max(1e-3f, p.x - q.x), 0});
                        const Vec3 out{std::sin(a), 0, std::cos(a)};
                        at(standing(out * p.x + Vec3{0, p.y, 0}, out * up.x + Vec3{0, up.y, 0}), [&] {
                            ball({}, [&](Vec3 v) { return Vec3{v.x, v.y * 0.4f, v.z} * (wide * mix(0.13f, 0.07f, t)); }, 12, 8, 5, -0.04f);
                        });
                    }
                });
            }
            paint = 0;
        } else if (kind == 4) {
            // A fern: fronds that uncoil from one middle, each made of leaflets.
            const int fronds = (fine ? 11 : 7) + static_cast<int>(roll(kSecondSeed, 1) * 8);
            for (int i = 0; i < fronds; ++i) {
                const float turn = i * kGolden + roll(kSecondSeed, 10 + i) * 0.5f, age = (i + 0.5f) / fronds, size = high * roll(kSecondSeed, 40 + i, 2.0f, 3.0f);
                const float lift = mix(1.45f, 0.75f, age), sag = mix(1.3f, 2.1f, age) * (1 + 0.8f * F() * roll(kSecondSeed, 70 + i));
                const Vec3 out{std::sin(turn), 0, std::cos(turn)}, side{out.z, 0, -out.x};
                const auto rib = [&](float t) {
                    const float a = lift - sag * t;
                    return Vec3{0, soil, 0} + out * (0.12f + size * (std::sin(lift) - std::sin(a)) / sag) + Vec3{sway * t * t * size * 0.4f, size * (std::cos(a) - std::cos(lift)) / sag, 0};
                };
                std::vector<Vec3> stem;
                std::vector<float> thin;
                for (int k = 0; k <= 12; ++k) stem.push_back(rib(k / 12.0f)), thin.push_back(mix(0.035f, 0.005f, k / 12.0f));
                tube(stem, thin, 6, 2, kLeaf + 0.1f);
                const int pairs = fine ? 24 : 12;
                for (int k = 1; k <= pairs; ++k) {
                    const float t = mix(0.1f, 0.99f, static_cast<float>(k) / pairs);
                    const Vec3 root = rib(t), ahead = normalize(rib(std::min(1.0f, t + 0.02f)) - rib(t - 0.02f));
                    const float length = size * 0.27f * std::pow(1 - t, 0.75f) * ease(0.0f, 0.25f, t) + 0.03f;
                    for (const float hand : {1.0f, -1.0f}) {
                        const Vec3 y = normalize(side * hand + ahead * 0.45f), x = normalize(ahead - y * dot(ahead, y));
                        leaf({root, x * hand, y, cross(x * hand, y)}, length, size * 0.0165f, 0.5f, 0.2f, 0.3f, 2, fine ? 7 : 4, 4, kLeaf, 0.3f);
                    }
                }
            }
        } else if (kind == 5) {
            // A succulent: thick leaves in a spiral, upright in the middle.
            const int leaves = (fine ? 34 : 20) + static_cast<int>(roll(kSecondSeed, 1) * 26);
            const float longer = roll(kSecondSeed, 2, 0.85f, 2.0f) * high * (1 + 0.5f * F()), wide = roll(kSecondSeed, 3, 0.16f, 0.34f), widest = roll(kSecondSeed, 4, 0.4f, 0.78f), cup = roll(kSecondSeed, 5, -0.25f, 0.3f);
            for (int i = 0; i < leaves; ++i) {
                const float age = (i + 0.5f) / leaves, turn = i * kGolden, tilt = mix(0.12f, 1.5f, std::pow(age, 0.75f));
                const Vec3 out{std::sin(turn), 0, std::cos(turn)};
                const Vec3 y = normalize(out * std::sin(tilt) + Vec3{sway * 0.3f, std::cos(tilt), 0}), x = normalize(Vec3{out.z, 0, -out.x}) * -1.0f;
                const float size = longer * mix(0.4f, 1.0f, std::sqrt(age));
                pod({Vec3{0, soil + 0.28f * (1 - age), 0} + out * (0.2f * age), x, y, cross(x, y)}, size, wide * mix(0.5f, 1.0f, age), wide * 0.34f * mix(0.6f, 1.0f, age), cup, widest, steps(14), steps(14), 4 + i % 3, kLeaf - 0.06f + 0.04f * (i % 2));
            }
        } else if (kind == 6) {
            // Big leaves on long stalks. Some are cut in from the edge.
            const int leaves = 5 + static_cast<int>(roll(kSecondSeed, 1) * 8);
            const float cuts = roll(kSecondSeed, 2) < 0.5f ? roll(kSecondSeed, 3, 0.35f, 0.7f) : 0.0f, wide = roll(kSecondSeed, 4, 0.34f, 0.8f), heart = roll(kSecondSeed, 5);
            for (int i = 0; i < leaves; ++i) {
                const float turn = i * kGolden + roll(kSecondSeed, 10 + i) * 0.5f, age = (i + 0.5f) / leaves, tallness = high * mix(2.9f, 1.0f, age) * roll(kSecondSeed, 30 + i, 0.85f, 1.1f);
                const Vec3 out{std::sin(turn), 0, std::cos(turn)}, foot{out.x * 0.12f, soil, out.z * 0.12f};
                const Vec3 top = foot + out * mix(0.45f, 1.35f, age) + Vec3{sway * tallness * 0.35f, tallness, 0};
                stalk(foot, top, out * -0.2f, 0.045f, 2, kLeaf + 0.06f);
                const float size = roll(kSecondSeed, 50 + i, 1.1f, 1.7f) * (1 + 0.5f * F()), dip = mix(0.5f, -0.35f, age);
                const Vec3 y = normalize(out + Vec3{0, dip, 0}), side = normalize(cross(y, Vec3{0, 1, 0})), face = cross(side, y);
                patch([&](float s, float t) {
                    const float a = 2 * s - 1, bend = 1.1f * t;
                    float half = wide * size * 0.62f * std::pow(std::max(0.0f, std::sin(std::pow(mix(0.02f, 1.0f, t), 0.62f) * kPi)), 0.7f);
                    const float back = heart * 0.22f * size * std::pow(std::fabs(a), 1.5f) * (1 - t) * (1 - t);
                    if (cuts > 0) half *= 1 - cuts * ease(0.55f, 1.0f, std::fabs(std::sin(t * kPi * 5.0f + 0.5f)) * (1 - ease(0.75f, 1.0f, t))) * std::fabs(a);
                    const float wave = 0.035f * size * std::sin(t * 17 + (a > 0 ? 0 : 1.5f)) * a * a;
                    return top + y * (size * std::sin(bend) / 1.1f - back) - face * (size * (1 - std::cos(bend)) / 1.1f) + side * (a * half) + face * (0.28f * half * std::fabs(a) + wave);
                }, fine ? 16 : 10, fine ? 40 : 20, 4, kLeaf);
                std::vector<Vec3> rib;
                std::vector<float> thin;
                for (int k = 0; k <= 8; ++k) {
                    const float t = k / 8.0f, bend = 1.1f * t;
                    rib.push_back(top + y * (size * std::sin(bend) / 1.1f) - face * (size * (1 - std::cos(bend)) / 1.1f));
                    thin.push_back(mix(0.03f, 0.004f, t));
                }
                tube(rib, thin, 6, 5, kLeaf - 0.05f);
            }
        } else {
            // Bamboo: jointed canes with sprays of narrow leaves.
            const int canes = 4 + static_cast<int>(roll(kFirstSeed, 4) * 6);
            for (int i = 0; i < canes; ++i) {
                const float turn = i * kGolden, out = 0.95f * std::sqrt((i + 0.4f) / canes), tallness = high * roll(kFirstSeed, 10 + i, 3.0f, 5.4f), thick = roll(kFirstSeed, 30 + i, 0.07f, 0.13f) * (1 + F());
                const Vec3 foot{std::sin(turn) * out, soil - 0.1f, std::cos(turn) * out};
                const Vec3 lean{(roll(kFirstSeed, 50 + i) - 0.5f) * 0.25f + sway * 0.5f, 1, (roll(kFirstSeed, 70 + i) - 0.5f) * 0.25f};
                const int joints = 7 + static_cast<int>(roll(kFirstSeed, 90 + i) * 4);
                std::vector<Vec3> path;
                std::vector<float> radii;
                const auto cane = [&](float t) { return foot + lean * (tallness * t) + Vec3{sway * tallness * 0.35f * t * t, 0, 0}; };
                for (int k = 0; k < joints; ++k) {
                    for (const float f : {0.0f, 0.04f, 0.1f, 0.9f}) path.push_back(cane((k + f) / joints)), radii.push_back(thick * (1 - 0.45f * (k + f) / joints) * (f == 0.04f ? 1.22f : 1.0f));
                }
                paint = i % 5;
                tube(path, radii, steps(16), 2, 0.05f);
                for (int k = joints / 2; k <= joints; ++k) {
                    for (int n = 0; n < (fine ? 6 : 3); ++n) {
                        const int key = 200 + i * 100 + k * 8 + n;
                        const float round = roll(kSecondSeed, key) * 2 * kPi;
                        const Vec3 y = normalize({std::sin(round) + sway, roll(kSecondSeed, key + 2000, -0.5f, 0.55f), std::cos(round)}), x = normalize(cross(y, Vec3{0, 1, 0}));
                        leaf({cane(static_cast<float>(k) / joints), x, y, cross(x, y)}, roll(kSecondSeed, key + 4000, 0.6f, 1.15f), 0.07f, 0.9f, 0.3f, 0.3f, 2, 7, 4, kLeaf);
                    }
                }
            }
            paint = 0;
        }
    }

    void cactus(float soil, float high, float sway) {
        const int shape = static_cast<int>(roll(kFirstSeed, 3) * 3);
        const int ribs = 9 + static_cast<int>(roll(kSecondSeed, 1) * 9);
        const auto spines = [&](Vec3 p, Vec3 out, float size) {
            for (int k = 0; k < 3; ++k) {
                const Vec3 way = normalize(out + Vec3{0.6f * std::sin(k * 2.1f), 0.5f * std::cos(k * 2.1f), 0.3f * std::sin(k * 4.0f)});
                tube({p, p + way * size}, {size * 0.05f, 0.0f}, 4, 6, -0.05f);
            }
        };
        const auto column = [&](const std::vector<Vec3>& path, const std::vector<float>& radii, bool pricked) {
            const int last = static_cast<int>(path.size()) - 1;
            patch([&](float s, float t) {
                // The same tube for every rib, rounded off at its end.
                const float spot = t * last;
                const int i = std::min(static_cast<int>(spot), last - 1);
                const Vec3 way = normalize(path[i + 1] - path[i]), middle = path[i] * (1 - spot + i) + path[i + 1] * (spot - i);
                const Frame f = standing(middle, way);
                const float turn = s * 2 * kPi, radius = mix(radii[i], radii[i + 1], spot - i) * (1 + 0.13f * std::fabs(std::sin(turn * ribs * 0.5f)) - 0.09f);
                return f.origin + f.x * (std::sin(turn) * radius) + f.z * (std::cos(turn) * radius);
            }, ribs * (fine ? 8 : 4), last, 4, kLeaf);
            if (!pricked || !fine) return;
            for (int r = 0; r < ribs; ++r) {
                for (int i = 1; i < last; i += 2) {
                    const Frame f = standing(path[i], path[std::min(i + 1, last)] - path[i - 1]);
                    const float turn = (r + 0.5f) * 2 * kPi / ribs;
                    const Vec3 out = f.x * std::sin(turn) + f.z * std::cos(turn);
                    spines(path[i] + out * (radii[i] * 1.03f), out, 0.14f);
                }
            }
        };
        if (shape == 0) {
            // A tall one, with arms that turn up.
            const float tallness = high * roll(kFirstSeed, 4, 2.8f, 3.9f), thick = roll(kFirstSeed, 5, 0.34f, 0.46f);
            const auto rounded = [&](float t, float wide) { return wide * (0.86f + 0.14f * std::sin(t * kPi)) * std::sqrt(std::max(0.0f, 1 - std::pow(std::max(0.0f, (t - 0.86f) / 0.14f), 2.0f))); };
            std::vector<Vec3> path;
            std::vector<float> radii;
            const auto spine = [&](float t) { return Vec3{sway * tallness * 0.35f * t * t + F() * 0.35f * std::sin(t * 6), soil - 0.1f + tallness * t, 0}; };
            for (int i = 0; i <= 22; ++i) path.push_back(spine(i / 22.0f)), radii.push_back(rounded(i / 22.0f, thick));
            column(path, radii, true);
            const int arms = static_cast<int>(roll(kFirstSeed, 6) * 4 + F() * 2);
            for (int a = 0; a < arms; ++a) {
                const float from = roll(kFirstSeed, 10 + a, 0.3f, 0.6f), turn = (a % 2 ? kPi * 1.5f : kPi * 0.5f) + roll(kFirstSeed, 20 + a, -0.6f, 0.6f), rise = tallness * roll(kFirstSeed, 30 + a, 0.18f, 0.42f), wide = thick * 0.62f;
                const Vec3 root = spine(from), out{std::sin(turn), 0, std::cos(turn)};
                std::vector<Vec3> bow;
                std::vector<float> round;
                for (int i = 0; i <= 18; ++i) {
                    const float t = i / 18.0f, corner = std::min(t / 0.45f, 1.0f) * kPi * 0.5f;
                    bow.push_back(root + out * (thick * 0.5f + 0.62f * std::sin(corner)) + Vec3{0, 0.5f * (1 - std::cos(corner)) + rise * std::max(0.0f, (t - 0.45f) / 0.55f), 0});
                    round.push_back(rounded(t, wide));
                }
                paint = a + 1;
                column(bow, round, true);
                paint = 0;
            }
        } else if (shape == 1) {
            // Barrels.
            const int count = 1 + static_cast<int>(roll(kFirstSeed, 4) * 4);
            for (int n = 0; n < count; ++n) {
                const float size = n == 0 ? 0.8f : roll(kFirstSeed, 10 + n, 0.3f, 0.52f), turn = n * 2.2f, out = n == 0 ? 0.0f : 0.72f + size * 0.3f, h = size * mix(1.3f, 2.4f, plan.height) * (1 + F());
                std::vector<Vec3> path;
                std::vector<float> radii;
                for (int i = 0; i <= 16; ++i) {
                    const float t = i / 16.0f;
                    path.push_back({std::sin(turn) * out + sway * h * 0.3f * t * t, soil - 0.08f + h * (1 - std::cos(t * kPi)) * 0.5f, std::cos(turn) * out});
                    radii.push_back(size * std::pow(std::max(0.0f, std::sin(mix(0.18f, 1.0f, t) * kPi)), 0.6f));
                }
                paint = n;
                column(path, radii, true);
                flowerHead(standing(path.back() + Vec3{0, 0.02f, 0}, {0, 1, 0.3f}), size * 0.45f, 0, 300 + n * 50);
            }
            paint = 0;
        } else {
            // Prickly pear: pads that grow from the edges of others.
            const std::function<void(const Frame&, float, int, int)> pad = [&](const Frame& from, float size, int level, int key) {
                paint = key % 14;
                pod(from, size, size * 0.42f, size * 0.1f, 0, 0.58f, steps(30), steps(22), 4, kLeaf);
                if (fine) {
                    for (int k = 0; k < 16; ++k) {
                        const float a = k * kGolden, r = 0.33f * std::sqrt((k + 0.5f) / 16);
                        for (const float face : {1.0f, -1.0f}) {
                            const Vec3 p = from.origin + from.y * (size * (0.56f + r * std::cos(a) * 1.15f)) + from.x * (size * r * std::sin(a)) + from.z * (face * size * 0.088f);
                            tube({p, p + from.z * (face * size * 0.1f) + from.y * (size * 0.03f)}, {size * 0.008f, 0}, 4, 6, -0.05f);
                        }
                    }
                }
                if (level >= 3) return;
                const int more = level == 0 ? 2 + static_cast<int>(roll(kSecondSeed, key) * 2) : static_cast<int>(roll(kSecondSeed, key) * 2.9f);
                for (int i = 0; i < more; ++i) {
                    const float side = more == 1 ? (roll(kSecondSeed, key + 40) - 0.5f) * 1.2f : mix(-0.85f, 0.85f, static_cast<float>(i) / (more - 1)) + 0.2f * (roll(kSecondSeed, key + 50 + i) - 0.5f);
                    const Vec3 y = normalize(from.y * std::cos(side) + from.x * std::sin(side) + from.z * (0.5f * (roll(kSecondSeed, key + 60 + i) - 0.5f)) + Vec3{sway * 0.2f, 0.1f, 0});
                    const Vec3 x = normalize(from.x - y * dot(from.x, y) + from.z * (0.7f * (roll(kSecondSeed, key + 70 + i) - 0.5f)));
                    const Vec3 flat = normalize(x - y * dot(x, y));
                    pad({from.origin + from.y * (size * (0.58f + 0.36f * std::cos(side))) + from.x * (size * 0.4f * std::sin(side)), flat, y, cross(flat, y)}, size * roll(kSecondSeed, key + 80 + i, 0.62f, 0.85f), level + 1, key * 3 + i + 1);
                }
            };
            pad(standing({0, soil - 0.1f, 0}, {sway * 0.3f, 1, 0}, 0.3f), high * 1.5f * (1 + 0.3f * F()), 0, 1);
            paint = 0;
        }
    }

    // --- Lakes -----------------------------------------------------------------------------------

    void smallPine(Vec3 foot, float size, int key) {
        const float lean = M() * 0.2f;
        const int rings = fine ? 7 : 5;
        tube({foot, foot + Vec3{lean * size * 0.3f, size * 0.3f, 0}}, {size * 0.035f, size * 0.03f}, 7, 6, kBark);
        for (int r = 0; r < rings; ++r) {
            const float t = static_cast<float>(r) / rings, wide = size * 0.21f * (1 - t * 0.9f) * roll(kThirdSeed, key + r, 0.85f, 1.15f), y = size * mix(0.14f, 0.82f, t), spin = roll(kThirdSeed, key + 20 + r);
            patch([&](float s, float u) {
                const float turn = s * 2 * kPi, jag = 1 + 0.2f * std::cos(s * 2 * kPi * 9 + spin * 6) * (1 - u);
                return foot + Vec3{std::sin(turn) * wide * (1 - u) * jag + lean * (y + u * size * 0.3f), y + size * 0.27f * u - 0.03f * size * jag * (1 - u), std::cos(turn) * wide * (1 - u) * jag};
            }, 18, 3, 7, kLeaf);
        }
    }

    void buildLake() {
        const int kind = type(6);
        constexpr float kHalf = 30.0f;
        cell = 2.0f;
        const uint32_t shore = seedOf(kFirstSeed, 2), rise = seedOf(kSecondSeed, 2);
        const float high = mix(3.0f, 22.0f, plan.height) * roll(kSecondSeed, 3, 0.8f, 1.2f) * (1 + 0.8f * F());
        const float bends = roll(kFirstSeed, 3, 0.25f, 0.62f), wideX = roll(kFirstSeed, 4, 15.0f, 21.0f) * (kind == 2 ? 0.72f : 1.0f), wideZ = roll(kFirstSeed, 5, 10.0f, 15.0f) * (kind == 2 ? 0.75f : 1.0f);
        const float midZ = kind == 4 ? 4.0f : 2.0f, phase = roll(kFirstSeed, 6) * 6, bendy = roll(kFirstSeed, 7, 6.0f, 11.0f);
        const float isleX = roll(kFirstSeed, 8, -0.35f, 0.35f) * wideX, isleZ = midZ + roll(kFirstSeed, 9, -0.25f, 0.2f) * wideZ, isle = roll(kFirstSeed, 10, 3.2f, 5.5f);
        const float fallX = roll(kFirstSeed, 11, -6.0f, 6.0f), cliff = mix(7.0f, 15.0f, plan.height) * (1 + 0.6f * F());
        // How far past the water's edge a spot is, in meters: below zero it's under water.
        const auto dry = [&](float x, float z) {
            const Vec3 p{x * 0.07f, 0, z * 0.07f};
            const float wander = noise3(p, shore) * bends + noise3(p * 2.7f, shore + 1) * bends * 0.3f;
            if (kind == 5) return (std::fabs(x - bendy * std::sin(z * 0.085f + phase)) - 5.5f * (1 + 0.5f * wander)) * 0.8f;
            if (kind == 6) return (x * std::cos(phase * 0.12f) * 0.55f - z * 0.9f - 2.0f) + wander * 9.0f;
            const float u = x / wideX, v = (z - midZ) / wideZ;
            float far = (std::sqrt(u * u + v * v) - 1 - wander * 0.55f) * std::min(wideX, wideZ);
            if (kind == 3) far = std::max(far, (isle * (1 + 0.5f * wander) - std::sqrt((x - isleX) * (x - isleX) + (z - isleZ) * (z - isleZ))));
            return far;
        };
        const auto land = [&](float x, float z) {
            const float off = dry(x, z);
            if (off < 0) return std::max(-2.2f, off * 0.45f);
            const Vec3 p{x * 0.06f, 0, z * 0.06f};
            float y = 1.5f * (1 - std::exp(-off * 0.45f)) + off * 0.05f + 0.9f * (noise3(p * 1.9f, rise) + 0.5f) * ease(0, 6, off);
            const float back = ease(4.0f, -24.0f, z) * ease(0.5f, 11.0f, off) * (kind == 2 ? 0.25f : kind == 6 ? 0.6f : 1.0f);
            float ridges = 0, size = 1;
            for (int i = 0; i < 4; ++i) {
                const float ridge = 1 - std::fabs(noise3(p * (0.75f * std::pow(2.0f, static_cast<float>(i))) + Vec3{i * 7.0f, 0, 0}, rise + 5 + static_cast<uint32_t>(i)));
                ridges += ridge * ridge * size, size *= 0.45f;
            }
            y += back * high * std::pow(ridges * 0.62f, 1.6f);
            if (kind == 4) y += cliff * ease(0.3f, 4.2f, off) * ease(-2.0f, -8.0f, z - midZ + wideZ * 0.45f + 1.5f * noise3({x * 0.2f, 0, 0}, rise + 9)) * mix(1.0f, 0.8f, std::exp(-(x - fallX) * (x - fallX) * 0.4f));
            if (kind == 6) y += 5.0f * high * 0.12f * ease(1.5f, 6.0f, off + 2.5f * noise3(p * 1.5f, rise + 8));
            return y;
        };
        const int grid = fine ? 150 : 84;
        patch([&](float s, float t) {
            const float x = mix(-kHalf, kHalf, s), z = mix(kHalf, -kHalf, t);
            return Vec3{x, land(x, z), z};
        }, grid, grid, 9, 0.03f);
        const Vec3 corners[5] = {{-kHalf, 0, kHalf}, {kHalf, 0, kHalf}, {kHalf, 0, -kHalf}, {-kHalf, 0, -kHalf}, {-kHalf, 0, kHalf}};
        constexpr float kFloor = -3.6f;
        for (int i = 0; i < 4; ++i) {
            patch([&](float s, float t) {
                const float x = mix(corners[i].x, corners[i + 1].x, s), z = mix(corners[i].z, corners[i + 1].z, s);
                return Vec3{x, mix(kFloor, land(x, z), t), z};
            }, grid, 3, 8, 0.1f);
        }
        // The water, with a few waves where the wind or a fall stirs it.
        const float waves = 0.05f + 0.35f * M() + (kind == 6 ? 0.18f : 0.0f);
        const auto water = [&](float x, float z) {
            float y = waves * 0.5f * (std::sin(x * 0.35f + z * 0.9f + 1.5f * noise3({x * 0.1f, 0, z * 0.1f}, 4)) + 0.6f * std::sin(x * 0.7f - z * 1.3f));
            if (kind == 4) {
                const float far = std::sqrt((x - fallX) * (x - fallX) + (z - midZ + wideZ * 0.6f) * (z - midZ + wideZ * 0.6f));
                y += 0.22f * std::sin(far * 1.9f) * std::exp(-far * 0.2f);
            }
            return y;
        };
        patch([&](float s, float t) {
            const float x = mix(-kHalf, kHalf, s) * 0.999f, z = mix(kHalf, -kHalf, t) * 0.999f;
            return Vec3{x, water(x, z), z};
        }, grid * 2 / 3, grid * 2 / 3, 10, kWater);
        for (int i = 0; i < 4; ++i) {
            patch([&](float s, float t) {
                const float x = mix(corners[i].x, corners[i + 1].x, s) * 0.999f, z = mix(corners[i].z, corners[i + 1].z, s) * 0.999f;
                return Vec3{x, mix(kFloor, water(x, z), t), z};
            }, grid * 2 / 3, 1, 11, kWater + 0.06f);
        }
        if (kind == 4) {
            // The fall: strands of water off the lip of the cliff.
            float lip = midZ;
            while (lip > -kHalf + 1 && land(fallX, lip) < cliff * 0.62f) lip -= 0.25f;
            float foot = lip;
            while (foot < kHalf && dry(fallX, foot) > 0) foot += 0.25f;
            const float top = land(fallX, lip - 0.8f) + 0.25f, wide = roll(kFirstSeed, 12, 1.1f, 2.6f);
            patch([&](float s, float t) {
                const float a = 2 * s - 1, x = fallX + a * wide * (1 + 0.25f * t);
                const float strand = 0.16f * std::sin(s * 34 + noise3({s * 9, t * 2.5f, 0}, 3) * 2.5f) * ease(0, 0.2f, t);
                const float out = mix(lip - 1.6f, foot + 0.5f, ease(0, 0.35f, t) * 0.75f + 0.25f * t);
                return Vec3{x, t < 0.12f ? top : mix(top, 0.0f, std::pow((t - 0.12f) / 0.88f, 1.5f)), out + strand + 0.35f * (1 - a * a)};
            }, 60, 40, 12, 0.05f);
            for (int i = 0; i < 9; ++i) {
                const float x = fallX + roll(kFourthSeed, 400 + i, -1.3f, 1.3f) * wide, size = roll(kFourthSeed, 420 + i, 0.35f, 0.9f);
                clumpOfFoam({x, 0.05f, foot + roll(kFourthSeed, 440 + i, 0.2f, 1.7f)}, size, static_cast<uint32_t>(i));
            }
        }

        // Rocks at the water's edge, and trees where the ground is dry and not too steep.
        const auto spot = [&](ScenePart part, int key, float low, float up, Vec3& found) {
            for (int k = 0; k < 14; ++k) {
                const float x = roll(part, key + k * 2, -0.94f, 0.94f) * kHalf, z = roll(part, key + k * 2 + 1, -0.9f, 0.94f) * kHalf, off = dry(x, z);
                if (off < low || off > up) continue;
                found = {x, land(x, z), z};
                if (std::fabs(land(x + 0.7f, z) - found.y) + std::fabs(land(x, z + 0.7f) - found.y) < 1.1f) return true;
            }
            return false;
        };
        Vec3 found;
        const int rocks = 7 + static_cast<int>(roll(kFourthSeed, 5) * 13);
        for (int i = 0; i < rocks; ++i) {
            if (!spot(kFourthSeed, 500 + i * 30, -1.2f, 1.0f, found)) continue;
            const float size = 0.45f + 1.7f * std::pow(roll(kFourthSeed, 1200 + i), 2.2f) * (1 + F());
            stone({found.x, std::max(found.y, -0.3f) + size * 0.15f, found.z}, {size * 1.2f, size * 0.85f, size}, {0.75f, 0, 0.5f, 13}, kFourthSeed, 1300 + i, 30, 18, 13, kRock);
        }
        const int trees = 18 + static_cast<int>(roll(kThirdSeed, 1) * 62);
        const float pines = kind == 1 || kind == 4 ? 0.85f : roll(kThirdSeed, 2);
        for (int i = 0; i < trees; ++i) {
            if (!spot(kThirdSeed, 1000 + i * 30, 1.2f, 15.0f, found)) continue;
            if (found.y > high * 0.6f + 5 || (found.z > 15 && std::fabs(found.x) < 14)) continue;
            const float size = roll(kThirdSeed, 20 + i, 3.0f, 5.6f) * (1 + 0.5f * F() * roll(kThirdSeed, 190 + i));
            if (roll(kThirdSeed, 350 + i) < pines) smallPine(found - Vec3{0, 0.15f, 0}, size, 3000 + i * 50);
            else tree(found.x, found.y - 0.15f, found.z, size * 0.9f, 2000 + i * 50);
        }
        const int reeds = kind == 6 ? 0 : static_cast<int>(roll(kFourthSeed, 6) * 14) + (kind == 2 ? 8 : 0);
        for (int i = 0; i < reeds; ++i) {
            if (!spot(kFourthSeed, 2000 + i * 30, -1.0f, 0.4f, found)) continue;
            tuft({found.x, std::max(-0.1f, found.y), found.z}, roll(kFourthSeed, 2700 + i, 1.2f, 2.3f), fine ? 15 : 8, 2800 + i, 14, kLeaf, M() * 0.4f);
        }
        const int lilies = kind == 2 ? 14 : kind == 6 || kind == 4 ? 0 : static_cast<int>(roll(kFourthSeed, 7) * 9);
        for (int i = 0; i < lilies; ++i) {
            if (!spot(kFourthSeed, 3000 + i * 30, -4.5f, -1.0f, found)) continue;
            const float size = roll(kFourthSeed, 3600 + i, 0.4f, 0.85f), turn = roll(kFourthSeed, 3700 + i);
            patch([&](float s, float t) {
                const float a = (turn + 0.06f + s * 0.88f) * 2 * kPi;
                return Vec3{found.x + std::sin(a) * size * (1 - t), water(found.x, found.z) + 0.1f, found.z + std::cos(a) * size * (1 - t)};
            }, 20, 2, 7, kLeaf);
            if (i % 4 == 0) {
                cell = 1;
                flowerHead(standing({found.x, water(found.x, found.z) + 0.12f, found.z}, {0, 1, 0}), 0.42f, 0, 3900);
            }
        }
        if (roll(kFourthSeed, 8) < 0.55f && kind != 4) dock(dry, land, water);
        else if (kind != 4) {
            for (int k = 0; k < 20; ++k) {
                const float x = roll(kFourthSeed, 4100 + k, -0.6f, 0.6f) * kHalf, z = roll(kFourthSeed, 4130 + k, -0.1f, 0.75f) * kHalf;
                if (dry(x, z) < -2.6f) {
                    boat({x, water(x, z), z}, roll(kFourthSeed, 4160) * 6);
                    break;
                }
            }
        }
    }

    void clumpOfFoam(Vec3 at, float size, uint32_t seed) {
        ball(at, [&](Vec3 way) { return Vec3{way.x, way.y * 0.5f, way.z} * (size * (0.8f + 0.25f * noise3(way * 2.6f, seed + 40))); }, 16, 10, 12, 0.0f);
    }

    template <typename Dry, typename Land, typename Water>
    void dock(const Dry& dry, const Land& land, const Water& water) {
        // From the shore nearest to you, toward the middle.
        float x = 0, z = 0;
        bool found = false;
        for (int k = 0; k < 30 && !found; ++k) {
            x = roll(kFourthSeed, 4200 + k, -0.45f, 0.45f) * 30;
            for (z = 27; z > -6 && !found; z -= 0.4f) found = dry(x, z) > 0 && dry(x, z) < 0.7f && dry(x, z - 3) < -0.9f;
        }
        if (!found) return;
        const float turn = roll(kFourthSeed, 4240, -0.35f, 0.35f), length = roll(kFourthSeed, 4241, 6.0f, 9.5f), deck = 0.75f;
        at({{x, 0, z + 1.2f}, {std::cos(turn), 0, -std::sin(turn)}, {0, 1, 0}, {std::sin(turn), 0, std::cos(turn)}}, [&] {
            const int planks = static_cast<int>(length / 0.42f);
            for (int i = 0; i < planks; ++i) {
                const float from = -0.42f * i, off = 0.08f * (roll(kFourthSeed, 4300 + i) - 0.5f);
                box({-0.95f + off, deck - 0.1f, from - 0.36f}, {0.95f + off, deck, from}, 3 + i % 2, 0.1f);
            }
            for (int i = 0; i <= 3; ++i) {
                for (const float side : {-0.95f, 0.95f}) {
                    const float back = -length * (0.1f + 0.29f * i);
                    tube({{side, -2.0f, back}, {side, deck + 0.55f, back}, {side, deck + 0.55f, back}}, {0.13f, 0.12f, 0.0f}, 10, 5, kBark);
                }
            }
        });
        const Vec3 by{x + 2.6f, 0, z - length * 0.62f};
        if (dry(by.x, by.z) < -1.5f) boat({by.x, water(by.x, by.z), by.z}, turn + 0.25f);
        (void)land;
    }

    void boat(Vec3 where, float turn) {
        at(turnedBy(where, turn), [&] {
            constexpr float kLong = 2.4f, kWide = 0.85f;
            const auto hull = [&](float s, float t, float in) {
                // s goes around the rim from the bow and back; t from the keel to the rim.
                const float a = s * 2 * kPi, along = std::cos(a), end = std::fabs(along);
                const float rim = 0.5f + 0.28f * end * end * end, side = std::copysign(std::pow(std::fabs(std::sin(a)), 0.75f), std::sin(a));
                const float round = std::pow(t, 0.55f);
                return Vec3{side * kWide * round * (1 - in), mix(-0.22f, rim, t) + in * (1 - t) * 0.6f, along * kLong * mix(0.72f, 1.0f, t) * (round * 0.4f + 0.6f * t + 0.0f) * (1 - in * 0.5f) * 1.0f};
            };
            patch([&](float s, float t) { return hull(s, t, 0); }, 44, 10, 3, 0.08f);
            patch([&](float s, float t) { return hull(1 - s, t, 0.1f); }, 44, 10, 4, 0.2f);
            patch([&](float s, float t) { return hull(s, 1, 0) * (1 - t) + hull(s, 1, 0.1f) * t; }, 44, 1, 5, -0.02f);
            for (const float z : {-0.9f, 0.25f, 1.1f}) box({-0.7f + 0.12f * std::fabs(z), 0.26f, z - 0.14f}, {0.7f - 0.12f * std::fabs(z), 0.33f, z + 0.14f}, 6, 0.04f);
        });
    }
};

}  // namespace

SceneMesh buildGrowth(const ScenePlan& plan, bool fine) { return GrowthBuilder(plan, fine).build(); }

}  // namespace cappuccino
