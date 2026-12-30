#pragma once

#include <cstdint>
#include <memory>
#include <vector>

#include "vec3.h"

namespace cappuccino {

// Drawing in 3D: strokes that live in space, and the surfaces they're drawn on. Everything here is plain
// geometry; the renderer draws the meshes. Space runs x to the right, y up, and z toward you, with
// its middle in the middle of the canvas.

enum class SketchPencil { kPencil = 0, kInk = 1, kRibbon = 2, kTube = 3, kHatch = 4, kCharcoal = 5, kDryBrush = 6 };
constexpr int kSketchPencils = 7;

// How every 3D layer is seen. They share one view, so what's drawn on each stays together.
struct SketchView {
    static constexpr float kDistance = 7.0f;  // From the eye to the middle, in units of space.
    static constexpr float kMaxPitch = 1.45f;

    float yaw = 0.0f;
    float pitch = 0.0f;
    float centerX = 0.0f;  // The middle of space, in canvas pixels.
    float centerY = 0.0f;
    float unit = 100.0f;  // Canvas pixels in one unit of space, at the middle.

    Vec3 turn(Vec3 p) const;    // From space to facing you.
    Vec3 unturn(Vec3 q) const;  // And back.
    // Canvas x and y, and how many pixels a unit takes there. z is how near it is.
    struct Spot {
        float x, y, z, unit;
    };
    Spot see(Vec3 p) const;
    void ray(float x, float y, Vec3& from, Vec3& along) const;
};

struct SketchPoint {
    Vec3 place;
    Vec3 normal;      // Of the surface it was drawn on, toward whoever drew it.
    float size;       // Half the stroke's width.
    float pressure;   // 0 to 1.
    float along;      // How far along the stroke as it was drawn, so erasing part of it changes nothing else.
};

struct SketchVertex {
    float x, y, z;
    float nx, ny, nz;
    float u, v;
    float flat;        // Line pencils take their depth from their middle, so crossing lines stay clean.
    uint8_t color[4];  // The last one is the pressure.
    uint8_t kind[4];   // The pencil, then where it sits across a flat band, from 0 to 255.
    uint8_t surface[4];  // The paper, how deep and how big its grain is, and how broken the edges.
};

struct SketchMesh {
    std::vector<SketchVertex> vertices;
    std::vector<uint32_t> indices;
};

struct SketchStroke {
    SketchPencil pencil = SketchPencil::kPencil;
    float color[3] = {0.0f, 0.0f, 0.0f};
    uint32_t seed = 1;
    // The same textures as flat brushes: a surface from papers.h, as in BrushParams.
    uint32_t paper = 0;
    float paperDepth = 0.0f;
    float paperScale = 1.0f;
    float rough = 0.0f;
    float raise = 0.0f;  // How far it's brought forward so it covers what it was drawn over.
    std::vector<SketchPoint> points;

    void build(SketchMesh& out) const;
};

// What one 3D layer holds. It never changes in place, so undo can keep the one before.
struct Sketch {
    std::vector<std::shared_ptr<const SketchStroke>> strokes;

    std::vector<uint8_t> save() const;
    // Null when the bytes aren't a sketch.
    static std::shared_ptr<const Sketch> load(const uint8_t* bytes, size_t size);
    // Adds a finished stroke, in front of the ones it crosses.
    std::shared_ptr<const Sketch> with(std::vector<SketchStroke> added) const;
    // Rubs out what shows under a line on the canvas. Null when it touches nothing.
    std::shared_ptr<const Sketch> without(const SketchView& view, float fromX, float fromY, float toX, float toY,
                                          float radius) const;
    // Moves a place inside a tube to the tube's near side, so you can draw on what you've drawn.
    bool rest(Vec3 eye, Vec3& place, Vec3& normal) const;
};

enum class SketchShape { kSheet = 1, kBall = 2, kCylinder = 3, kBox = 4, kCurve = 5, kFigure = 6, kHead = 7, kScene = 8 };

// The surface the pencil lands on.
class SketchSurface {
public:
    // Sheets face [view]. The rest stand in the middle.
    void set(SketchShape shape, const SketchView& view, float wide);
    // A sheet bent along a line drawn on the canvas. False when the line is too short.
    bool bend(const std::vector<float>& line, const SketchView& view);
    // A body, a head, or a scene to draw on, as triangles, with its middle at zero and height 1.
    void setMesh(SketchShape shape, const std::vector<Vec3>& points, const std::vector<Vec3>& normals,
                 const std::vector<uint32_t>& triangles);
    SketchShape shape() const { return shape_; }
    bool closed() const { return shape_ != SketchShape::kSheet && shape_ != SketchShape::kCurve; }

    bool hit(const SketchView& view, float x, float y, Vec3& place, Vec3& normal) const;
    // Lines to show it by: x1, y1, x2, y2 and how strong, in canvas pixels.
    std::vector<float> lines(const SketchView& view) const;

    void move(Vec3 by) { center_ = center_ + by; }
    void resize(float factor);
    Vec3 center() const { return center_; }
    // Where the handles that move and resize it sit: x and y of each. size is a handle's radius and
    // right the canvas's edge, both in canvas pixels.
    void handles(const SketchView& view, float size, float right, float* spots) const;

private:
    struct Quad {
        int a, b, c, d;
    };
    // Where a body turns away from you, and the lines around it that show its form.
    struct Fold {
        int a, b, left, right;  // An edge and the triangles on its sides.
    };
    struct Slice {
        Vec3 from, to, normal;
    };
    void grid(int rows, int columns, bool around);
    std::vector<float> meshLines(const SketchView& view) const;
    Vec3 placed(const Vec3& p) const { return center_ + p * scale_; }

    SketchShape shape_ = SketchShape::kSheet;
    Vec3 center_;
    float scale_ = 1.0f;
    float reach_ = 1.0f;  // From the middle to the farthest corner, before scaling.
    std::vector<Vec3> points_;
    std::vector<Vec3> normals_;
    std::vector<Quad> quads_;
    std::vector<std::pair<int, int>> edges_;  // The lines that show it.
    std::vector<bool> rim_;                   // Which of those are its border.
    std::vector<uint32_t> triangles_;  // Only what setMesh() made has these.
    std::vector<Fold> folds_;
    std::vector<Slice> slices_;
    // The last lines of a body, since finding which ones are hidden takes a while.
    mutable std::vector<float> seen_;
    mutable float seenFrom_[9] = {};
};

// Turns pen movement into strokes on a surface.
class SketchPen {
public:
    // Every stroke starts as a copy of [fresh], and size is half the width at full pressure.
    SketchPen(const SketchStroke& fresh, float size);
    // False when the pen is off the surface. What it draws when it comes back is a new piece.
    bool add(const SketchView& view, const SketchSurface& surface, const Sketch& sketch, float x, float y, float pressure);
    const std::vector<SketchStroke>& strokes() const { return strokes_; }
    std::vector<SketchStroke> finish();

private:
    SketchStroke fresh_;
    std::vector<SketchStroke> strokes_;
    float size_;
    float along_ = 0.0f;
    float x_ = 0.0f;
    float y_ = 0.0f;
    float pressure_ = 0.0f;
    bool down_ = false;
    bool open_ = false;
};

}  // namespace cappuccino
