package art.cappuccino.paint

import java.nio.ByteBuffer

/** Bridge to the C++ engine. Every call except loading must run on the GL thread. */
object NativeEngine {
    /** Floats per sample: x, y, pressure, tilt, and azimuth. */
    const val SAMPLE_STRIDE = 5

    init {
        System.loadLibrary("cappuccino")
    }

    external fun create(width: Int, height: Int): Long
    external fun destroy(handle: Long)
    external fun createLayer(handle: Long, id: Int)
    external fun deleteLayer(handle: Long, id: Int)
    external fun createMask(handle: Long, id: Int, maskId: Int)
    external fun setLayerMask(handle: Long, id: Int, maskId: Int, enabled: Boolean)
    external fun applyMask(handle: Long, id: Int)
    external fun setSymmetry(handle: Long, mode: Int, x: Float, y: Float)
    external fun beginLiquify(handle: Long, id: Int)
    external fun liquifyDab(
        handle: Long,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        radius: Float,
        strength: Float,
        mode: Int,
    )
    external fun commitLiquify(handle: Long)
    external fun cancelLiquify(handle: Long)
    external fun fillPolygon(
        handle: Long,
        points: FloatArray,
        red: Float,
        green: Float,
        blue: Float,
        opacity: Float,
        erase: Boolean,
        alphaLock: Boolean,
    ): Boolean
    external fun setActiveLayer(handle: Long, id: Int)
    external fun setLayerProperties(
        handle: Long,
        id: Int,
        opacity: Float,
        visible: Boolean,
        blend: Int,
        clip: Boolean,
    )
    /** Makes a layer recolor what's under it with a filter, or an ordinary one again when [kind] is 0. */
    external fun setLayerAdjustment(handle: Long, id: Int, kind: Int, values: FloatArray, color: FloatArray, curves: ByteArray?)
    /** An adjustment as paint: the recolored picture, as opaque as the adjustment is strong. */
    external fun readAdjustedLayer(handle: Long, id: Int, width: Int, height: Int, clipped: Boolean, pixels: ByteBuffer)
    external fun hideOutsideSelection(handle: Long, id: Int)
    external fun setLayerOrder(handle: Long, ids: IntArray)
    external fun markLayerDirty(handle: Long, id: Int)
    external fun duplicateLayer(handle: Long, id: Int, newId: Int)
    external fun mergeLayerDown(handle: Long, id: Int, belowId: Int)
    external fun readLayerThumbnail(
        handle: Long,
        id: Int,
        width: Int,
        height: Int,
        pixels: ByteBuffer,
    )
    external fun setViewOptions(handle: Long, mode: Int, guide: Int)
    external fun setPerspective(handle: Long, points: FloatArray)
    external fun setFigureGuide(handle: Long, top: Float, bottom: Float, divisions: Float)
    external fun fillAt(handle: Long, x: Int, y: Int, red: Float, green: Float, blue: Float): Boolean
    external fun setLayerTransform(handle: Long, id: Int, transform: FloatArray)
    external fun commitLayerTransform(handle: Long)
    external fun setSelectionPolygon(handle: Long, points: FloatArray, mode: Int)
    external fun selectColorAt(handle: Long, x: Int, y: Int, tolerance: Int, mode: Int)
    external fun selectLayer(handle: Long, id: Int, mode: Int): Boolean
    external fun selectionBounds(handle: Long): IntArray?
    external fun clearSelection(handle: Long)
    external fun invertSelection(handle: Long)
    external fun setSelectionFeather(handle: Long, radius: Int)
    external fun copySelectionToLayer(handle: Long, newId: Int, cut: Boolean)
    external fun setGradientPreview(handle: Long, active: Boolean, points: FloatArray, color: FloatArray)
    external fun commitGradient(handle: Long)
    external fun setAdjustment(handle: Long, active: Boolean, values: FloatArray)
    external fun commitAdjustment(handle: Long, chained: Boolean = false)
    external fun setFrames(handle: Long, values: FloatArray)
    external fun setFilter(handle: Long, active: Boolean, kind: Int, values: FloatArray, color: FloatArray)
    external fun setCurves(handle: Long, table: ByteArray)
    /** Clone strokes paint the layer as it was before the stroke, from [dx], [dy] pixels away. */
    /** Copies (or with [cut], cuts) the selection or layer; [merged] copies everything you see. */
    external fun copyToClipboard(handle: Long, cut: Boolean, merged: Boolean): Boolean
    /** Puts what was copied on a new layer [newId], where it was. */
    external fun pasteClipboard(handle: Long, newId: Int): Boolean
    external fun setClone(handle: Long, on: Boolean, dx: Float, dy: Float)
    external fun setReferenceLayer(handle: Long, id: Int)
    /** The box, left, top, right, bottom, then 16 control points as x and y. */
    external fun warp(handle: Long, values: FloatArray)
    external fun layerBounds(handle: Long, id: Int): IntArray?
    external fun commitFilter(handle: Long)
    /** Returns left, top, right, and bottom of what changed, or null when nothing did. */
    external fun takeLayerDirty(handle: Long, id: Int): IntArray?
    external fun readLayerRegion(handle: Long, id: Int, left: Int, top: Int, right: Int, bottom: Int, pixels: ByteBuffer)
    external fun readLayer(handle: Long, id: Int, pixels: ByteBuffer)
    external fun writeLayer(handle: Long, id: Int, pixels: ByteBuffer)
    external fun readComposite(handle: Long, width: Int, height: Int, pixels: ByteBuffer)
    external fun pickColor(handle: Long, x: Int, y: Int): Int
    external fun pickLayerColor(handle: Long, x: Int, y: Int): Int
    /** A picture of paint on one of PAPERS, or on a brush's [own], pressed harder toward the right: size x size alphas. */
    external fun paperSwatch(paper: Int, size: Int, own: ByteArray? = null): ByteArray
    /** The surface in a square photo, PHOTO_SIZE across: OWN_PAPER_SIZE x OWN_PAPER_SIZE heights that repeat. */
    external fun photoPaper(argb: IntArray, darkPaints: Boolean): ByteArray?
    /** A brush tip cut from such a [paper]: a [stamp] of it, or a full shape with a broken edge. */
    external fun photoTip(paper: ByteArray, stamp: Boolean): ByteArray?
    /** A wave painted with [tip] on [paper], without the canvas: width x height alphas. */
    external fun strokePicture(
        tip: ByteArray, paper: ByteArray, diameter: Float, minScale: Float, spacing: Float, flow: Float,
        scatter: Float, sizeJitter: Float, angleJitter: Float, depth: Float, scale: Float, width: Int, height: Int,
    ): ByteArray
    external fun beginStroke(
        handle: Long,
        diameter: Float,
        red: Float,
        green: Float,
        blue: Float,
        flow: Float,
        minScale: Float,
        spacingRatio: Float,
        pressureFlow: Float,
        hardness: Float,
        grain: Float,
        eraser: Boolean,
        alphaLock: Boolean,
        smudge: Boolean,
        pressureGamma: Float,
        scatter: Float,
        sizeJitter: Float,
        angleJitter: Float,
        shadeJitter: Float,
        hueJitter: Float,
        followStroke: Boolean,
        taper: Float,
        wet: Float,
        paper: Int,
        paperDepth: Float,
        paperScale: Float,
        rough: Float,
        tip: ByteArray?,
        ownPaper: ByteArray? = null,
    )
    external fun drawFront(
        handle: Long,
        projection: FloatArray,
        view: FloatArray,
        bufferWidth: Int,
        bufferHeight: Int,
        samples: FloatArray,
        predicted: FloatArray,
        end: Boolean,
    )
    external fun cancelStroke(handle: Long)
    external fun compose(
        handle: Long,
        projection: FloatArray,
        view: FloatArray,
        bufferWidth: Int,
        bufferHeight: Int,
    )
    /** Turns a layer into a 3D one, which holds strokes in space instead of paint. */
    external fun makeSketch(handle: Long, id: Int)
    /** Leaves a 3D layer as plain paint, as it looks now. */
    external fun flattenSketch(handle: Long, id: Int)
    external fun readSketch(handle: Long, id: Int): ByteArray
    external fun writeSketch(handle: Long, id: Int, saved: ByteArray)
    /** Places the view before the strokes are loaded. [turnSketch] moves it on screen. */
    external fun setSketchView(handle: Long, yaw: Float, pitch: Float)
    external fun turnSketch(handle: Long, yaw: Float, pitch: Float)
    /** The view's yaw and pitch. */
    external fun sketchView(handle: Long): FloatArray
    /** Draws the 3D layers sharp again after a turn. */
    external fun settleSketches(handle: Long)
    /** One of [SKETCH_SURFACES] by its number. */
    external fun setSketchSurface(handle: Long, shape: Int)
    /** The handles' size in screen pixels. 0 hides the surface. */
    external fun setSketchGuide(handle: Long, size: Float)
    external fun sketchDown(
        handle: Long, pencil: Int, diameter: Float, red: Float, green: Float, blue: Float,
        paper: Int, paperDepth: Float, paperScale: Float, rough: Float,
        erase: Boolean, draws: Boolean, x: Float, y: Float, pressure: Float, reach: Float,
    )
    /** x, y, and pressure of each place. */
    external fun sketchMove(handle: Long, places: FloatArray)
    /** What the gesture did, as a SKETCH_ number in StudioSketch.kt. */
    external fun sketchUp(handle: Long): Int
    external fun sketchCancel(handle: Long)
    external fun undo(handle: Long)
    external fun redo(handle: Long)

    // The 3D drawing aid. A view is yaw, pitch, lens, center x, center y, size, light direction,
    // light height, and style, as ModelView in model3d.h.
    external fun modelShape(shape: Int)
    /** A place, a person, or a thing from four [seeds], as ScenePlan. */
    external fun modelScene(kind: Int, seeds: IntArray, fantasy: Float, motion: Float, height: Float, type: Int = 0)
    /** Whose body, 0 a woman's or 1 a man's, and how the hand model is posed, as HAND_POSES. */
    external fun modelBody(body: Int, hand: Int)
    external fun modelPose(joints: FloatArray)
    /** Posing by hand: [pose] is POSE_VALUES long, and [spots] takes x and y for each joint. */
    external fun modelSavePose(pose: FloatArray)
    external fun modelRestorePose(pose: FloatArray)
    external fun modelJoints(view: FloatArray, spots: FloatArray)
    external fun modelDrag(view: FloatArray, joint: Int, x: Float, y: Float)
    external fun modelLoadObj(text: String): Boolean
    external fun modelRender(view: FloatArray, width: Int, height: Int, pixels: ByteBuffer)
    external fun modelPlace(handle: Long, layerId: Int, view: FloatArray, width: Int, height: Int, live: Boolean): Boolean
    external fun clearLayerPixels(handle: Long, id: Int)
}
