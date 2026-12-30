#include "sketch3d.h"

#include <cmath>
#include <cstdio>

using namespace cappuccino;

namespace {
int failures = 0;
void expect(bool ok, const char* what) {
    if (ok) return;
    ++failures;
    std::printf("FAILED: %s\n", what);
}
bool near(float a, float b, float slack = 1e-3f) { return std::fabs(a - b) < slack; }

SketchView someView() {
    SketchView view;
    view.yaw = -0.6f;
    view.pitch = 0.4f;
    view.centerX = 700.0f;
    view.centerY = 500.0f;
    view.unit = 340.0f;
    return view;
}

Sketch drawn(const SketchView& view, const SketchSurface& surface, SketchPencil pencil, const Sketch& before, float y, float from = 560.0f, float to = 840.0f) {
    SketchStroke fresh;
    fresh.pencil = pencil;
    fresh.paper = 3;
    fresh.rough = 0.4f;
    fresh.seed = 9;
    SketchPen pen(fresh, 0.05f);
    for (int i = 0; i <= 30; ++i) pen.add(view, surface, before, from + (to - from) * i / 30, y, 0.8f);
    return *before.with(pen.finish());
}
}  // namespace

int main() {
    const SketchView view = someView();
    const Vec3 p{0.3f, -0.7f, 0.5f};
    const Vec3 back = view.unturn(view.turn(p));
    expect(length(back - p) < 1e-5f, "turning there and back");

    for (const SketchShape shape : {SketchShape::kSheet, SketchShape::kBall, SketchShape::kCylinder, SketchShape::kBox}) {
        SketchSurface surface;
        surface.set(shape, view, 1.0f);
        Vec3 place, normal, eye, along;
        expect(surface.hit(view, 720.0f, 480.0f, place, normal), "the middle of every surface can be drawn on");
        const auto spot = view.see(place);
        expect(near(spot.x, 720.0f, 0.1f) && near(spot.y, 480.0f, 0.1f), "a mark lands under the pen");
        view.ray(720.0f, 480.0f, eye, along);
        expect(dot(normal, along) < 0.0f, "normals face whoever draws");
        expect(!surface.hit(view, 5.0f, 5.0f, place, normal), "outside a surface there's nothing to draw on");
        if (shape == SketchShape::kBall) {
            surface.hit(view, 650.0f, 430.0f, place, normal);
            expect(near(length(place), 1.0f, 0.004f), "a ball is round");
        }
        expect(!surface.lines(view).empty(), "surfaces show");
        const Vec3 by = view.unturn({0.5f, 0.0f, 0.0f});
        surface.move(by);
        expect(length(surface.center() - by) < 1e-5f, "surfaces move");
    }

    SketchSurface curve;
    expect(!curve.bend({10, 10, 14, 12}, view), "a dab doesn't make a sheet");
    std::vector<float> line;
    for (int i = 0; i <= 40; ++i) line.insert(line.end(), {400.0f + i * 15.0f, 500.0f + 90.0f * std::sin(i * 0.2f)});
    expect(curve.bend(line, view), "a line makes a sheet");
    SketchView aside = view;
    aside.yaw += 0.7f;
    aside.pitch += 0.3f;
    Vec3 place, normal;
    expect(curve.hit(aside, 700.0f, 500.0f, place, normal), "you can draw on it from the side");

    SketchSurface sheet;
    sheet.set(SketchShape::kSheet, view, 1.0f);
    const Sketch one = drawn(view, sheet, SketchPencil::kInk, {}, 500.0f);
    expect(one.strokes.size() == 1 && one.strokes[0]->points.size() > 10, "a stroke");
    expect(one.strokes[0]->raise == 0.0f, "the first stroke lies on the surface");
    const Sketch two = drawn(view, sheet, SketchPencil::kPencil, one, 505.0f);
    expect(two.strokes[1]->raise > 0.0f, "a stroke covers what it was drawn over");
    const Sketch apart = drawn(view, sheet, SketchPencil::kPencil, two, 700.0f);
    expect(apart.strokes[2]->raise == 0.0f, "one drawn apart doesn't move");

    for (int pencil = 0; pencil < kSketchPencils; ++pencil) {
        const Sketch sketch = drawn(view, sheet, static_cast<SketchPencil>(pencil), {}, 480.0f);
        SketchMesh mesh;
        sketch.strokes[0]->build(mesh);
        expect(!mesh.indices.empty() && mesh.indices.size() % 3 == 0, "every pencil makes triangles");
        bool fine = true;
        for (const uint32_t i : mesh.indices) fine = fine && i < mesh.vertices.size();
        for (const SketchVertex& v : mesh.vertices) {
            fine = fine && std::isfinite(v.x + v.y + v.z) && near(std::hypot(v.nx, v.ny, v.nz), 1.0f, 0.01f);
        }
        expect(fine, "every pencil's mesh is sound");
        SketchPen tap(*sketch.strokes[0], 0.05f);
        tap.add(view, sheet, {}, 700.0f, 500.0f, 0.5f);
        const auto dot = tap.finish();
        expect(dot.size() == 1 && dot[0].points.size() == 2, "a tap leaves a dot");
    }

    const auto rubbed = one.without(view, 700.0f, 450.0f, 700.0f, 550.0f, 20.0f);
    expect(rubbed && rubbed->strokes.size() == 2, "rubbing across a stroke leaves both ends");
    expect(!one.without(view, 100.0f, 100.0f, 120.0f, 100.0f, 20.0f), "rubbing elsewhere leaves it alone");
    expect(one.strokes.size() == 1, "the sketch before an edit stays as it was, for undo");

    const Sketch tube = drawn(view, sheet, SketchPencil::kTube, {}, 500.0f);
    Vec3 on = tube.strokes[0]->points[8].place, up = tube.strokes[0]->points[8].normal;
    const Vec3 middle = on;
    expect(tube.rest(view.unturn({0, 0, SketchView::kDistance}), on, up), "a pencil finds the tube under it");
    expect(near(length(on - middle), tube.strokes[0]->points[8].size, 0.006f), "and rests on its near side");

    const std::vector<uint8_t> bytes = two.save();
    const auto again = Sketch::load(bytes.data(), bytes.size());
    expect(again && again->strokes.size() == 2, "a sketch comes back");
    if (again) {
        const SketchPoint& before = two.strokes[1]->points[6];
        const SketchPoint& after = again->strokes[1]->points[6];
        expect(length(before.place - after.place) < 5e-4f && near(before.size, after.size, 1e-4f) && near(before.along, after.along) &&
                   dot(before.normal, after.normal) > 0.999f, "right where it was");
    }
    expect(!Sketch::load(bytes.data(), bytes.size() - 5), "half a file isn't a sketch");
    const uint8_t junk[20] = {1, 2, 3};
    expect(!Sketch::load(junk, sizeof(junk)), "neither is something else");

    // A body to draw on: here a small pyramid, whose near face is the one that's hit.
    SketchSurface body;
    body.setMesh(SketchShape::kHead, {{0, 0.5f, 0}, {-0.5f, -0.5f, 0.5f}, {0.5f, -0.5f, 0.5f}, {0, -0.5f, -0.5f}},
                 {{0, 1, 0}, {-0.7f, 0, 0.7f}, {0.7f, 0, 0.7f}, {0, 0, -1}}, {0, 1, 2, 0, 2, 3, 0, 3, 1, 1, 3, 2});
    SketchView front = view;
    front.yaw = front.pitch = 0.0f;
    Vec3 touched, facing;
    expect(body.hit(front, front.centerX, front.centerY, touched, facing) && touched.z > 0.0f && facing.z > 0.0f, "the pencil lands on a model");
    expect(!body.lines(front).empty() && body.lines(front).size() % 5 == 0, "and a model shows its outline");

    std::printf(failures ? "sketch3d: %d failed\n" : "sketch3d: all good\n", failures);
    return failures ? 1 : 0;
}
