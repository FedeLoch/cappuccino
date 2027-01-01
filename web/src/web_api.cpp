// The web counterpart of app/src/main/cpp/jni.cpp: a small C API over the shared engine.
//
// JavaScript writes pen samples, points, and brush tips straight into fixed buffers on the wasm
// heap, so a stroke frame copies nothing and allocates nothing on either side of the boundary.

#include <emscripten/emscripten.h>
#include <emscripten/html5.h>

#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include "model3d.h"
#include "papers.h"
#include "photo.h"
#include "renderer.h"

using cappuccino::BrushParams;
using cappuccino::Renderer;
using cappuccino::Sample;

namespace {

constexpr int kMaxSamples = 1024;
constexpr int kMaxPoints = 8192;
constexpr int kSampleFloats = sizeof(Sample) / sizeof(float);

EMSCRIPTEN_WEBGL_CONTEXT_HANDLE context = 0;
std::unique_ptr<Renderer> renderer;
Sample samples[kMaxSamples];
Sample predicted[kMaxSamples];
float points[kMaxPoints * 2];
uint8_t tip[cappuccino::kTipSize * cappuccino::kTipSize];
// The surface that comes with a brush, and a photo one is made from, kPhotoSize across in RGBA.
uint8_t ownPaper[cappuccino::kPaperSize * cappuccino::kPaperSize];
std::vector<uint8_t> photo;
// A 3x3 row-major canvas-to-screen transform, as android.graphics.Matrix stores it.
float view[9] = {1, 0, 0, 0, 1, 0, 0, 0, 1};
// Screen pixels with y down to clip space, column-major.
float projection[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
int bufferWidth = 1;
int bufferHeight = 1;
int canvasWidth = 1;
int canvasHeight = 1;
// The 3D drawing aid, and the pixels of its last preview.
cappuccino::ModelScene modelScene;
std::vector<uint8_t> modelPixels;
std::vector<uint8_t> sketchBytes;

// A view from cap_points(): yaw, pitch, lens, center x, center y, size, light direction, light
// height, and style, as ModelView in model3d.h.
cappuccino::ModelView modelView() {
    cappuccino::ModelView view;
    view.yaw = points[0];
    view.pitch = points[1];
    view.lens = points[2];
    view.centerX = points[3];
    view.centerY = points[4];
    view.size = points[5];
    view.lightAzimuth = points[6];
    view.lightElevation = points[7];
    view.style = static_cast<int>(points[8]);
    return view;
}

}  // namespace

extern "C" {

// The page creates the WebGL 2 context first with the attributes it wants (desynchronized among
// them, which Emscripten can't ask for), so this call picks up that same context.
EMSCRIPTEN_KEEPALIVE int cap_init() {
    EmscriptenWebGLContextAttributes attributes;
    emscripten_webgl_init_context_attributes(&attributes);
    attributes.majorVersion = 2;
    attributes.minorVersion = 0;
    attributes.alpha = false;
    attributes.depth = false;
    attributes.stencil = false;
    attributes.antialias = false;
    attributes.preserveDrawingBuffer = true;
    attributes.powerPreference = EM_WEBGL_POWER_PREFERENCE_HIGH_PERFORMANCE;
    context = emscripten_webgl_create_context("#canvas", &attributes);
    if (context <= 0) return 0;
    emscripten_webgl_make_context_current(context);
    return 1;
}

// Starts an empty artwork of this size, without layers, dropping the one before it.
EMSCRIPTEN_KEEPALIVE void cap_open(int width, int height) {
    renderer.reset();
    canvasWidth = width;
    canvasHeight = height;
    renderer = std::make_unique<Renderer>(width, height);
}

EMSCRIPTEN_KEEPALIVE void cap_create_layer(int id) { renderer->createLayer(id); }
EMSCRIPTEN_KEEPALIVE void cap_set_active_layer(int id) { renderer->setActiveLayer(id); }
EMSCRIPTEN_KEEPALIVE void cap_set_layer_mask(int id, int maskId, int enabled) {
    renderer->setLayerMask(id, maskId, enabled != 0);
}
EMSCRIPTEN_KEEPALIVE void cap_set_layer_properties(int id, float opacity, int visible, int blend,
                                                   int clip) {
    renderer->setLayerProperties(id, opacity, visible != 0,
                                 static_cast<cappuccino::BlendMode>(blend), clip != 0);
}
EMSCRIPTEN_KEEPALIVE void cap_set_layer_order(const int* ids, int count) {
    renderer->setLayerOrder(ids, count);
}
EMSCRIPTEN_KEEPALIVE void cap_mark_layer_dirty(int id) { renderer->markLayerDirty(id); }
EMSCRIPTEN_KEEPALIVE void cap_delete_layer(int id) { renderer->deleteLayer(id); }
EMSCRIPTEN_KEEPALIVE void cap_duplicate_layer(int id, int newId) { renderer->duplicateLayer(id, newId); }
EMSCRIPTEN_KEEPALIVE void cap_merge_layer_down(int id, int belowId) { renderer->mergeLayerDown(id, belowId); }
EMSCRIPTEN_KEEPALIVE void cap_create_mask(int id, int maskId) { renderer->createMask(id, maskId); }
EMSCRIPTEN_KEEPALIVE void cap_apply_mask(int id) { renderer->applyMask(id); }
EMSCRIPTEN_KEEPALIVE void cap_clear_selection() { renderer->clearSelection(); }
// Selects the closed shape in cap_points(), count points long: mode 0 replaces, 1 adds, 2 removes.
EMSCRIPTEN_KEEPALIVE void cap_set_selection_polygon(int count, int mode) {
    if (count > kMaxPoints) count = kMaxPoints;
    renderer->setSelectionPolygon(points, count, mode);
}
EMSCRIPTEN_KEEPALIVE void cap_select_color_at(int x, int y, int tolerance, int mode) {
    renderer->selectColorAt(x, y, tolerance, mode);
}
EMSCRIPTEN_KEEPALIVE void cap_invert_selection() { renderer->invertSelection(); }
EMSCRIPTEN_KEEPALIVE int cap_select_layer(int id, int mode) { return renderer->selectLayer(id, mode) ? 1 : 0; }
// Writes the selection's left, top, right, and bottom to cap_points(); returns 0 when nothing is selected.
EMSCRIPTEN_KEEPALIVE int cap_selection_bounds() {
    int bounds[4] = {};
    if (!renderer->selectionBounds(bounds)) return 0;
    for (int i = 0; i < 4; ++i) points[i] = static_cast<float>(bounds[i]);
    return 1;
}
EMSCRIPTEN_KEEPALIVE void cap_set_selection_feather(int radius) { renderer->setSelectionFeather(radius); }
EMSCRIPTEN_KEEPALIVE void cap_copy_selection_to_layer(int newId, int cut) {
    renderer->copySelectionToLayer(newId, cut != 0);
}
EMSCRIPTEN_KEEPALIVE int cap_has_selection() { return renderer->hasSelection() ? 1 : 0; }
EMSCRIPTEN_KEEPALIVE void cap_read_layer_thumbnail(int id, int width, int height, void* pixels) {
    renderer->readLayerThumbnail(id, width, height, pixels);
}
EMSCRIPTEN_KEEPALIVE void cap_write_layer(int id, const void* pixels) {
    renderer->writeLayer(id, pixels);
}

// Writes what changed on a layer since the last call into rect as left, top, right, bottom,
// and returns 0 when nothing did.
EMSCRIPTEN_KEEPALIVE int cap_take_layer_dirty(int id, int* rect) {
    const cappuccino::Rect dirty = renderer->takeLayerDirty(id);
    if (dirty.empty()) return 0;
    rect[0] = dirty.left;
    rect[1] = dirty.top;
    rect[2] = dirty.right;
    rect[3] = dirty.bottom;
    return 1;
}

EMSCRIPTEN_KEEPALIVE void cap_read_layer_region(int id, int left, int top, int right, int bottom,
                                                void* pixels) {
    renderer->readLayerRegion(id, {left, top, right, bottom}, pixels);
}

EMSCRIPTEN_KEEPALIVE void cap_read_layer(int id, void* pixels) { renderer->readLayer(id, pixels); }

// The flattened color under a canvas point, as 0xRRGGBB-style packed bytes from the engine.
EMSCRIPTEN_KEEPALIVE uint32_t cap_pick_color(int x, int y) { return renderer->pickColor(x, y); }
EMSCRIPTEN_KEEPALIVE uint32_t cap_pick_layer_color(int x, int y) { return renderer->pickLayerColor(x, y); }

EMSCRIPTEN_KEEPALIVE void cap_read_composite(int width, int height, void* pixels) {
    renderer->readComposite(width, height, pixels);
}

EMSCRIPTEN_KEEPALIVE float* cap_samples() { return &samples[0].x; }
EMSCRIPTEN_KEEPALIVE float* cap_predicted() { return &predicted[0].x; }
EMSCRIPTEN_KEEPALIVE float* cap_points() { return points; }
EMSCRIPTEN_KEEPALIVE uint8_t* cap_tip() { return tip; }
EMSCRIPTEN_KEEPALIVE float* cap_view() { return view; }
EMSCRIPTEN_KEEPALIVE int cap_max_samples() { return kMaxSamples; }
EMSCRIPTEN_KEEPALIVE int cap_max_points() { return kMaxPoints; }
EMSCRIPTEN_KEEPALIVE int cap_sample_floats() { return kSampleFloats; }

EMSCRIPTEN_KEEPALIVE void cap_resize(int width, int height) {
    bufferWidth = width;
    bufferHeight = height;
    projection[0] = 2.0f / width;
    projection[5] = -2.0f / height;
    projection[12] = -1.0f;
    projection[13] = 1.0f;
}

// Writes a size x size picture of paint on a paper into cap_tip().
EMSCRIPTEN_KEEPALIVE void cap_paper_swatch(int paper, int size) {
    if (size * size <= static_cast<int>(sizeof(tip))) cappuccino::paperSwatch(paper, size, tip);
}

// The surface a brush brings along, read when it paints on paper kOwnPaper.
EMSCRIPTEN_KEEPALIVE uint8_t* cap_own_paper() { return ownPaper; }

// The same picture as cap_paper_swatch, on cap_own_paper().
EMSCRIPTEN_KEEPALIVE void cap_own_paper_swatch(int size) {
    if (size * size <= static_cast<int>(sizeof(tip))) cappuccino::paperSwatch(ownPaper, size, tip);
}

// Where a photo goes, as RGBA cap_photo_size() across.
EMSCRIPTEN_KEEPALIVE uint8_t* cap_photo() {
    photo.resize(static_cast<size_t>(cappuccino::kPhotoSize) * cappuccino::kPhotoSize * 4);
    return photo.data();
}
EMSCRIPTEN_KEEPALIVE int cap_photo_size() { return cappuccino::kPhotoSize; }

// Turns cap_photo() into a surface in cap_own_paper().
EMSCRIPTEN_KEEPALIVE void cap_photo_paper(int darkPaints) {
    const std::vector<uint8_t> heights = cappuccino::photoPaper(cap_photo(), darkPaints != 0);
    std::copy(heights.begin(), heights.end(), ownPaper);
}

// Cuts a tip from cap_own_paper() into cap_tip().
EMSCRIPTEN_KEEPALIVE void cap_photo_tip(int stamp) {
    const std::vector<uint8_t> cut = cappuccino::photoTip({ownPaper, ownPaper + sizeof(ownPaper)}, stamp != 0);
    std::copy(cut.begin(), cut.end(), tip);
}

// Paints a stroke with cap_tip() on cap_own_paper() over cap_photo(), as width x height alphas.
EMSCRIPTEN_KEEPALIVE void cap_stroke_picture(float diameter, float minScale, float spacing, float flow, float scatter, float sizeJitter,
                                             float angleJitter, float depth, float scale, int width, int height) {
    if (width * height > cappuccino::kPhotoSize * cappuccino::kPhotoSize * 4) return;
    cappuccino::strokePicture({tip, tip + sizeof(tip)}, {ownPaper, ownPaper + sizeof(ownPaper)},
                              {diameter, minScale, spacing, flow, scatter, sizeJitter, angleJitter, depth, scale}, width, height, cap_photo());
}

// Takes the same brush settings as NativeEngine.beginStroke on Android. The tip, when used, is
// read from cap_tip().
EMSCRIPTEN_KEEPALIVE void cap_begin_stroke(float diameter, float red, float green, float blue,
                                           float flow, float minScale, float spacingRatio,
                                           float pressureFlow, float hardness, float grain,
                                           int eraser, int smudge, float pressureGamma,
                                           float scatter, float sizeJitter, float angleJitter,
                                           float shadeJitter, float hueJitter, int useTip,
                                           int alphaLock, int followStroke, float taper,
                                           float wet, int paper, float paperDepth, float paperScale,
                                           float rough) {
    BrushParams brush;
    brush.diameter = diameter;
    brush.color[0] = red;
    brush.color[1] = green;
    brush.color[2] = blue;
    brush.shape.flow = flow;
    brush.shape.minScale = minScale;
    brush.shape.spacingRatio = spacingRatio;
    brush.shape.pressureFlow = pressureFlow;
    brush.shape.pressureGamma = pressureGamma;
    brush.shape.scatter = scatter;
    brush.shape.sizeJitter = sizeJitter;
    brush.shape.angleJitter = angleJitter;
    brush.shape.shadeJitter = shadeJitter;
    brush.shape.hueJitter = hueJitter;
    brush.shape.followStroke = followStroke != 0;
    brush.shape.taper = taper;
    brush.wet = wet;
    brush.paper = paper;
    brush.paperDepth = paperDepth;
    brush.paperScale = paperScale;
    brush.rough = rough;
    brush.hardness = hardness;
    brush.grain = grain;
    brush.eraser = eraser != 0;
    brush.smudge = smudge != 0;
    brush.alphaLock = alphaLock != 0;
    if (useTip) brush.tip.assign(tip, tip + sizeof(tip));
    if (paper == cappuccino::kOwnPaper) brush.ownPaper.assign(ownPaper, ownPaper + sizeof(ownPaper));
    renderer->beginStroke(brush);
}

// Adds the first count samples to the stroke and shows the predicted ones on top, drawing only
// the part of the screen that changed.
EMSCRIPTEN_KEEPALIVE void cap_draw(int count, int predictedCount, int end) {
    if (count > kMaxSamples) count = kMaxSamples;
    if (predictedCount > kMaxSamples) predictedCount = kMaxSamples;
    renderer->drawFront(projection, view, bufferWidth, bufferHeight, samples, count, predicted,
                        predictedCount, end != 0);
}

EMSCRIPTEN_KEEPALIVE void cap_cancel_stroke() { renderer->cancelStroke(); }

EMSCRIPTEN_KEEPALIVE void cap_compose() {
    renderer->compose(projection, view, bufferWidth, bufferHeight);
}

EMSCRIPTEN_KEEPALIVE int cap_undo() { return renderer->undo() ? 1 : 0; }
EMSCRIPTEN_KEEPALIVE int cap_redo() { return renderer->redo() ? 1 : 0; }

EMSCRIPTEN_KEEPALIVE int cap_fill_at(int x, int y, float red, float green, float blue) {
    const float color[3] = {red, green, blue};
    return renderer->fillAt(x, y, color) ? 1 : 0;
}

// Fills the closed shape in cap_points(), count points long.
EMSCRIPTEN_KEEPALIVE int cap_fill_polygon(int count, float red, float green, float blue,
                                          float opacity) {
    if (count > kMaxPoints) count = kMaxPoints;
    const float color[3] = {red, green, blue};
    return renderer->fillPolygon(points, count, color, opacity, false, false) ? 1 : 0;
}

// Previews a gradient from (x1, y1) to (x2, y2), or ends the preview.
EMSCRIPTEN_KEEPALIVE void cap_set_gradient(int active, float x1, float y1, float x2, float y2,
                                           float red, float green, float blue) {
    const float line[4] = {x1, y1, x2, y2};
    const float color[3] = {red, green, blue};
    renderer->setGradientPreview(active != 0, line, color);
}

EMSCRIPTEN_KEEPALIVE void cap_commit_gradient() { renderer->commitGradient(); }

// Previews the layer under the 3x3 row-major transform in cap_points(), or ends it when id is 0.
EMSCRIPTEN_KEEPALIVE void cap_set_layer_transform(int id) { renderer->setLayerTransform(id, points); }
EMSCRIPTEN_KEEPALIVE void cap_commit_layer_transform() { renderer->commitLayerTransform(); }

EMSCRIPTEN_KEEPALIVE void cap_begin_liquify(int id) { renderer->beginLiquify(id); }
EMSCRIPTEN_KEEPALIVE void cap_liquify_dab(float fromX, float fromY, float toX, float toY,
                                          float radius, float strength, int mode) {
    renderer->liquifyDab(fromX, fromY, toX, toY, radius, strength,
                         static_cast<cappuccino::LiquifyMode>(mode));
}
EMSCRIPTEN_KEEPALIVE void cap_commit_liquify() { renderer->commitLiquify(); }
EMSCRIPTEN_KEEPALIVE void cap_cancel_liquify() { renderer->cancelLiquify(); }
// Warps with cap_points(): left, top, right, bottom, then 16 control points as x and y.
EMSCRIPTEN_KEEPALIVE void cap_warp() { renderer->warp(points, points + 4); }
// Writes a layer's drawn box to cap_points() and returns 1, or 0 when it's empty.
EMSCRIPTEN_KEEPALIVE int cap_layer_bounds(int id) {
    int box[4];
    if (!renderer->layerBounds(id, box)) return 0;
    for (int i = 0; i < 4; ++i) points[i] = static_cast<float>(box[i]);
    return 1;
}

// Previews hue, saturation, brightness, shadows, midtones, and highlights from cap_points().
EMSCRIPTEN_KEEPALIVE void cap_set_adjustment(int active) {
    renderer->setAdjustment(active != 0, points);
}
// A chained commit undoes together with the one before it.
EMSCRIPTEN_KEEPALIVE void cap_commit_adjustment(int chained) { renderer->commitAdjustment(chained != 0); }

// Previews a filter with the four values in cap_points() and a color.
EMSCRIPTEN_KEEPALIVE void cap_set_filter(int active, int kind, float red, float green, float blue) {
    const float color[3] = {red, green, blue};
    renderer->setFilter(active != 0, kind, points, color);
}
EMSCRIPTEN_KEEPALIVE void cap_commit_filter() { renderer->commitFilter(); }

// The Curves table: JavaScript writes 256 entries of red, green, blue, and all into cap_curves().
uint8_t curvesTable[256 * 4];
EMSCRIPTEN_KEEPALIVE uint8_t* cap_curves() { return curvesTable; }
EMSCRIPTEN_KEEPALIVE void cap_set_curves() { renderer->setCurves(curvesTable); }
// An adjustment layer's filter, with its values in cap_points() and, for Curves, its table in
// cap_curves(). A kind of 0 makes it an ordinary layer again.
EMSCRIPTEN_KEEPALIVE void cap_set_layer_adjustment(int id, int kind, float red, float green, float blue, int curves) {
    const float color[3] = {red, green, blue};
    renderer->setLayerAdjustment(id, kind, points, color, curves ? curvesTable : nullptr);
}
EMSCRIPTEN_KEEPALIVE void cap_read_adjusted_layer(int id, int width, int height, int clipped, void* pixels) {
    renderer->readAdjustedLayer(id, width, height, clipped != 0, pixels);
}
EMSCRIPTEN_KEEPALIVE void cap_hide_outside_selection(int id) { renderer->hideOutsideSelection(id); }
EMSCRIPTEN_KEEPALIVE int cap_copy_to_clipboard(int cut, int merged) { return renderer->copyToClipboard(cut != 0, merged != 0); }
EMSCRIPTEN_KEEPALIVE int cap_paste_clipboard(int newId) { return renderer->pasteClipboard(newId); }
EMSCRIPTEN_KEEPALIVE void cap_set_clone(int on, float dx, float dy) { renderer->setClone(on != 0, dx, dy); }
EMSCRIPTEN_KEEPALIVE void cap_set_reference_layer(int id) { renderer->setReferenceLayer(id); }

// Sets the frames guide from cap_points(): left, top, right, bottom for each of count frames.
EMSCRIPTEN_KEEPALIVE void cap_set_frames(int count) { renderer->setFrames(points, count * 4); }

EMSCRIPTEN_KEEPALIVE void cap_set_view_options(int mode, int guide) {
    renderer->setViewOptions(mode, guide);
}

// Mirrors strokes around (x, y), or around the middle of the canvas when x is negative.
// Vanishing points as x and y pairs, read from the points buffer.
EMSCRIPTEN_KEEPALIVE void cap_set_perspective(int count) {
    renderer->setPerspective(points, count);
}

EMSCRIPTEN_KEEPALIVE void cap_set_figure(float top, float bottom, float divisions) {
    renderer->setFigureGuide(top, bottom, divisions);
}

EMSCRIPTEN_KEEPALIVE void cap_set_symmetry(int mode, float x, float y) {
    if (x < 0) {
        x = canvasWidth / 2.0f;
        y = canvasHeight / 2.0f;
    }
    renderer->setSymmetry(mode, x, y);
}

// 3D layers, as the sketch functions in jni.cpp.
EMSCRIPTEN_KEEPALIVE void cap_make_sketch(int id) { renderer->makeSketch(id); }
EMSCRIPTEN_KEEPALIVE void cap_flatten_sketch(int id) { renderer->flattenSketch(id); }
// The saved strokes of a 3D layer, sized by cap_sketch_size().
EMSCRIPTEN_KEEPALIVE uint8_t* cap_read_sketch(int id) {
    sketchBytes = renderer->readSketch(id);
    return sketchBytes.data();
}
EMSCRIPTEN_KEEPALIVE int cap_sketch_size() { return static_cast<int>(sketchBytes.size()); }
EMSCRIPTEN_KEEPALIVE int cap_write_sketch(int id, const uint8_t* bytes, int size) {
    return renderer->writeSketch(id, bytes, static_cast<size_t>(size)) ? 1 : 0;
}
EMSCRIPTEN_KEEPALIVE void cap_set_sketch_view(float yaw, float pitch) { renderer->setSketchView(yaw, pitch); }
EMSCRIPTEN_KEEPALIVE float cap_sketch_yaw() { return renderer->sketchView().yaw; }
EMSCRIPTEN_KEEPALIVE float cap_sketch_pitch() { return renderer->sketchView().pitch; }
EMSCRIPTEN_KEEPALIVE void cap_turn_sketch(float yaw, float pitch) { renderer->turnSketch(yaw, pitch); }
EMSCRIPTEN_KEEPALIVE void cap_settle_sketches() { renderer->settleSketches(); }
EMSCRIPTEN_KEEPALIVE void cap_set_sketch_surface(int shape) {
    if (shape < static_cast<int>(cappuccino::SketchShape::kFigure)) return renderer->setSketchSurface(shape);
    // The same body and pose as the 3D aid, without changing it.
    const auto kind = static_cast<cappuccino::SketchShape>(shape);
    const cappuccino::ModelShape shown = kind == cappuccino::SketchShape::kHead    ? cappuccino::ModelShape::kHead
                                        : kind == cappuccino::SketchShape::kScene ? cappuccino::ModelShape::kScene
                                                                                  : cappuccino::ModelShape::kFigure;
    cappuccino::ModelScene scene = modelScene.toDrawOn(shown);
    std::vector<cappuccino::Vec3> places, normals;
    std::vector<uint32_t> triangles;
    scene.surface(places, normals, triangles);
    renderer->setSketchModel(kind, places, normals, triangles);
}
EMSCRIPTEN_KEEPALIVE int cap_sketch_surface() { return renderer->sketchSurface(); }
EMSCRIPTEN_KEEPALIVE void cap_set_sketch_guide(float handle) { renderer->setSketchGuide(handle); }
EMSCRIPTEN_KEEPALIVE void cap_sketch_down(int pencil, float diameter, float red, float green, float blue, int paper,
                                          float paperDepth, float paperScale, float rough, int erase, int draws, float x,
                                          float y, float pressure, float reach) {
    cappuccino::SketchStroke fresh;
    fresh.pencil = static_cast<cappuccino::SketchPencil>(pencil);
    fresh.color[0] = red;
    fresh.color[1] = green;
    fresh.color[2] = blue;
    fresh.paper = static_cast<uint32_t>(paper);
    fresh.paperDepth = paperDepth;
    fresh.paperScale = paperScale;
    fresh.rough = rough;
    renderer->sketchDown(fresh, diameter, erase != 0, draws != 0, x, y, pressure, reach);
}
EMSCRIPTEN_KEEPALIVE void cap_sketch_move(float x, float y, float pressure) { renderer->sketchMove(x, y, pressure); }
EMSCRIPTEN_KEEPALIVE int cap_sketch_up() { return static_cast<int>(renderer->sketchUp()); }
EMSCRIPTEN_KEEPALIVE void cap_sketch_cancel() { renderer->sketchCancel(); }

// The 3D drawing aid, as the model functions in jni.cpp.
EMSCRIPTEN_KEEPALIVE void cap_model_shape(int shape) { modelScene.setShape(static_cast<cappuccino::ModelShape>(shape)); }

EMSCRIPTEN_KEEPALIVE void cap_model_body(int body, int hand) { modelScene.setBody(body, static_cast<cappuccino::HandPose>(hand)); }

// Poses the figure from cap_points(), three floats a joint.
EMSCRIPTEN_KEEPALIVE void cap_model_pose() { modelScene.setPose(points); }

// Posing by hand, all through cap_points(): a pose to keep and bring back, the joints on screen after
// the view that's there, and a drag of one of them.
EMSCRIPTEN_KEEPALIVE void cap_model_save_pose() { modelScene.savePose(points); }
EMSCRIPTEN_KEEPALIVE void cap_model_restore_pose() { modelScene.restorePose(points); }
EMSCRIPTEN_KEEPALIVE void cap_model_joints() { modelScene.jointSpots(modelView(), points); }
EMSCRIPTEN_KEEPALIVE void cap_model_drag(int joint, float x, float y) { modelScene.dragJoint(modelView(), joint, x, y); }

EMSCRIPTEN_KEEPALIVE int cap_model_load_obj(const char* text, int length) {
    return modelScene.loadObj(std::string(text, static_cast<size_t>(length))) ? 1 : 0;
}

// What a reference shows, and which type of it, as SceneKind and ScenePlan in scene.h. Each seed
// decides one thing, as ScenePart there.
EMSCRIPTEN_KEEPALIVE void cap_model_scene(int kind, int first, int second, int third, int fourth, float fantasy, float motion,
                                         float height, int type) {
    cappuccino::ScenePlan plan;
    plan.kind = static_cast<cappuccino::SceneKind>(kind);
    const int seeds[4] = {first, second, third, fourth};
    for (int i = 0; i < 4; ++i) plan.seeds[i] = static_cast<uint32_t>(seeds[i]);
    plan.fantasy = fantasy;
    plan.motion = motion;
    plan.height = height;
    plan.type = type;
    modelScene.setPlan(plan);
}

// Draws the model with the view in cap_points() and returns its premultiplied RGBA pixels.
EMSCRIPTEN_KEEPALIVE uint8_t* cap_model_render(int width, int height) {
    modelPixels.assign(static_cast<size_t>(width) * height * 4, 0);
    modelScene.render(modelView(), width, height, modelPixels.data());
    return modelPixels.data();
}

EMSCRIPTEN_KEEPALIVE void cap_clear_layer_pixels(int id) { renderer->clearLayerPixels(id); }

// Draws the model with the view in cap_points() onto a layer, as one undo step. Live, the layer
// is cleared and redrawn without one, as the model turns.
EMSCRIPTEN_KEEPALIVE int cap_model_place(int layerId, int live) {
    const cappuccino::ModelView placed = modelView();
    modelScene.refine();
    if (live) renderer->clearLayerPixels(layerId);
    int box[4];
    modelScene.bounds(placed, canvasWidth, canvasHeight, box);
    const cappuccino::Rect rect{box[0], box[1], box[2], box[3]};
    if (rect.empty()) return 0;
    std::vector<uint8_t> pixels(static_cast<size_t>(rect.width()) * rect.height() * 4, 0);
    cappuccino::ModelView local = placed;
    local.centerX -= rect.left;
    local.centerY -= rect.top;
    modelScene.render(local, rect.width(), rect.height(), pixels.data());
    renderer->placePixels(layerId, rect, pixels.data(), live == 0);
    return 1;
}

}  // extern "C"
