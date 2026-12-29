#pragma once

#include <cstdint>
#include <vector>

#include "vec3.h"

namespace cappuccino {

// Realistic bodies, heads, and hands from one baked mesh, posed by a skeleton.

enum class HandPose { kRelaxed = 0, kOpen = 1, kFist = 2, kPoint = 3, kHold = 4 };
constexpr int kHandPoses = 5;

struct HumanMesh {
    std::vector<Vec3> positions;
    std::vector<Vec3> normals;
    std::vector<uint32_t> indices;  // Triangles.
};

// A whole figure about kHumanHeads heads tall, in head units. joints are kFigureJoints points as in
// model3d.h: the way each bone points sets the pose, and the body keeps its own proportions.
HumanMesh humanFigure(int body, const float* joints);
// Where that figure's own joints land, in the same units and in the order of kFigureJoints.
void humanJoints(int body, const float* joints, Vec3* places);
// A head and neck, cut level like a studio bust.
HumanMesh humanHead(int body);
// A right hand cut at the forearm, fingers up and palm toward you.
HumanMesh humanHand(int body, HandPose pose);

}  // namespace cappuccino
