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
    // Only for a HumanShape: how much darker each point is than plaster, and which surface it's on.
    std::vector<float> tones;
    std::vector<uint8_t> parts;
};

// How far a body strays from the baked ones. Every number is a factor, with 1 leaving it alone,
// unless it says otherwise.
struct HumanShape {
    enum Part { kHips, kWaist, kChestPart, kNeckPart, kHeadPart, kShoulders, kUpperArmPart, kForearmPart, kHandPart, kThighPart, kShinPart, kFootPart, kParts };
    struct Size {
        float length = 1.0f, wide = 1.0f, deep = 1.0f;
    };
    float man = 0.0f;  // 0 is the woman's body, 1 the man's, and between them a bit of both.
    Size parts[kParts];
    float belly = 0.0f;  // How far it sticks out, 0 to 1 and more.

    // Features, 0 leaving them alone and 1 a lot more: about how far a cartoon goes.
    struct Features {
        float eyeSize = 0, eyeGap = 0, eyeTilt = 0, noseLong = 0, noseOut = 0, noseWide = 0, mouthWide = 0, lips = 0;
        float chinLong = 0, chinOut = 0, jawWide = 0, cheeks = 0, browOut = 0, skullTall = 0, skullWide = 0, faceLong = 0;
        float ears = 0, earTip = 0, browThick = 0;
    } features;
    // An expression. Pairs are the left side of the body, then the right.
    struct Expression {
        float open = 0;                // The jaw, 0 to 1.
        float smile[2] = {0, 0};       // The corners of the mouth, down at -1 and up at 1.
        float wide = 0;                // Pursed at -1, stretched at 1.
        float upperLip = 0, lowerLip = 0;  // How far each bares the teeth.
        float browIn[2] = {0, 0}, browOut[2] = {0, 0}, pinch = 0;
        float shut[2] = {0, 0};        // The eyes: wide at -1, shut at 1.
        float squint = 0;
        float lookX = 0, lookY = 0;    // Where they look, in radians.
    } expression;
};

// A pose from the turns of the body and the way each limb points, to go with a HumanShape.
// Angles are in radians. Limbs are for the left side, then the right, with x pointing outward.
struct HumanPose {
    struct Turn {
        float lean = 0, roll = 0, yaw = 0;  // Forward, to the figure's right, and to its left.
    };
    Turn hips, chest, head;  // Each as it stands in the room, but the head, which goes from the chest.
    Vec3 upperArm[2], forearm[2];  // From the chest.
    Vec3 thigh[2], shin[2];        // From the way the hips face.
    HandPose hands[2] = {HandPose::kRelaxed, HandPose::kRelaxed};
    float planted = 0.0f;  // At 1, the legs bend so both feet stand on one ground.
};
// [fine] splits the skin once more, for a figure that fills the page.
HumanMesh humanPerson(const HumanShape& shape, const HumanPose& pose, bool fine);
// A bust of the same person, from the neck up.
HumanMesh humanFace(const HumanShape& shape, const HumanPose& pose);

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
