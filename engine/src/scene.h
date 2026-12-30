#pragma once

#include <cstdint>
#include <vector>

#include "vec3.h"

namespace cappuccino {

// Places, people, and faces made from a seed, to draw from. The same plan always gives the same
// picture, on Android and the web. Places are in meters, y up, with the front toward you.

enum class SceneKind {
    kHouse = 0, kBuilding = 1, kStreet = 2, kCity = 3, kNature = 4, kPerson = 5, kLineup = 6, kFace = 7,
};
constexpr int kSceneKinds = 8;

// What a seed decides. Each has its own, so you can keep one and roll the rest again.
// Buildings: their shape, roof, windows, and details. Nature: land, rocks, trees, and details.
// People: body, pose, face, and hands. A face: head, features, expression, and turn.
enum ScenePart { kFirstSeed = 0, kSecondSeed = 1, kThirdSeed = 2, kFourthSeed = 3 };

struct ScenePlan {
    SceneKind kind = SceneKind::kHouse;
    uint32_t seeds[4] = {1, 1, 1, 1};
    float fantasy = 0.0f;  // 0 keeps real measures, 1 makes them up. It's the same one all the way.
    float motion = 0.0f;   // 0 is still, 1 leans, bends, and acts.
    float height = 0.35f;  // How tall, or for people how sturdy, 0 to 1.
};

inline bool isPeople(SceneKind kind) { return kind >= SceneKind::kPerson; }

struct SceneMesh {
    std::vector<Vec3> positions;
    std::vector<Vec3> normals;
    std::vector<float> tones;    // How much darker than plaster, 0 to 1.
    std::vector<uint8_t> parts;  // A line shows where two parts meet.
    std::vector<uint32_t> indices;
};

// Without [fine] it comes quicker, for while a slider moves.
SceneMesh buildScene(const ScenePlan& plan, bool fine = true);
SceneMesh buildPeople(const ScenePlan& plan, bool fine);

// A steady roll from 0 to 1 for one thing a seed decides.
inline float sceneRoll(uint32_t seed, uint32_t part, uint32_t key) {
    uint32_t h = seed * 0x9E3779B1u ^ (part + 1) * 0x85EBCA77u ^ key * 0xC2B2AE3Du;
    h = (h ^ h >> 15) * 0x2C1B3C6Du;
    h = (h ^ h >> 12) * 0x297A2D39u;
    return static_cast<float>((h ^ h >> 15) & 0xFFFFFF) / 16777216.0f;
}

}  // namespace cappuccino
