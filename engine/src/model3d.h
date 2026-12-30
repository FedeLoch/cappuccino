#pragma once

#include <cstdint>
#include <string>
#include <vector>

#include "human.h"
#include "scene.h"
#include "vec3.h"

namespace cappuccino {

// The 3D drawing aid: realistic bodies, heads, and hands, simple forms, and imported models, drawn on the CPU
// so it works the same on Android and the web. Output is premultiplied RGBA, rows from the top.

enum class ModelShape { kFigure = 0, kHead = 1, kBox = 2, kSphere = 3, kCylinder = 4, kImported = 5, kHand = 6, kCone = 7, kScene = 8 };

// Figure joints, in this order: head top, chin, neck, left shoulder, elbow, wrist, right
// shoulder, elbow, wrist, pelvis, left hip, knee, ankle, right hip, knee, ankle. "Left" is the
// figure's own left, which faces you on the right of the picture.
constexpr int kFigureJoints = 16;
// A pose with the spot it stands around: its joints, then the figure's middle.
constexpr int kPoseValues = kFigureJoints * 3 + 3;

struct ModelView {
    float yaw = 0.0f;    // Turn around the vertical axis, in radians.
    float pitch = 0.0f;  // Tip toward or away from you, in radians.
    float lens = 0.3f;   // 0 is flat, 1 is a wide angle with strong foreshortening.
    float centerX = 0.0f;  // Where the model's middle lands, in output pixels.
    float centerY = 0.0f;
    float size = 100.0f;   // The model's height in output pixels.
    float lightAzimuth = 2.4f;    // Where the light comes from on screen: 0 right, pi/2 top.
    float lightElevation = 0.6f;  // 0 grazes the surface, pi/2 comes straight from you.
    int style = 0;                // 0 shaded with lines, 1 lines only, for tracing.
};

class ModelScene {
public:
    ModelScene();

    void setShape(ModelShape shape);
    // Whose body, 0 a woman's or 1 a man's, and how the hand model is posed.
    void setBody(int body, HandPose hand);
    // kFigureJoints points in head units: x to the picture's right, y up, z toward you.
    void setPose(const float* joints);
    // The pose as kPoseValues floats, to bring back a figure posed by hand right where it stood.
    void savePose(float* values);
    void restorePose(const float* values);
    // Where each joint shows, as x and y in output pixels.
    void jointSpots(const ModelView& view, float* spots);
    // Brings one joint under a spot. A hand or foot takes its whole limb along, an elbow or knee turns
    // the limb from its root, the neck bends the torso, a shoulder twists it, and the head tips.
    // It draws faster until refine().
    void dragJoint(const ModelView& view, int joint, float x, float y);
    // Goes back to full quality after dragging.
    void refine();
    // Reads the vertices and faces of a Wavefront OBJ file. False when there's nothing to draw.
    bool loadObj(const std::string& text);
    // Which place, person, or face kScene shows.
    void setPlan(const ScenePlan& plan);
    const ScenePlan& plan() const { return plan_; }
    // A copy of what the 3D aid shows, to draw on: a figure as it's posed, a head, or the scene.
    ModelScene toDrawOn(ModelShape shape) const;
    ModelShape shape() const { return shape_; }
    // Its surface, with the middle at zero and height 1, to draw on in 3D.
    void surface(std::vector<Vec3>& points, std::vector<Vec3>& normals, std::vector<uint32_t>& triangles) {
        if (stale_) rebuild();
        points = positions_;
        normals = normals_;
        triangles = indices_;
    }
    size_t triangleCount() {
        if (stale_) rebuild();
        return indices_.size() / 3;
    }

    // The output pixels the model covers: left, top, right, bottom.
    void bounds(const ModelView& view, int width, int height, int* box);
    // Draws over clear premultiplied RGBA, width * height * 4 bytes, rows from the top. Only
    // pixels inside the model's bounds are written.
    void render(const ModelView& view, int width, int height, uint8_t* rgba);

private:
    struct Projected {
        float x, y, depth;
        Vec3 place;  // Turned to face you, before the lens.
        Vec3 normal;
        Vec3 local;
        float open;
    };
    // What the light sees first, to tell what stands in its shadow.
    struct ShadowMap {
        int size = 0;
        float reach = 1.0f;
        Vec3 across, up, toward;
        std::vector<float> nearest;
        float litAt(Vec3 place, Vec3 normal) const;
    };

    void rebuild();
    // Whether it's soft like skin, and whether it's built of flat walls.
    bool fleshy() const;
    bool built() const { return shape_ == ModelShape::kScene && !isPeople(plan_.kind); }
    void addHuman(HumanMesh mesh);
    void addScene(SceneMesh mesh);
    void addSphere();
    void addBox(Vec3 half, float bevel);
    // Turns a profile, from the top down as pairs of radius and height, around the middle.
    // Each piece of it is a surface of its own, with a hard edge between it and the next.
    void addTurned(const std::vector<std::vector<Vec3>>& pieces);
    void addImported();
    void addPoint(Vec3 position, Vec3 normal, Vec3 local, int part);
    void fit();
    void findOpenness();
    void project(const ModelView& view, float scale, float offsetX, float offsetY, std::vector<Projected>& out) const;
    ShadowMap shadowFrom(const std::vector<Projected>& points, Vec3 light, int size) const;
    void renderStrip(const ModelView& view, int scale, const ShadowMap& shadow, uint8_t* rgba, int width, int left,
                     int top, int right, int bottom) const;

    bool stale_ = true;  // Whether the shape changed since it was last built.
    ModelShape shape_ = ModelShape::kFigure;
    int body_ = 0;
    HandPose hand_ = HandPose::kRelaxed;
    ScenePlan plan_;
    float joints_[kFigureJoints * 3] = {};
    Vec3 middle_;          // What sits at the view's center, in the shape's own units.
    bool pinned_ = false;  // Keeps the middle still while the figure is posed, so its feet don't slide.
    bool rough_ = false;
    std::vector<Vec3> importedPositions_;
    std::vector<uint32_t> importedIndices_;

    std::vector<Vec3> positions_;
    std::vector<Vec3> normals_;
    std::vector<Vec3> local_;    // Each vertex on its unit shape, for construction lines. A scene keeps its tone in x.
    std::vector<float> open_;    // How much of its surroundings each vertex sees, 0 to 1.
    std::vector<uint8_t> part_;  // Which surface each vertex belongs to; surfaces meet at hard edges.
    std::vector<uint32_t> indices_;
};

// The standing pose every figure starts from, in head units, as kFigureJoints * 3 floats.
const float* standardPose();

}  // namespace cappuccino
