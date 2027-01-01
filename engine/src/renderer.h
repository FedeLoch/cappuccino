#pragma once

#include <GLES3/gl3.h>

#include <cstdint>
#include <memory>
#include <vector>

#include "liquify.h"
#include "sketch3d.h"
#include "stroke.h"

namespace cappuccino {

struct Rect {
    int left = 0;
    int top = 0;
    int right = 0;
    int bottom = 0;

    bool empty() const { return right <= left || bottom <= top; }
    int width() const { return right - left; }
    int height() const { return bottom - top; }
};

enum class BlendMode {
    kNormal = 0,
    kMultiply = 1,
    kScreen = 2,
    kAdd = 3,
    kDarken = 4,
    kLighten = 5,
    kSoftLight = 6,
    kSubtract = 7,
    kExclusion = 8,
    // These read the colors underneath in the shader, so each copies them first.
    kOverlay = 9,
    kHardLight = 10,
    kColorDodge = 11,
    kColorBurn = 12,
    kDifference = 13,
    kHue = 14,
    kSaturation = 15,
    kColor = 16,
    kLuminosity = 17,
    kLinearBurn = 18,
    kDarkerColor = 19,
    kLighterColor = 20,
    kVividLight = 21,
    kLinearLight = 22,
    kPinLight = 23,
    kHardMix = 24,
    kDivide = 25,
};

struct BrushParams {
    BrushShape shape;
    float diameter = 24.0f;
    float color[3] = {0.0f, 0.0f, 0.0f};
    float hardness = 1.0f;
    float grain = 0.0f;
    bool eraser = false;
    bool alphaLock = false;
    bool smudge = false;
    float wet = 0.0f;         // How much the brush mixes with the paint under it, from 0 to 1.
    int paper = 0;            // 0 none, 1 to 4 the papers in papers.h's first set, 5 to 8 the second, 9 ownPaper.
    float paperDepth = 0.0f;  // How much of the paper's grain shows, from 0 to 1.
    float paperScale = 1.0f;  // How big the grain is, where 1 is the paper's own size.
    float rough = 0.0f;       // How far the stroke's edge breaks up, from 0, clean, to 1.
    std::vector<uint8_t> ownPaper;  // The heights of a surface that comes with the brush, kPaperSize on each side.
    std::vector<uint8_t> tip;  // Optional square grayscale tip, kTipSize on each side.
};

constexpr int kTipSize = 128;

// What a pen or finger did on a 3D layer.
enum class SketchTouch { kNothing = 0, kDrew = 1, kTurned = 2, kMovedSurface = 3, kMadeSurface = 4 };

// Owns the artwork on the GPU. All methods must run on the thread that holds the GL
// context, and each one restores the framebuffer that was bound when it was called.
class Renderer {
public:
    Renderer(int canvasWidth, int canvasHeight);
    ~Renderer();

    void createLayer(int id);
    // Adds a mask that hides where it's painted. An active selection stays visible.
    void createMask(int layerId, int maskId);
    void setLayerMask(int id, int maskId, bool enabled);
    // Bakes the mask into the layer's pixels and detaches it.
    void applyMask(int id);
    void deleteLayer(int id);
    void setActiveLayer(int id);
    void setLayerProperties(int id, float opacity, bool visible, BlendMode blend, bool clip);
    // Turns a layer into an adjustment: it recolors everything under it with a filter, or only the
    // layer it clips to, and what's painted on it hides the effect there. kind is a filter that
    // works a pixel at a time, or 0 for an ordinary layer. table is the Curves filter's, or null.
    void setLayerAdjustment(int id, int kind, const float* values, const float* color,
                            const uint8_t* table);
    // Reads an adjustment as paint: the recolored picture, as opaque as the adjustment is strong,
    // so apps without this kind of layer show the same thing.
    // clipped leaves out what the layer it clips to doesn't cover.
    void readAdjustedLayer(int id, int width, int height, bool clipped, void* pixels);
    // Paints everything outside the selection on a mask or adjustment, so it only shows inside.
    void hideOutsideSelection(int id);
    void moveLayer(int id, int index);
    // Orders the listed layers and hides the rest, which stay available for undo.
    void setLayerOrder(const int* ids, int count);
    void markLayerDirty(int id);
    void duplicateLayer(int id, int newId);
    void mergeLayerDown(int id, int belowId);
    void readLayerThumbnail(int id, int width, int height, void* pixels);
    void setViewOptions(int mode, int guide);
    bool fillAt(int x, int y, const float* color);
    // A reference layer: fill and the magic wand find edges on it alone instead of the whole
    // picture, so you can fill on any layer using your line art. 0 turns it off.
    void setReferenceLayer(int id) { referenceLayer_ = id; }
    // Previews a layer under a 3x3 row-major transform, or ends the preview when id is 0.
    void setLayerTransform(int id, const float* transform);
    void commitLayerTransform();
    void beginLiquify(int id);
    void liquifyDab(float fromX, float fromY, float toX, float toY, float radius, float strength,
                    LiquifyMode mode);
    void commitLiquify();
    // Bends the liquify grid with a 4 by 4 warp: box is left, top, right, bottom, then 16 points.
    void warp(const float* box, const float* controls);
    // The smallest box around a layer's drawing: left, top, right, bottom. False when it's empty.
    bool layerBounds(int id, int* box);
    void cancelLiquify();
    // Fills a closed shape on the active layer, and its symmetry copies.
    bool fillPolygon(const float* points, int count, const float* color, float opacity, bool erase,
                     bool alphaLock);

    void setSelectionPolygon(const float* points, int count, int mode);
    void selectColorAt(int x, int y, int tolerance, int mode);
    // Selects everything drawn on a layer, keeping soft edges soft. False if the layer is empty.
    bool selectLayer(int id, int mode);
    void clearSelection();
    void invertSelection();
    // Fades the selection's edge over about twice this many pixels. Zero keeps it hard.
    void setSelectionFeather(int radius);
    bool hasSelection() const { return selectionActive_; }
    // The selection's left, top, right, and bottom, or false when nothing is selected.
    bool selectionBounds(int* bounds) const;
    void copySelectionToLayer(int newId, bool cut);

    void setGradientPreview(bool active, const float* points, const float* color);
    void commitGradient();
    // Previews hue, saturation, brightness, shadows, midtones, and highlights on the active layer.
    void setAdjustment(bool active, const float* values);
    // A chained commit undoes together with the one before it.
    void commitAdjustment(bool chained = false);
    // Previews a filter on the active layer. kind runs from 1, as listed in the shader.
    // values holds eight numbers, one for each slider the filter has.
    void setFilter(bool active, int kind, const float* values, const float* color);
    void commitFilter();
    // The Curves filter's table: 256 entries of red, green, blue, and all-channel output.
    void setCurves(const uint8_t* table);
    void setSymmetry(int mode, float x, float y);
    // Sets the outlines of the frames guide: left, top, right, bottom for each frame.
    void setFrames(const float* values, int count);
    void setPerspective(const float* points, int count);
    void setFigureGuide(float top, float bottom, float divisions);
    // Returns what changed on a layer since the last call, and forgets it.
    Rect takeLayerDirty(int id);
    void readLayerRegion(int id, const Rect& rect, void* pixels);
    void readLayer(int id, void* pixels);
    void writeLayer(int id, const void* pixels);
    // Replaces a region of a layer with premultiplied RGBA, rows from the top, as one undo step
    // unless history is false.
    void placePixels(int id, const Rect& rect, const void* pixels, bool history = true);
    // Copies the selection, or the whole layer, from the active layer; or with [merged], from
    // everything you see. [cut] also takes it out of the layer. False when there's nothing to copy.
    bool copyToClipboard(bool cut, bool merged);
    // Puts what was copied on a new layer, where it was. False when nothing was copied.
    bool pasteClipboard(int newId);
    bool hasClipboard() const { return !clipboard_.empty(); }
    // Clears a layer without an undo step, for content that's redrawn live, such as a 3D model.
    void clearLayerPixels(int id);

    // 3D layers hold strokes in space instead of paint, and draw them again whenever the view turns.
    // Their pixels are always there too, so everything that reads a layer works on them.
    void makeSketch(int id);
    // Leaves a copy of a 3D layer as plain paint, as it looks now.
    void flattenSketch(int id);
    bool isSketch(int id);
    std::vector<uint8_t> readSketch(int id);
    // Brings back a saved sketch and draws it. False when the bytes aren't one.
    bool writeSketch(int id, const uint8_t* bytes, size_t size);
    // The angle every 3D layer is seen from: turn and tip, in radians.
    void setSketchView(float yaw, float pitch);
    void turnSketch(float yaw, float pitch);
    const SketchView& sketchView() const { return sketchView_; }
    // Draws every 3D layer at full quality, after turning them.
    void settleSketches();
    // What to draw on, as SketchShape. A curve waits for the line that makes it.
    void setSketchSurface(int shape);
    // A body or a head to draw on, from the 3D models.
    void setSketchModel(SketchShape shape, const std::vector<Vec3>& points, const std::vector<Vec3>& normals,
                        const std::vector<uint32_t>& triangles);
    int sketchSurface() const { return awaitsCurve_ ? static_cast<int>(SketchShape::kCurve) : static_cast<int>(surface_.shape()); }
    // Shows the surface over the active 3D layer. handle is the size of its handles in screen pixels, or 0 to hide it.
    void setSketchGuide(float handle) { sketchHandle_ = handle; }
    // A touch on the active 3D layer, in canvas pixels. It draws on the surface, moves it by its
    // handles, or turns everything. reach is how close to a handle counts. draws is false for a hand
    // that only turns.
    void sketchDown(const SketchStroke& fresh, float diameter, bool erase, bool draws, float x, float y, float pressure, float reach);
    void sketchMove(float x, float y, float pressure);
    // kDrew means there's a new undo step.
    SketchTouch sketchUp();
    void sketchCancel();

    // Clone strokes paint the layer as it was before the stroke, from this far away, in pixels.
    void setClone(bool on, float offsetX, float offsetY);
    void beginStroke(const BrushParams& brush);
    void drawFront(const float* projection, const float* view, int bufferWidth, int bufferHeight,
                   const Sample* samples, int sampleCount, const Sample* predicted,
                   int predictedCount, bool end);
    void cancelStroke();
    void compose(const float* projection, const float* view, int bufferWidth, int bufferHeight);
    bool undo();
    bool redo();

    // Flattens the artwork on white paper. Rows run from the top of the canvas.
    void readComposite(int width, int height, void* pixels);
    uint32_t pickColor(int x, int y);
    // The active layer's own color at a point, as 0xFFRRGGBB, or 0 where it's clear.
    uint32_t pickLayerColor(int x, int y);

private:
    // A sketch's triangles on the GPU.
    struct SketchBuffers {
        GLuint vao = 0;
        GLuint vertices = 0;
        GLuint indices = 0;
        std::vector<std::pair<int, float>> strokes;  // Where each one ends, and how far it's raised.
    };

    struct Layer {
        int id = 0;
        GLuint texture = 0;
        GLuint fbo = 0;
        float opacity = 1.0f;
        bool visible = true;
        BlendMode blend = BlendMode::kNormal;
        Rect dirtyArea;  // What changed since the last save. Empty means nothing did.
        bool clip = false;
        int maskId = 0;
        bool maskEnabled = true;
        bool isMask = false;
        int adjustKind = 0;  // Above 0, this layer recolors what's under it.
        float adjustValues[8] = {};
        float adjustColor[3] = {};
        GLuint adjustCurves = 0;  // Its own Curves table, made when it needs one.
        std::shared_ptr<const Sketch> sketch;  // Set on 3D layers.
        SketchBuffers buffers;
    };

    // Where an adjustment reads from and what it writes, as uStage in the effect shader.
    enum class AdjustStage { kOver = 1, kMerge = 2, kPaint = 3 };

    struct HistoryEntry {
        int layer = 0;
        Rect rect;
        std::vector<uint8_t> pixels;
        // Big entries stay on the GPU, so undoing them doesn't copy through the CPU.
        GLuint texture = 0;
        GLuint fbo = 0;
        bool chained = false;  // Undoes together with the entry below it.
        bool hasSketch = false;  // Brings a layer's sketch back too, or only that when rect is empty.
        std::shared_ptr<const Sketch> sketch;

        size_t bytes() const {
            return fbo != 0 ? static_cast<size_t>(rect.width()) * rect.height() * 4 : pixels.size();
        }
    };

    void captureHistory(HistoryEntry& entry, GLuint fromFbo);
    void dropHistory(HistoryEntry& entry);
    void commitStroke();
    void drawStamps(const std::vector<Stamp>& stamps, const float* matrix);
    void drawCanvas(const float* matrix);
    void drawQuad(const float* matrix);
    void drawScene(const float* matrix, int bufferWidth, int bufferHeight,
                   const std::vector<Stamp>* stamps);
    void drawGuides(const float* matrix);
    void drawSelectionTint(const float* matrix);
    void drawGradient(const float* matrix);
    void uploadSelection();
    void refreshSelection();
    void pushFullHistory(const Layer& layer, bool chained = false);
    void bakeMask(Layer& layer);
    // What fill and the magic wand look at: the reference layer over white, or the whole picture.
    void readReference(std::vector<uint8_t>& pixels);
    void useHide(const Layer* layer, int unit, GLint useLocation);
    void drawAdjustment(const float* matrix, const Layer& layer, const Layer* base, AdjustStage stage);
    bool hasAdjustments() const;
    void copyBelow(int* origin);
    void useFilter(const float* matrix, bool preview, const Layer& layer);
    void drawLiquify(const float* matrix, float opacity, bool clipped, const Layer& layer);
    void warpLayer(Layer& layer, bool chained);
    void replaceLayerFromShadow(Layer& layer);
    // Smudges with one symmetry copy's stamps, each copy carrying its own paint.
    void drawSmudge(const Stamp* stamps, size_t count, const float* matrix, GLuint layerFbo, int copy);
    // Paints with a wet brush, one stamp at a time, each mixing with what the last one picked up.
    void drawWet(const Stamp* stamps, size_t count, const float* matrix, GLuint layerFbo, int copy);
    void pickUpPaint(const Stamp& stamp, float reach, GLuint layerFbo, int copy);
    void drawPerspective(const float* matrix);
    void uploadSketch(SketchBuffers& buffers, const SketchMesh& mesh, bool live);
    void refreshSketch(Layer& layer);
    void dropSketch(SketchBuffers& buffers);
    void drawSketchStrokes(const SketchBuffers& buffers);
    // Draws a 3D layer's strokes into its pixels, inside a rectangle. A draft is half as sharp.
    void renderSketch(Layer& layer, Rect area, bool draft);
    void renderSketches(bool draft);
    void drawSketchGuide(const float* matrix, int bufferWidth);
    Rect sketchBounds(const std::vector<SketchPoint>& points, size_t from) const;
    void appendLine(float x1, float y1, float x2, float y2);
    void fillCanvasRect(const float* matrix, float x, float y, float width, float height);
    void clearLayerHistory(int id);
    void pushHistory(HistoryEntry entry);
    Layer* findLayer(int id);
    bool swapHistory(std::vector<HistoryEntry>& from, std::vector<HistoryEntry>& to);
    void copyRegion(GLuint fromFbo, GLuint toFbo, const Rect& rect);
    Rect bounds(const std::vector<Stamp>& stamps) const;

    int width_;
    int height_;
    std::vector<Layer> layers_;  // Bottom layer first.
    int activeLayer_ = 0;
    GLuint shadowTexture_ = 0;  // The artwork as it was before the current stroke.
    std::vector<uint8_t> clipboard_;
    Rect clipboardRect_;
    bool cloning_ = false;
    float cloneOffset_[2] = {0.0f, 0.0f};
    GLuint shadowFbo_ = 0;
    GLuint stampProgram_ = 0;
    GLuint fillProgram_ = 0;
    GLint fillMatrix_ = -1;
    GLint fillSize_ = -1;
    GLint fillColor_ = -1;
    GLuint canvasProgram_ = 0;
    GLint canvasMode_ = -1;
    GLint canvasDestOrigin_ = -1;
    GLuint destTexture_ = 0;
    GLint stampMatrix_ = -1;
    GLint stampColor_ = -1;
    GLint stampHardness_ = -1;
    GLint stampGrain_ = -1;
    GLint stampWet_ = -1;
    GLint stampCarryPlace_ = -1;
    GLint stampPaperKind_ = -1;
    GLint stampPaperDepth_ = -1;
    GLint stampUseClone_ = -1;
    void useOwnPaper();
    GLuint paperTexture_ = 0;
    GLuint paperMoreTexture_ = 0;
    GLuint ownPaperTexture_ = 0;
    std::vector<uint8_t> ownPaper_;  // What ownPaperTexture_ holds.
    GLint stampPaperSet_ = -1;
    GLint stampPaperScale_ = -1;
    GLint stampRough_ = -1;
    GLint stampRoughSize_ = -1;
    bool carrying_ = false;
    GLint canvasMatrix_ = -1;
    GLint canvasSize_ = -1;
    GLint canvasSolid_ = -1;
    GLint canvasOpacity_ = -1;
    GLint canvasMatte_ = -1;
    GLint liquifyMatte_ = -1;
    float blendMatte_ = 0.0f;
    GLuint vao_ = 0;
    GLuint vbo_ = 0;
    GLuint canvasVao_ = 0;
    GLuint filterProgram_ = 0;
    GLint filterMode_ = -1;
    GLint filterToCanvas_ = -1;
    GLuint viewTexture_ = 0;
    GLuint viewFbo_ = 0;
    int viewWidth_ = 0;
    int viewHeight_ = 0;
    int viewMode_ = 0;
    int guide_ = 0;
    int previewLayer_ = 0;
    float figureTop_ = 0.0f;
    float figureBottom_ = 0.0f;
    float figureDivisions_ = 0.0f;
    float previewTransform_[16] = {};
    GLint canvasClip_ = -1;
    GLint canvasTint_ = -1;
    GLuint stampMaskTexture_ = 0;
    GLint stampUseMask_ = -1;
    GLint stampUseTip_ = -1;
    GLint stampSpacing_ = -1;
    GLuint tipTexture_ = 0;
    static constexpr int kSmudgeCopies = 8;  // The most copies symmetry makes, radial included.
    GLuint carryTexture_[kSmudgeCopies] = {};
    // Where each copy's picked up paint sits around the stamp it came from, and how far it reaches.
    float carryPlace_[kSmudgeCopies][3] = {};
    GLuint carryFbo_[kSmudgeCopies] = {};
    bool carryReady_[kSmudgeCopies] = {};
    GLuint smudgeProgram_ = 0;
    GLint smudgeMatrix_ = -1;
    GLuint gradientProgram_ = 0;
    GLint gradientMatrix_ = -1;
    GLint gradientSize_ = -1;
    GLint gradientPoints_ = -1;
    GLint gradientColor_ = -1;
    GLint gradientUseMask_ = -1;
    bool gradientActive_ = false;
    float gradientPointValues_[4] = {};
    float gradientColorValues_[3] = {};
    GLuint adjustProgram_ = 0;
    GLint adjustMatrix_ = -1;
    GLint adjustSize_ = -1;
    GLint adjustValues_ = -1;
    GLint adjustCurve_ = -1;
    GLint adjustUseMask_ = -1;
    bool adjustActive_ = false;
    float adjustment_[6] = {};
    GLuint effectProgram_ = 0;
    GLint effectMatrix_ = -1;
    GLint effectSize_ = -1;
    GLint effectKind_ = -1;
    GLint effectValues_ = -1;
    GLint effectColor_ = -1;
    GLint effectMore_ = -1;
    GLint effectUseMask_ = -1;
    GLint effectUseHide_ = -1;
    GLint effectStage_ = -1;
    GLint effectOpacity_ = -1;
    GLint effectDestOrigin_ = -1;
    GLint effectUseClip_ = -1;
    GLint effectUseClipHide_ = -1;
    bool paintClipped_ = true;
    int paintedAdjustment_ = 0;  // The adjustment being read as paint, which ends the drawing.
    bool filterActive_ = false;
    int filterKind_ = 0;
    float filterValues_[8] = {};
    float filterColor_[3] = {};
    GLuint curvesTexture_ = 0;
    int referenceLayer_ = 0;
    bool maskStamps_ = false;
    bool selectionActive_ = false;
    bool showSelectionTint_ = true;
    std::vector<uint8_t> selection_;
    std::vector<uint8_t> hardSelection_;
    int selectionFeather_ = 0;
    GLint canvasUseClip_ = -1;
    std::vector<float> perspective_;  // x and y of each vanishing point.
    std::vector<float> frames_;
    int symmetry_ = 0;
    float symmetryX_ = 0.0f;
    float symmetryY_ = 0.0f;
    std::vector<Mirror> mirrors_;
    GLint canvasUseHide_ = -1;
    GLint canvasUseClipHide_ = -1;
    GLint adjustUseHide_ = -1;
    GLuint liquifyProgram_ = 0;
    GLint liquifyMatrix_ = -1;
    GLint liquifyOpacity_ = -1;
    GLint liquifyUseClip_ = -1;
    GLint liquifyUseHide_ = -1;
    GLint liquifyUseClipHide_ = -1;
    GLuint liquifyVao_ = 0;
    GLuint liquifyVertices_ = 0;
    GLuint liquifyIndices_ = 0;
    std::unique_ptr<LiquifyMesh> liquify_;
    int liquifyLayer_ = 0;
    bool liquifyDirty_ = false;

    enum class SketchMode { kNone, kDraw, kErase, kTurn, kMove, kScale, kCurve };
    GLuint sketchProgram_ = 0;
    GLint sketchTurn_ = -1;
    GLint sketchPlace_ = -1;
    GLint sketchTile_ = -1;
    GLint sketchRaise_ = -1;
    GLint sketchGrain_ = -1;
    GLuint coverProgram_ = 0;
    GLuint sketchFbo_ = 0;  // Where strokes are drawn with smooth edges, a tile at a time.
    GLuint sketchColor_ = 0;
    GLuint sketchDepth_ = 0;
    GLuint sketchTileTexture_ = 0;
    GLuint sketchTileFbo_ = 0;
    SketchView sketchView_;
    SketchSurface surface_;
    bool awaitsCurve_ = false;
    float sketchHandle_ = 0.0f;
    float handleSize_ = 0.0f;  // The same in canvas pixels, as last shown.
    SketchMode sketchMode_ = SketchMode::kNone;
    std::unique_ptr<SketchPen> sketchPen_;
    std::shared_ptr<const Sketch> sketchBefore_;
    SketchBuffers liveStroke_;
    std::vector<float> curveLine_;
    float sketchRadius_ = 0.0f;
    float sketchX_ = 0.0f;
    float sketchY_ = 0.0f;
    bool sketchTurned_ = false;
    uint32_t sketchSeed_ = 1;

    std::unique_ptr<StrokeBuilder> stroke_;
    BrushParams brush_;
    Rect strokeDirty_;
    Rect predictedDirty_;
    std::vector<Stamp> stamps_;
    std::vector<Stamp> strokeStamps_;  // Every stamp of a tapering stroke, so its end can thin on lift.
    std::vector<Stamp> predictedStamps_;
    std::vector<float> vertices_;
    std::vector<HistoryEntry> undo_;
    std::vector<HistoryEntry> redo_;
    size_t historyBytes_ = 0;
};

}  // namespace cappuccino
