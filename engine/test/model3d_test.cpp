#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "human.h"
#include "model3d.h"

using namespace cappuccino;

static constexpr int kSize = 200;

static std::vector<uint8_t> draw(ModelScene& scene, ModelView view) {
    std::vector<uint8_t> image(kSize * kSize * 4, 0);
    scene.render(view, kSize, kSize, image.data());
    return image;
}

static ModelView centered() {
    ModelView view;
    view.centerX = kSize / 2.0f;
    view.centerY = kSize / 2.0f;
    view.size = 160.0f;
    return view;
}

static const uint8_t* at(const std::vector<uint8_t>& image, int x, int y) { return image.data() + (y * kSize + x) * 4; }

static int covered(const std::vector<uint8_t>& image) {
    int count = 0;
    for (int i = 3; i < kSize * kSize * 4; i += 4) count += image[i] > 128;
    return count;
}

static void testEveryShapeDraws() {
    ModelScene scene;
    for (const ModelShape shape : {ModelShape::kFigure, ModelShape::kHead, ModelShape::kBox, ModelShape::kSphere,
                                   ModelShape::kCylinder, ModelShape::kHand, ModelShape::kCone}) {
        scene.setShape(shape);
        const auto image = draw(scene, centered());
        assert(covered(image) > 1500);
        assert(at(image, 0, 0)[3] == 0);  // The background stays clear.
    }
}

static void testLightComesFromItsSide() {
    ModelScene scene;
    scene.setShape(ModelShape::kSphere);
    ModelView view = centered();
    view.lightAzimuth = 3.14159f;  // From the left.
    view.lightElevation = 0.3f;
    const auto image = draw(scene, view);
    // Premultiplied and opaque inside, so red alone shows how lit it is.
    assert(at(image, 60, 80)[0] > at(image, 140, 80)[0] + 40);
}

static void testLinesOnlyLeavesTheInsideClear() {
    ModelScene scene;
    scene.setShape(ModelShape::kBox);
    ModelView view = centered();
    view.style = 1;
    view.yaw = 0.6f;
    view.pitch = 0.4f;
    const auto image = draw(scene, view);
    assert(covered(image) > 200);
    assert(covered(image) < 6000);
}

static void testFigureTurnsAndPoses() {
    ModelScene scene;
    const auto front = draw(scene, centered());
    ModelView side = centered();
    side.yaw = 1.5708f;
    const auto turned = draw(scene, side);
    // Seen from the side, the shoulders no longer spread across the picture.
    assert(covered(turned) < covered(front));
    float raised[kFigureJoints * 3];
    std::copy(standardPose(), standardPose() + kFigureJoints * 3, raised);
    raised[5 * 3 + 1] = 8.5f;  // Lift the left wrist above the head.
    raised[4 * 3 + 1] = 7.2f;
    scene.setPose(raised);
    const auto lifted = draw(scene, centered());
    int highest = kSize;
    for (int y = 0; y < kSize && highest == kSize; ++y) {
        for (int x = 0; x < kSize; ++x) {
            if (at(lifted, x, y)[3] > 128) {
                highest = y;
                break;
            }
        }
    }
    int frontHighest = kSize;
    for (int y = 0; y < kSize && frontHighest == kSize; ++y) {
        for (int x = 0; x < kSize; ++x) {
            if (at(front, x, y)[3] > 128) {
                frontHighest = y;
                break;
            }
        }
    }
    assert(highest < frontHighest);
}

static void testObjLoads() {
    ModelScene scene;
    const char* pyramid =
        "# a pyramid\nv 0 1 0\nv -1 0 -1\nv 1 0 -1\nv 1 0 1\nv -1 0 1\n"
        "f 1 2 3\nf 1/1 3/1 4/1\nf 1 4 5\nf -5 -1 -4\nf 2 3 4 5\n";
    assert(scene.loadObj(pyramid));
    assert(scene.shape() == ModelShape::kImported);
    assert(scene.triangleCount() == 6);
    assert(covered(draw(scene, centered())) > 1000);
    assert(!scene.loadObj("nothing here"));
    assert(scene.shape() == ModelShape::kImported);
}

static void testBodiesAndHandsDiffer() {
    ModelScene scene;
    const auto woman = draw(scene, centered());
    scene.setBody(1, HandPose::kRelaxed);
    assert(draw(scene, centered()) != woman);
    scene.setBody(0, HandPose::kRelaxed);
    assert(draw(scene, centered()) == woman);
    scene.setShape(ModelShape::kHand);
    scene.setBody(0, HandPose::kOpen);
    const auto open = draw(scene, centered());
    scene.setBody(0, HandPose::kFist);
    // Fingers folded in leave a compact shape, which fills more of its own height.
    assert(draw(scene, centered()) != open);
}

// Bones only point the way, so limbs of any length, or none, still make a whole body.
static void testOddPosesStayWhole() {
    ModelScene scene;
    float pose[kFigureJoints * 3];
    for (const float stretch : {0.0f, 0.3f, 4.0f}) {
        for (int i = 0; i < kFigureJoints * 3; ++i) pose[i] = standardPose()[i] * stretch;
        scene.setPose(pose);
        int box[4];
        scene.bounds(centered(), kSize, kSize, box);
        // With no bones to follow it may face any way, but it's all there.
        if (stretch > 0.0f) assert(box[3] - box[1] > 100 && box[3] - box[1] < 190);
        assert(covered(draw(scene, centered())) > 500);
    }
}

// What's cut away from the head and hand doesn't count, so both fill their size and sit centered.
static void testCutModelsFillTheirSize() {
    ModelScene scene;
    for (const ModelShape shape : {ModelShape::kHead, ModelShape::kHand}) {
        scene.setShape(shape);
        int box[4];
        ModelView view = centered();
        view.lens = 0.0f;
        scene.bounds(view, kSize, kSize, box);
        assert(std::abs(box[3] - box[1] - 160) < 14);
        assert(std::abs(box[1] + box[3] - kSize) < 8);
    }
}

// Overhead light leaves the neck in the chin's shadow.
static void testPartsShadeEachOther() {
    ModelScene scene;
    scene.setShape(ModelShape::kHead);
    ModelView view = centered();
    view.lightAzimuth = 1.5708f;
    view.lightElevation = 0.5f;
    const auto image = draw(scene, view);
    assert(at(image, 100, 45)[0] > at(image, 100, 145)[0] + 50);
}

static void testDraggedJointsFollowTheFinger() {
    ModelScene scene;
    float before[kFigureJoints * 2], after[kFigureJoints * 2];
    for (const float yaw : {0.0f, 0.4f, 1.2f, 2.8f}) {
        ModelView view = centered();
        view.yaw = yaw;
        view.pitch = 0.12f;
        for (const int joint : {0, 2, 4, 5, 7, 8, 11, 12, 14, 15}) {
            scene.setPose(standardPose());
            scene.jointSpots(view, before);
            // Toward its root, where every limb can reach.
            const int root = joint == 0 ? 1 : joint == 2 ? 9 : joint == 4 || joint == 7 || joint == 11 || joint == 14 ? joint - 1 : joint - 2;
            const float x = before[joint * 2] * 0.7f + before[root * 2] * 0.3f + 4.0f;
            const float y = before[joint * 2 + 1] * 0.7f + before[root * 2 + 1] * 0.3f;
            scene.dragJoint(view, joint, x, y);
            scene.jointSpots(view, after);
            const float miss = std::hypot(after[joint * 2] - x, after[joint * 2 + 1] - y);
            if (miss > 3.0f) std::printf("yaw %.1f joint %d misses by %.1f\n", yaw, joint, miss);
            assert(miss <= 3.0f);
            // The hips stay where they stand.
            assert(std::hypot(after[18] - before[18], after[19] - before[19]) < 0.5f);
        }
    }
    // Pulled out of reach, a hand points there without coming off.
    const ModelView view = centered();
    scene.setPose(standardPose());
    scene.dragJoint(view, 5, 1000.0f, 0.0f);
    scene.jointSpots(view, after);
    for (const float value : after) assert(std::isfinite(value) && std::fabs(value) < 400.0f);
    // A shoulder twists the torso, but never all the way around.
    scene.jointSpots(view, before);
    for (int i = 0; i < 40; ++i) scene.dragJoint(view, 3, -500.0f, before[7]);
    scene.jointSpots(view, after);
    assert(after[6] < before[6] - 2.0f && after[6] > kSize / 2.0f);
    // A pose brought back is the same picture.
    float kept[kPoseValues];
    scene.refine();
    const auto posed = draw(scene, view);
    scene.savePose(kept);
    scene.setPose(standardPose());
    assert(draw(scene, view) != posed);
    scene.restorePose(kept);
    assert(draw(scene, view) == posed);
}

void testScenesAreWholeAndRepeat() {
    const ModelView view = centered();
    for (int kind = 0; kind < kSceneKinds; ++kind) {
        for (uint32_t seed = 1; seed <= 9; ++seed) {
            for (const float far : {0.0f, 0.5f, 1.0f}) {
                ScenePlan plan;
                plan.kind = static_cast<SceneKind>(kind);
                for (uint32_t& each : plan.seeds) each = seed;
                plan.fantasy = far, plan.motion = far, plan.height = seed % 3 * 0.5f;
                // The dice, and then each type in turn.
                plan.type = kSceneTypes[kind] ? static_cast<int>(seed - 1) % (kSceneTypes[kind] + 1) : 0;
                const SceneMesh town = buildScene(plan, seed == 1);
                assert(!town.indices.empty() && town.indices.size() % 3 == 0);
                assert(town.normals.size() == town.positions.size() && town.tones.size() == town.positions.size());
                assert(town.parts.size() == town.positions.size());
                assert(town.indices.size() / 3 < 400000);
                for (const uint32_t index : town.indices) assert(index < town.positions.size());
                for (const Vec3& p : town.positions) assert(std::isfinite(p.x + p.y + p.z) && length(p) < 600.0f);
                for (const Vec3& n : town.normals) assert(std::fabs(length(n) - 1.0f) < 0.01f);
            }
        }
    }
    // Left to the dice, a kind isn't always the same type, and each type can be asked for.
    for (int kind = 0; kind < kSceneKinds; ++kind) {
        std::vector<size_t> sizes;
        for (int type = 1; type <= kSceneTypes[kind]; ++type) {
            ScenePlan plan;
            plan.kind = static_cast<SceneKind>(kind), plan.type = type;
            sizes.push_back(buildScene(plan, false).positions.size());
        }
        std::sort(sizes.begin(), sizes.end());
        assert(std::unique(sizes.begin(), sizes.end()) == sizes.end());
    }
    // The same plan is the same picture, and keeping the shape while rolling the roof isn't.
    ModelScene scene;
    scene.setShape(ModelShape::kScene);
    ScenePlan plan;
    scene.setPlan(plan);
    const auto first = draw(scene, view);
    plan.seeds[kSecondSeed] = 9;
    scene.setPlan(plan);
    assert(draw(scene, view) != first);
    plan.seeds[kSecondSeed] = 1;
    scene.setPlan(plan);
    assert(draw(scene, view) == first);
}

// Keeping a person's body while the pose is rolled leaves their build alone, and feet reach the floor.
void testPeopleStandAndKeep() {
    for (uint32_t seed = 1; seed <= 20; ++seed) {
        ScenePlan plan;
        plan.kind = SceneKind::kPerson;
        for (uint32_t& each : plan.seeds) each = seed;
        plan.fantasy = seed % 3 * 0.5f;
        const SceneMesh still = buildScene(plan, false);
        float lowest = 1e9f;
        for (size_t i = 0; i < still.positions.size(); ++i) {
            if (still.parts[i] != 200) lowest = std::min(lowest, still.positions[i].y);
        }
        assert(std::fabs(lowest) < 0.01f);
        plan.motion = 1.0f;
        const SceneMesh moving = buildScene(plan, false);
        float moved = 0.0f;
        for (size_t i = 0; i < std::min(still.positions.size(), moving.positions.size()); i += 50) moved += length(still.positions[i] - moving.positions[i]);
        assert(moved > 1.0f);
    }
}

// With the arms up, the side of the body rises to them in a slope, not out in a wing.
static void testRaisedArmsLeaveTheRibs() {
    for (const float man : {0.0f, 1.0f}) {
        HumanShape shape;
        shape.man = man;
        HumanPose pose;
        for (int side = 0; side < 2; ++side) {
            pose.upperArm[side] = pose.forearm[side] = {std::cos(1.05f), std::sin(1.05f), 0};
            pose.thigh[side] = pose.shin[side] = {0.08f, -1, 0};
        }
        const HumanMesh mesh = humanPerson(shape, pose, false);
        float low = 1e9f, crown = -1e9f, wide = 0.0f;
        for (const Vec3 p : mesh.positions) low = std::min(low, p.y);
        for (const Vec3 p : mesh.positions) if (std::fabs(p.x) < 0.3f) crown = std::max(crown, p.y);
        const float tall = crown - low;
        for (const Vec3 p : mesh.positions) {
            if (std::fabs(p.y - low - tall * 0.74f) < tall * 0.01f) wide = std::max(wide, std::fabs(p.x) / tall);
        }
        assert(wide > 0.08f && wide < 0.118f);
    }
}

int main() {
    testRaisedArmsLeaveTheRibs();
    testPeopleStandAndKeep();
    testScenesAreWholeAndRepeat();
    testDraggedJointsFollowTheFinger();
    testEveryShapeDraws();
    testLightComesFromItsSide();
    testLinesOnlyLeavesTheInsideClear();
    testFigureTurnsAndPoses();
    testObjLoads();
    testBodiesAndHandsDiffer();
    testOddPosesStayWhole();
    testPartsShadeEachOther();
    testCutModelsFillTheirSize();
    std::printf("model3d tests passed\n");
    return 0;
}
