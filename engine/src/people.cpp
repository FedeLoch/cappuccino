#include <algorithm>
#include <cmath>
#include <iterator>

#include "clothes.h"
#include "human.h"
#include "scene.h"

namespace cappuccino {
namespace {

constexpr float kPi = 3.14159265f;

float mix(float a, float b, float t) { return a + (b - a) * t; }
float ease(float low, float high, float v) {
    const float t = std::clamp((v - low) / (high - low), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}
Vec3 blend(Vec3 a, Vec3 b, float t) { return a * (1.0f - t) + b * t; }

// Rolls for one person. Sliders never shift them, so a person changes smoothly as you move one.
struct Dice {
    const ScenePlan& plan;
    int id;
    float roll(ScenePart part, int key) const {
        return sceneRoll(plan.seeds[part], static_cast<uint32_t>(part), static_cast<uint32_t>(key + id * 1000));
    }
    float roll(ScenePart part, int key, float low, float high) const { return mix(low, high, roll(part, key)); }
    // From -1 to 1, mostly near the middle.
    float stray(ScenePart part, int key) const { return roll(part, key) + roll(part, key + 500) - 1.0f; }
    int pick(ScenePart part, int key, size_t count) const {
        return std::min(static_cast<int>(roll(part, key) * count), static_cast<int>(count) - 1);
    }
};

// The kinds of body cartoons, comics, and fashion drawings push toward, as factors.
struct Build {
    float head, neck, neckWide, torso, shoulders, chest, deep, waist, hips, arms, upperArm, forearm, hands, legs, thigh, shin, feet, belly;
};
constexpr Build kBuilds[] = {
    // Heroic: small head, wide shoulders, long legs.
    {0.86f, 1.0f, 1.3f, 1.06f, 1.34f, 1.3f, 1.2f, 0.96f, 0.96f, 1.08f, 1.36f, 1.32f, 1.16f, 1.16f, 1.2f, 1.14f, 1.1f, 0.0f},
    // Little, with a big head.
    {1.95f, 0.5f, 0.8f, 0.68f, 0.8f, 0.9f, 1.0f, 0.98f, 1.0f, 0.68f, 1.0f, 1.02f, 1.1f, 0.5f, 1.08f, 1.14f, 1.08f, 0.35f},
    // Lanky.
    {0.98f, 1.5f, 0.72f, 1.04f, 0.86f, 0.76f, 0.78f, 0.74f, 0.78f, 1.32f, 0.66f, 0.7f, 1.22f, 1.38f, 0.66f, 0.7f, 1.2f, 0.0f},
    // A mountain on short legs.
    {0.84f, 0.45f, 1.6f, 1.14f, 1.6f, 1.55f, 1.45f, 1.22f, 1.0f, 1.24f, 1.7f, 1.95f, 1.75f, 0.6f, 1.2f, 1.2f, 1.2f, 0.25f},
    // Pear-shaped, on small feet.
    {1.16f, 0.85f, 0.9f, 1.0f, 0.78f, 0.88f, 1.0f, 1.3f, 1.55f, 0.92f, 1.0f, 0.86f, 0.86f, 0.84f, 1.6f, 1.0f, 0.82f, 0.45f},
    // A fashion sketch.
    {0.84f, 1.4f, 0.8f, 1.0f, 0.95f, 0.86f, 0.86f, 0.68f, 0.94f, 1.14f, 0.72f, 0.7f, 0.95f, 1.46f, 0.84f, 0.76f, 0.92f, 0.0f},
    // Round as a barrel.
    {1.22f, 0.45f, 1.2f, 0.98f, 1.06f, 1.3f, 1.45f, 1.75f, 1.42f, 0.84f, 1.22f, 1.1f, 1.0f, 0.58f, 1.4f, 1.16f, 0.95f, 1.15f},
    // Top-heavy, tapering down to little feet.
    {1.24f, 0.8f, 1.0f, 1.12f, 1.42f, 1.4f, 1.2f, 0.86f, 0.74f, 1.1f, 1.16f, 1.5f, 1.55f, 0.82f, 0.86f, 0.68f, 0.76f, 0.0f},
};

HumanShape rollBody(const Dice& dice) {
    HumanShape shape;
    const float fantasy = dice.plan.fantasy;
    shape.man = dice.roll(kFirstSeed, 1) < 0.5f ? dice.roll(kFirstSeed, 2, 0.0f, 0.18f) : dice.roll(kFirstSeed, 2, 0.82f, 1.0f);
    const int first = dice.pick(kFirstSeed, 3, std::size(kBuilds));
    const int second = (first + 1 + dice.pick(kFirstSeed, 4, std::size(kBuilds) - 1)) % static_cast<int>(std::size(kBuilds));
    const float share = dice.roll(kFirstSeed, 5, 0.0f, 0.4f), far = fantasy * dice.roll(kFirstSeed, 6, 0.9f, 1.18f);
    // Slim to sturdy, with the slider's start a middling build.
    const float sturdy = (dice.plan.height - 0.35f) + 0.16f * dice.stray(kFirstSeed, 7);
    const float full = std::max(sturdy, 0.0f), lean = std::max(-sturdy, 0.0f);
    int key = 20;
    const auto factor = [&](float Build::*field, float real) {
        const float made = std::log(kBuilds[first].*field) * (1.0f - share) + std::log(kBuilds[second].*field) * share;
        return std::exp(real * dice.stray(kFirstSeed, key++) + far * made);
    };
    const auto put = [&](HumanShape::Part part, float length, float wide, float deep) { shape.parts[part] = {length, wide, deep}; };
    const float head = factor(&Build::head, 0.05f), torso = factor(&Build::torso, 0.07f), legs = factor(&Build::legs, 0.09f);
    const float arms = factor(&Build::arms, 0.07f), chest = factor(&Build::chest, 0.07f), deep = factor(&Build::deep, 0.08f);
    const float waist = factor(&Build::waist, 0.09f), hips = factor(&Build::hips, 0.08f);
    const float thick = 1.0f + 0.75f * full - 0.42f * lean;
    const float limb = 1.0f + 0.5f * full - 0.38f * lean;
    put(HumanShape::kHips, torso, hips * (1.0f + 0.45f * full - 0.2f * lean), mix(1.0f, hips, 0.7f) * (1.0f + 0.5f * full - 0.2f * lean));
    put(HumanShape::kWaist, torso, waist * thick, mix(1.0f, waist, 0.8f) * thick);
    put(HumanShape::kChestPart, torso, chest * (1.0f + 0.4f * full - 0.22f * lean), deep * (1.0f + 0.5f * full - 0.24f * lean));
    // However far they go, the ribs flow into the waist.
    HumanShape::Size& middle = shape.parts[HumanShape::kWaist];
    middle.wide = std::max(middle.wide, shape.parts[HumanShape::kChestPart].wide * 0.74f);
    middle.deep = std::max(middle.deep, shape.parts[HumanShape::kChestPart].deep * 0.74f);
    const float neckWide = factor(&Build::neckWide, 0.06f) * (1.0f + 0.45f * full - 0.2f * lean);
    put(HumanShape::kNeckPart, factor(&Build::neck, 0.12f), neckWide, neckWide);
    put(HumanShape::kHeadPart, head, head, head);
    put(HumanShape::kShoulders, factor(&Build::shoulders, 0.08f) / std::sqrt(chest), limb, limb);
    const float upper = factor(&Build::upperArm, 0.07f) * limb, fore = factor(&Build::forearm, 0.07f) * (1.0f + 0.3f * full - 0.25f * lean);
    put(HumanShape::kUpperArmPart, arms, upper, upper);
    put(HumanShape::kForearmPart, arms * std::exp(0.04f * dice.stray(kFirstSeed, 60)), fore, fore);
    const float hands = factor(&Build::hands, 0.05f), feet = factor(&Build::feet, 0.05f);
    put(HumanShape::kHandPart, hands, hands, hands);
    const float thigh = factor(&Build::thigh, 0.07f) * (1.0f + 0.55f * full - 0.36f * lean), shin = factor(&Build::shin, 0.06f) * (1.0f + 0.32f * full - 0.26f * lean);
    put(HumanShape::kThighPart, legs, thigh, thigh);
    put(HumanShape::kShinPart, legs * std::exp(0.05f * dice.stray(kFirstSeed, 61)), shin, shin);
    put(HumanShape::kFootPart, feet, feet, feet);
    shape.belly = 1.05f * full * dice.roll(kFirstSeed, 8, 0.3f, 1.0f) + far * mix(kBuilds[first].belly, kBuilds[second].belly, share);
    return shape;
}

void rollFeatures(const Dice& dice, ScenePart skull, ScenePart part, HumanShape& shape) {
    const float fantasy = dice.plan.fantasy;
    auto& f = shape.features;
    int key = 100;
    // A real face strays a little everywhere. A made-up one goes far on a few things.
    const auto roll = [&](ScenePart from, float real, float low, float high) {
        const float stray = dice.stray(from, key), much = dice.roll(from, key + 1);
        key += 2;
        const float reach = much < 0.5f ? low * std::pow(1.0f - much * 2.0f, 0.8f) : high * std::pow(much * 2.0f - 1.0f, 0.8f);
        return real * stray + (reach - real * stray) * fantasy;
    };
    f.skullTall = roll(skull, 0.12f, -0.35f, 0.75f);
    f.skullWide = roll(skull, 0.12f, -0.2f, 0.7f);
    f.jawWide = roll(skull, 0.3f, -0.85f, 1.0f);
    f.chinLong = roll(skull, 0.25f, -0.5f, 1.3f);
    f.chinOut = roll(skull, 0.25f, -0.55f, 1.2f);
    f.cheeks = roll(skull, 0.3f, -0.5f, 0.8f);
    f.faceLong = roll(skull, 0.15f, -0.5f, 0.6f);
    f.ears = roll(part, 0.2f, -0.2f, 1.3f);
    f.earTip = std::max(0.0f, roll(part, 0.0f, -1.2f, 0.9f));
    f.browOut = roll(part, 0.35f, -0.4f, 1.3f);
    f.browThick = roll(part, 0.35f, -0.55f, 1.6f);
    f.eyeSize = roll(part, 0.06f, -0.12f, 0.55f);
    f.eyeGap = roll(part, 0.16f, -0.35f, 0.6f);
    f.eyeTilt = roll(part, 0.12f, -0.4f, 0.5f);
    f.noseLong = roll(part, 0.35f, -0.7f, 0.8f);
    f.noseOut = roll(part, 0.35f, -0.65f, 1.7f);
    f.noseWide = roll(part, 0.25f, -0.35f, 0.9f);
    f.mouthWide = roll(part, 0.2f, -0.4f, 0.65f);
    f.lips = roll(part, 0.35f, -0.4f, 0.9f);
}

using Face = HumanShape::Expression;
// Joy, laughing, sad, angry, afraid, surprised, disgusted, a smirk, a wink, worried, set on something,
// sleepy, shouting, whistling, and doubting.
constexpr Face kFaces[] = {
    {0.06f, {0.95f, 0.95f}, 0.3f, 0.2f, 0.0f, {0.1f, 0.1f}, {0.25f, 0.25f}, 0.0f, {0.12f, 0.12f}, 0.7f, 0.0f, 0.0f},
    {0.72f, {1.0f, 1.0f}, 0.35f, 0.55f, 0.1f, {0.3f, 0.3f}, {0.4f, 0.4f}, 0.0f, {0.72f, 0.72f}, 1.0f, 0.0f, 0.0f},
    {0.02f, {-0.95f, -0.95f}, -0.1f, 0.0f, 0.0f, {0.95f, 0.95f}, {-0.6f, -0.6f}, 0.6f, {0.34f, 0.34f}, 0.1f, 0.0f, 0.3f},
    {0.1f, {-0.6f, -0.6f}, 0.2f, 0.5f, 0.55f, {-1.0f, -1.0f}, {0.5f, 0.5f}, 1.0f, {-0.1f, -0.1f}, 0.6f, 0.0f, 0.0f},
    {0.4f, {-0.55f, -0.55f}, 0.55f, 0.1f, 0.5f, {1.0f, 1.0f}, {0.2f, 0.2f}, 0.7f, {-1.0f, -1.0f}, 0.0f, 0.2f, 0.0f},
    {0.78f, {0.0f, 0.0f}, -0.4f, 0.0f, 0.0f, {1.0f, 1.0f}, {1.0f, 1.0f}, 0.0f, {-1.0f, -1.0f}, 0.0f, 0.0f, 0.0f},
    {0.1f, {-0.5f, -0.5f}, 0.0f, 1.0f, 0.15f, {-0.75f, -0.75f}, {-0.1f, -0.1f}, 0.7f, {0.36f, 0.36f}, 0.9f, 0.15f, 0.12f},
    {0.0f, {0.95f, -0.05f}, 0.1f, 0.0f, 0.0f, {-0.1f, -0.45f}, {0.85f, -0.2f}, 0.1f, {0.12f, 0.32f}, 0.4f, 0.3f, 0.0f},
    {0.3f, {1.0f, 0.75f}, 0.3f, 0.35f, 0.0f, {0.4f, -0.4f}, {0.7f, -0.5f}, 0.0f, {-0.1f, 1.0f}, 0.6f, 0.0f, 0.0f},
    {0.08f, {-0.45f, -0.45f}, 0.25f, 0.0f, 0.25f, {0.95f, 0.95f}, {-0.1f, -0.1f}, 0.9f, {-0.35f, -0.35f}, 0.0f, 0.35f, -0.1f},
    {0.0f, {-0.12f, -0.12f}, -0.12f, 0.0f, 0.0f, {-0.8f, -0.8f}, {0.25f, 0.25f}, 0.9f, {0.16f, 0.16f}, 0.6f, 0.0f, 0.0f},
    {0.16f, {-0.1f, -0.1f}, -0.1f, 0.0f, 0.0f, {0.25f, 0.25f}, {0.1f, 0.1f}, 0.0f, {0.74f, 0.74f}, 0.0f, 0.1f, 0.25f},
    {1.0f, {-0.1f, -0.1f}, 0.4f, 0.85f, 0.7f, {-1.0f, -1.0f}, {0.6f, 0.6f}, 1.0f, {0.05f, 0.05f}, 0.9f, 0.0f, 0.0f},
    {0.14f, {0.0f, 0.0f}, -1.0f, 0.0f, 0.0f, {0.5f, 0.5f}, {0.6f, 0.6f}, 0.0f, {0.05f, 0.05f}, 0.2f, 0.25f, -0.2f},
    {0.0f, {-0.35f, 0.1f}, -0.1f, 0.0f, 0.0f, {0.75f, -0.7f}, {1.0f, -0.3f}, 0.3f, {-0.15f, 0.34f}, 0.3f, -0.3f, 0.0f},
};

void rollExpression(const Dice& dice, ScenePart part, HumanShape& shape) {
    const float strength = mix(0.12f, 1.0f, ease(0.0f, 1.0f, dice.plan.motion)) * (1.0f + 0.25f * dice.plan.fantasy);
    const Face from = kFaces[dice.pick(part, 200, std::size(kFaces))];
    const bool flip = dice.roll(part, 201) < 0.5f;
    int key = 210;
    const auto take = [&](float value) { return strength * (value + 0.14f * dice.stray(part, key++)); };
    Face& e = shape.expression;
    e.open = std::clamp(take(from.open) * (from.open > 0 ? 1.0f : 0.0f), 0.0f, 1.12f);
    e.wide = std::clamp(take(from.wide), -1.0f, 1.0f);
    e.upperLip = from.upperLip * strength;
    e.lowerLip = from.lowerLip * strength;
    e.pinch = from.pinch * strength;
    e.squint = from.squint * strength;
    for (int k = 0; k < 2; ++k) {
        const int side = flip ? 1 - k : k;
        e.smile[side] = take(from.smile[k]);
        e.browIn[side] = take(from.browIn[k]);
        e.browOut[side] = take(from.browOut[k]);
        e.shut[side] = std::clamp(from.shut[k] * strength - 0.28f * (1.0f - std::fabs(from.shut[k])), -1.0f, 1.0f);
    }
    e.lookX = std::clamp((flip ? -1.0f : 1.0f) * from.lookX * strength + 0.22f * dice.stray(part, 230), -0.5f, 0.5f);
    e.lookY = std::clamp(from.lookY * strength + 0.08f * dice.stray(part, 231), -0.35f, 0.35f);
}

using Turn = HumanPose::Turn;
constexpr HandPose kEasy = HandPose::kRelaxed, kOpen = HandPose::kOpen, kFist = HandPose::kFist, kPointing = HandPose::kPoint, kGrip = HandPose::kHold;
struct Stance {
    HumanPose pose;
    float lift = 0;  // How far off the ground, in heads.
    bool stands = false;  // Whether both feet are on the ground.
};

// Standing around: hands on hips, thinking, leaning on one leg.
constexpr Stance kCalm[] = {
    {{{0, 0.07f, 0.1f}, {0.02f, -0.06f, -0.05f}, {0.03f, 0.05f, 0.2f}, {{0.2f, -1, -0.05f}, {0.14f, -1, 0.02f}}, {{0.08f, -1, 0.25f}, {0.1f, -1, 0.2f}},
      {{0.06f, -1, 0.02f}, {0.26f, -1, 0.2f}}, {{0.02f, -1, -0.04f}, {0.08f, -1, -0.24f}}, {kEasy, kEasy}}},
    {{{0, -0.09f, -0.15f}, {0, 0.07f, 0.05f}, {0.02f, -0.06f, -0.3f}, {{0.8f, -0.8f, -0.2f}, {0.16f, -1, 0}}, {{-0.72f, -0.5f, 0.56f}, {0.06f, -1, 0.22f}},
      {{0.3f, -1, 0.16f}, {0.05f, -1, 0}}, {{0.1f, -1, -0.2f}, {0.02f, -1, -0.03f}}, {kFist, kEasy}}},
    {{{0, 0.06f, 0.2f}, {0.07f, -0.05f, 0.1f}, {0.16f, 0.1f, 0.1f}, {{0.05f, -0.94f, 0.32f}, {0.12f, -0.94f, 0.18f}}, {{-0.1f, 0.94f, 0.42f}, {-0.86f, 0.1f, 0.5f}},
      {{0.08f, -1, 0.04f}, {0.24f, -1, 0.14f}}, {{0.03f, -1, -0.05f}, {0.08f, -1, -0.18f}}, {kPointing, kGrip}}},
    {{{0, 0, 0}, {-0.04f, 0, 0}, {-0.02f, 0, 0}, {{0.8f, -0.8f, -0.18f}, {0.8f, -0.8f, -0.18f}}, {{-0.72f, -0.5f, 0.56f}, {-0.72f, -0.5f, 0.56f}},
      {{0.2f, -1, 0}, {0.2f, -1, 0}}, {{0.12f, -1, -0.03f}, {0.12f, -1, -0.03f}}, {kFist, kFist}}},
    {{{0, 0.04f, -0.35f}, {0, -0.03f, -0.2f}, {0, 0, 0.35f}, {{0.22f, -1, 0.12f}, {0.2f, -1, -0.12f}}, {{0.05f, -0.9f, 0.45f}, {0.05f, -1, 0.05f}},
      {{0.08f, -1, 0.22f}, {0.1f, -1, -0.1f}}, {{0.04f, -1, -0.06f}, {0.04f, -1, -0.2f}}, {kEasy, kEasy}}},
};
// Big moves, each on one side. The dice mirrors half of them.
constexpr Stance kActs[] = {
    // Running.
    {{{0.24f, 0.05f, 0.25f}, {0.32f, -0.05f, -0.4f}, {-0.2f, 0, 0.2f}, {{0.3f, -0.62f, -0.85f}, {0.2f, -0.55f, 0.85f}}, {{0.1f, -0.75f, 0.65f}, {-0.35f, 0.72f, 0.6f}},
      {{0.08f, -0.25f, 1}, {0.1f, -0.8f, -0.62f}}, {{0, -1, -0.42f}, {0.05f, -0.22f, -1}}, {kFist, kFist}}, 0.25f},
    // A leap.
    {{{0.05f, 0, 0.3f}, {-0.12f, 0.1f, -0.25f}, {-0.16f, 0, 0.1f}, {{0.7f, 0.6f, -0.35f}, {0.75f, 0.3f, 0.65f}}, {{0.5f, 0.85f, -0.1f}, {0.6f, 0.5f, 0.6f}},
      {{0.15f, -0.02f, 1}, {0.15f, -0.3f, -1}}, {{0.05f, -0.42f, 0.95f}, {0.05f, 0.12f, -1}}, {kOpen, kOpen}}, 1.7f},
    // A punch from a deep lunge.
    {{{0.12f, 0, 0.35f}, {0.2f, 0.08f, 0.85f}, {0, 0, -0.55f}, {{0.45f, -0.75f, -0.55f}, {0.62f, 0.08f, 0.85f}}, {{-0.25f, 0.75f, 0.72f}, {0.38f, 0.06f, 1}},
      {{0.22f, -0.55f, 0.85f}, {0.3f, -0.75f, -0.75f}}, {{0.02f, -1, -0.12f}, {0.1f, -0.62f, -0.85f}}, {kFist, kFist}}, 0, true},
    // A high kick.
    {{{-0.25f, 0.25f, -0.3f}, {-0.32f, 0.3f, -0.45f}, {0.35f, -0.2f, 0.3f}, {{0.6f, -0.5f, 0.35f}, {0.85f, -0.35f, -0.5f}}, {{-0.35f, 0.65f, 0.75f}, {0.4f, -0.45f, 0.25f}},
      {{0.45f, 0.32f, 1}, {0.05f, -1, 0.04f}}, {{0.4f, 0.42f, 1}, {0, -1, -0.1f}}, {kFist, kFist}}},
    // Throwing.
    {{{-0.12f, 0.1f, -0.7f}, {-0.2f, 0.2f, -1.15f}, {0, 0, 0.95f}, {{0.85f, 0.28f, 0.45f}, {0.85f, 0.3f, -0.45f}}, {{0.7f, 0.45f, 0.65f}, {-0.05f, 0.95f, -0.45f}},
      {{0.3f, -0.62f, 0.75f}, {0.22f, -0.95f, -0.1f}}, {{0.12f, -0.95f, 0.25f}, {0.12f, -0.85f, -0.4f}}, {kOpen, kFist}}, 0, true},
    // Down low, ready to spring.
    {{{0.55f, 0, 0.2f}, {0.75f, 0, 0.1f}, {-0.6f, 0, 0}, {{0.6f, -0.7f, 0.35f}, {0.5f, -0.75f, 0.4f}}, {{0.05f, -0.85f, 0.35f}, {-0.1f, -0.8f, 0.55f}},
      {{0.55f, -0.12f, 0.85f}, {0.55f, -0.3f, 0.75f}}, {{0.1f, -0.85f, -0.55f}, {0.15f, -0.72f, -0.72f}}, {kOpen, kFist}}, 0, true},
    // Cheering, off the ground.
    {{{-0.08f, 0, 0.1f}, {-0.2f, 0.06f, 0.1f}, {-0.2f, 0, 0}, {{0.55f, 0.95f, 0.1f}, {0.6f, 0.9f, 0.1f}}, {{0.12f, 1, 0.12f}, {0.15f, 1, 0.1f}},
      {{0.3f, -0.75f, 0.4f}, {0.3f, -0.95f, -0.15f}}, {{0.05f, -0.5f, -0.9f}, {0.05f, -0.7f, -0.75f}}, {kFist, kFist}}, 1.0f},
    // A dancer on one leg.
    {{{0.3f, 0, 0.75f}, {-0.05f, 0.05f, 0.55f}, {-0.15f, 0, -0.25f}, {{0.35f, 0.85f, 0.5f}, {1, 0.12f, -0.15f}}, {{0.02f, 0.92f, 0.45f}, {0.95f, 0.18f, 0.2f}},
      {{0.02f, -1, 0.03f}, {0.12f, -0.1f, -1}}, {{0, -1, -0.03f}, {0.05f, 0.12f, -1}}, {kEasy, kEasy}}},
    // Drawing a bow.
    {{{0, 0, -0.95f}, {-0.05f, 0.06f, -1.25f}, {0, 0, 1.15f}, {{1, 0.05f, 0.12f}, {0.95f, 0.12f, -0.25f}}, {{1, 0.06f, 0.08f}, {-0.95f, 0.1f, 0.35f}},
      {{0.35f, -0.95f, 0.18f}, {0.38f, -0.9f, -0.12f}}, {{0.15f, -1, -0.1f}, {0.18f, -1, -0.18f}}, {kFist, kGrip}}, 0, true},
    // Kneeling on one knee, reaching up.
    {{{0.05f, 0, 0.35f}, {-0.08f, 0.12f, 0.4f}, {-0.3f, 0, -0.2f}, {{0.25f, -0.8f, 0.55f}, {0.4f, 1, 0.35f}}, {{-0.25f, -0.5f, 0.85f}, {0.1f, 1, 0.2f}},
      {{0.22f, 0.16f, 1}, {0.12f, -1, 0.02f}}, {{0.03f, -1, 0}, {0.05f, -0.1f, -1}}, {kEasy, kOpen}}},
    // Falling backward.
    {{{-0.75f, 0.12f, 0.35f}, {-0.55f, 0.15f, 0.3f}, {0.5f, 0, 0}, {{0.75f, 0.2f, 0.75f}, {0.85f, 0.35f, 0.4f}}, {{0.45f, 0.5f, 0.8f}, {0.5f, 0.75f, 0.45f}},
      {{0.25f, 0.25f, 1}, {0.25f, -0.45f, 0.9f}}, {{0.05f, 0.05f, 1}, {0.08f, -0.75f, 0.55f}}, {kOpen, kOpen}}, 1.1f},
    // Landing, with one hand on the ground.
    {{{0.7f, 0, 0.4f}, {1.05f, 0.2f, 0.45f}, {-0.75f, 0, -0.3f}, {{0.95f, 0.15f, -0.55f}, {0.2f, -0.6f, 0.95f}}, {{0.75f, 0.4f, -0.6f}, {0, -0.25f, 1}},
      {{0.5f, -0.1f, 0.85f}, {0.5f, -0.5f, -0.6f}}, {{0.08f, -0.95f, -0.32f}, {0.25f, -0.55f, -0.8f}}, {kOpen, kFist}}},
    // Pointing the way in a wide stance.
    {{{0.05f, 0, -0.3f}, {0.08f, -0.1f, -0.55f}, {0, 0, -0.1f}, {{0.75f, 0.28f, 0.7f}, {0.7f, -0.82f, -0.25f}}, {{0.72f, 0.3f, 0.7f}, {-0.72f, -0.5f, 0.56f}},
      {{0.42f, -0.85f, 0.5f}, {0.38f, -0.9f, -0.25f}}, {{0.12f, -1, -0.12f}, {0.2f, -0.95f, -0.35f}}, {kPointing, kFist}}, 0, true},
    // Sneaking on tiptoe.
    {{{0.4f, 0, 0.6f}, {0.6f, 0, 0.45f}, {-0.45f, 0, 0.1f}, {{0.35f, -0.5f, 0.6f}, {0.35f, -0.6f, 0.45f}}, {{-0.1f, 0.35f, 0.85f}, {-0.1f, 0.2f, 0.9f}},
      {{0.12f, -0.35f, 0.95f}, {0.1f, -0.92f, 0.1f}}, {{0.02f, -0.9f, -0.42f}, {0.05f, -0.75f, -0.65f}}, {kEasy, kEasy}}},
    // Swinging something heavy over the head.
    {{{0.1f, 0.05f, 0.4f}, {-0.3f, 0.1f, 0.35f}, {0.1f, 0, -0.3f}, {{0.35f, 0.95f, 0.05f}, {0.35f, 0.95f, 0.05f}}, {{-0.42f, 0.3f, -0.85f}, {-0.42f, 0.3f, -0.85f}},
      {{0.25f, -0.7f, 0.72f}, {0.3f, -0.9f, -0.4f}}, {{0.05f, -1, -0.05f}, {0.1f, -0.8f, -0.6f}}, {kGrip, kGrip}}, 0, true},
    // Sitting on the ground, leaning back on the hands.
    {{{-0.32f, 0, 0.45f}, {-0.3f, 0, 0.4f}, {0.15f, 0, 0.1f}, {{0.45f, -0.62f, -0.7f}, {0.45f, -0.62f, -0.7f}}, {{0.35f, -0.5f, -0.8f}, {0.35f, -0.5f, -0.8f}},
      {{0.18f, 0.95f, 0.75f}, {0.22f, 0.02f, 1}}, {{0, -0.78f, 0.65f}, {0.08f, -0.05f, 1}}, {kOpen, kOpen}}},
};

Stance mirrored(const Stance& from) {
    Stance to = from;
    for (Turn* turn : {&to.pose.hips, &to.pose.chest, &to.pose.head}) turn->roll *= -1.0f, turn->yaw *= -1.0f;
    for (Vec3 (HumanPose::*limb)[2] : {&HumanPose::upperArm, &HumanPose::forearm, &HumanPose::thigh, &HumanPose::shin}) {
        std::swap((to.pose.*limb)[0], (to.pose.*limb)[1]);
    }
    std::swap(to.pose.hands[0], to.pose.hands[1]);
    return to;
}

Stance rollPose(const Dice& dice, ScenePart part, ScenePart hands, bool standing) {
    Stance calm = kCalm[dice.pick(part, 300, std::size(kCalm))];
    calm.stands = true;
    if (dice.roll(part, 301) < 0.5f) calm = mirrored(calm);
    Stance act = kActs[dice.pick(part, 302, std::size(kActs))];
    if (standing) {
        act = kCalm[dice.pick(part, 302, std::size(kCalm))];
        act.stands = true;
    }
    if (dice.roll(part, 303) < 0.5f) act = mirrored(act);
    const float motion = dice.plan.motion, t = ease(0.0f, 1.0f, motion);
    // Fantasy pushes the line of the body past where a real one stops.
    const float push = 1.0f + 0.3f * dice.plan.fantasy * motion;
    Stance to;
    int key = 310;
    const auto turn = [&](const Turn& a, const Turn& b, float loose) {
        const float jitter = loose * mix(0.4f, 1.0f, t);
        return Turn{mix(a.lean, b.lean * push, t) + jitter * 0.14f * dice.stray(part, key++),
                    mix(a.roll, b.roll * push, t) + jitter * 0.12f * dice.stray(part, key++), mix(a.yaw, b.yaw, t) + jitter * 0.3f * dice.stray(part, key++)};
    };
    to.pose.hips = turn(calm.pose.hips, act.pose.hips, 1.0f);
    to.pose.chest = turn(calm.pose.chest, act.pose.chest, 1.0f);
    to.pose.head = turn(calm.pose.head, act.pose.head, 1.2f);
    const auto limb = [&](Vec3 a, Vec3 b, float loose) {
        const Vec3 way = normalize(blend(normalize(a), normalize(b), t));
        const float jitter = loose * mix(0.5f, 1.0f, t);
        const Vec3 off{dice.stray(part, key), dice.stray(part, key + 1), dice.stray(part, key + 2)};
        key += 3;
        return normalize(way + off * jitter);
    };
    for (int k = 0; k < 2; ++k) {
        to.pose.upperArm[k] = limb(calm.pose.upperArm[k], act.pose.upperArm[k], 0.2f);
        to.pose.forearm[k] = limb(calm.pose.forearm[k], act.pose.forearm[k], 0.2f);
        to.pose.thigh[k] = limb(calm.pose.thigh[k], act.pose.thigh[k], 0.1f);
        to.pose.shin[k] = limb(calm.pose.shin[k], act.pose.shin[k], 0.08f);
        // Mostly the hands that go with the pose.
        const HandPose fits = (t < 0.5f ? calm : act).pose.hands[k];
        to.pose.hands[k] = dice.roll(hands, 400 + k) < 0.62f ? fits : static_cast<HandPose>(dice.pick(hands, 410 + k, kHandPoses));
    }
    to.pose.planted = mix(1.0f, act.stands ? 1.0f : 0.0f, ease(0.0f, 0.6f, motion));
    to.lift = act.lift * ease(0.35f, 1.0f, motion) * push;
    return to;
}

struct Stage {
    SceneMesh mesh;

    void add(const HumanMesh& from, Vec3 at, int base) {
        const uint32_t first = static_cast<uint32_t>(mesh.positions.size());
        for (const Vec3 p : from.positions) mesh.positions.push_back(p + at);
        mesh.normals.insert(mesh.normals.end(), from.normals.begin(), from.normals.end());
        mesh.tones.insert(mesh.tones.end(), from.tones.begin(), from.tones.end());
        for (const uint8_t part : from.parts) mesh.parts.push_back(static_cast<uint8_t>(part + base));
        for (const uint32_t i : from.indices) mesh.indices.push_back(first + i);
    }
    // A thin round or stretched plate to stand on, so feet have a floor and a shadow to land in.
    void plate(float reach, float extra) {
        constexpr int kSides = 96;
        const float thick = reach * 0.035f, edge = reach * 0.008f;
        const float rims[][2] = {{0, 0}, {reach * 0.5f, 0}, {reach - edge, 0}, {reach - edge, 0}, {reach, -edge}, {reach, -edge}, {reach, -thick}};
        const float slopes[] = {1, 1, 1, 0.7f, 0.7f, 0, 0};
        const uint32_t first = static_cast<uint32_t>(mesh.positions.size());
        constexpr int kRims = static_cast<int>(std::size(rims));
        for (int j = 0; j < kRims; ++j) {
            for (int i = 0; i <= kSides; ++i) {
                const float turn = 2.0f * kPi * i / kSides, s = std::sin(turn), c = std::cos(turn);
                mesh.positions.push_back({s * rims[j][0] + (s >= 0 ? extra : -extra) * (std::fabs(s) < 1e-4f ? 0.0f : 1.0f), rims[j][1], c * rims[j][0]});
                const float up = slopes[j], out = std::sqrt(1.0f - up * up);
                mesh.normals.push_back({s * out, up, c * out});
                mesh.tones.push_back(0.04f);
                mesh.parts.push_back(200);
                if (i == kSides || j + 1 == kRims) continue;
                const uint32_t a = first + j * (kSides + 1) + i, b = a + kSides + 1;
                mesh.indices.insert(mesh.indices.end(), {a, b, b + 1, a, b + 1, a + 1});
            }
        }
    }
};

struct Room {
    Vec3 low, high;
};
Room roomOf(const HumanMesh& mesh) {
    Room room{mesh.positions[0], mesh.positions[0]};
    for (const Vec3 p : mesh.positions) {
        room.low = {std::min(room.low.x, p.x), std::min(room.low.y, p.y), std::min(room.low.z, p.z)};
        room.high = {std::max(room.high.x, p.x), std::max(room.high.y, p.y), std::max(room.high.z, p.z)};
    }
    return room;
}

HumanMesh person(const Dice& dice, bool standing, bool fine, float& lift) {
    HumanShape shape = rollBody(dice);
    rollFeatures(dice, kThirdSeed, kThirdSeed, shape);
    rollExpression(dice, kThirdSeed, shape);
    const Stance stance = rollPose(dice, kSecondSeed, kFourthSeed, standing);
    lift = stance.lift;
    return humanPerson(shape, stance.pose, !standing && fine);
}

}  // namespace

SceneMesh buildPeople(const ScenePlan& plan, bool fine) {
    Stage stage;
    // The bodies are drawn in tenths of a meter, about.
    constexpr float kHead = 2.1f;
    if (plan.kind == SceneKind::kFace) {
        const Dice dice{plan, 0};
        HumanShape shape = rollBody(dice);
        // The neck stays a neck, whatever body it's from.
        HumanShape::Size& neck = shape.parts[HumanShape::kNeckPart];
        neck.length = mix(1.0f, neck.length, 0.35f);
        shape.parts[HumanShape::kHeadPart] = {};
        neck.wide = neck.deep = mix(1.0f, neck.wide, 0.6f);
        for (const HumanShape::Part part : {HumanShape::kChestPart, HumanShape::kShoulders}) shape.parts[part] = {};
        rollFeatures(dice, kFirstSeed, kSecondSeed, shape);
        // The third slider goes from a round face to a long one.
        const float tall = (plan.height - 0.35f) * 1.6f;
        shape.features.faceLong += tall * 0.8f;
        shape.features.skullTall += std::max(tall, 0.0f) * 0.3f;
        shape.features.jawWide -= tall * 0.4f;
        shape.features.cheeks -= tall * 0.4f;
        rollExpression(dice, kThirdSeed, shape);
        HumanPose pose;
        for (int k = 0; k < 2; ++k) {
            pose.upperArm[k] = {0.2f, -1, 0};
            pose.forearm[k] = {0.1f, -1, 0.1f};
            pose.thigh[k] = pose.shin[k] = {0.05f, -1, 0};
        }
        const float much = mix(0.35f, 1.0f, plan.motion) * (1.0f + 0.2f * plan.fantasy);
        pose.head = {0.24f * much * dice.stray(kFourthSeed, 1), 0.34f * much * dice.stray(kFourthSeed, 2), 0.75f * much * dice.stray(kFourthSeed, 3)};
        stage.add(humanFace(shape, pose), {}, 0);
        return std::move(stage.mesh);
    }
    if (plan.kind == SceneKind::kPerson) {
        float lift = 0;
        const HumanMesh mesh = person({plan, 0}, false, fine, lift);
        const Room room = roomOf(mesh);
        const Vec3 middle = (room.low + room.high) * 0.5f;
        stage.add(mesh, {-middle.x, lift * kHead * 0.55f - room.low.y, -middle.z}, 0);
        const float reach = std::max({(room.high.x - room.low.x) * 0.5f, (room.high.z - room.low.z) * 0.5f, 2.2f}) * 1.12f;
        stage.plate(std::min(reach, 9.0f), 0);
        return std::move(stage.mesh);
    }
    // A lineup, side by side on one floor, to compare how each one reads.
    constexpr int kCount = 4;
    float x = 0, deep = 0;
    for (int i = 0; i < kCount; ++i) {
        float lift = 0;
        const HumanMesh mesh = person({plan, 1 + i}, true, fine, lift);
        const Room room = roomOf(mesh);
        stage.add(mesh, {x - room.low.x, -room.low.y, -(room.low.z + room.high.z) * 0.5f}, i * 8);
        x += room.high.x - room.low.x + 0.7f;
        deep = std::max(deep, (room.high.z - room.low.z) * 0.5f);
    }
    x -= 0.7f;
    for (Vec3& p : stage.mesh.positions) p.x -= x * 0.5f;
    stage.plate(deep * 1.25f, std::max(0.0f, x * 0.5f - deep * 0.55f));
    return std::move(stage.mesh);
}

SceneMesh buildClothes(const ScenePlan& plan, bool fine) {
    const Dice dice{plan, 0};
    HumanShape shape = rollBody(dice);
    rollFeatures(dice, kFirstSeed, kFirstSeed, shape);
    rollExpression(dice, kSecondSeed, shape);
    const Stance stance = rollPose(dice, kSecondSeed, kSecondSeed, false);
    const HumanMesh mesh = dressed(humanForm(shape, stance.pose), plan, stance.lift < 0.05f, fine);
    Stage stage;
    constexpr float kHead = 2.1f;
    const Room room = roomOf(mesh);
    const Vec3 middle = (room.low + room.high) * 0.5f;
    stage.add(mesh, {-middle.x, stance.lift * kHead * 0.55f - room.low.y, -middle.z}, 0);
    stage.plate(std::min(std::max({(room.high.x - room.low.x) * 0.5f, (room.high.z - room.low.z) * 0.5f, 2.2f}) * 1.12f, 9.0f), 0);
    return std::move(stage.mesh);
}

}  // namespace cappuccino
