package art.cappuccino.paint

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.opengl.Matrix as GlMatrix
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.graphics.lowlatency.BufferInfo
import androidx.graphics.lowlatency.GLFrontBufferedRenderer
import androidx.graphics.opengl.egl.EGLManager
import androidx.input.motionprediction.MotionEventPredictor
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val MIN_ZOOM = 0.1f
private const val MAX_ZOOM = 16f
private const val TAP_TIMEOUT_MS = 300L
private const val TAP_TRAVEL_DP = 16f
private const val SKETCH_REACH_DP = 24f
private const val FIRST_FRAME_RETRY_MS = 100L
private const val LONG_PRESS_MS = 500L
private const val HOLD_REPEAT_MS = 500L
private const val REPEAT_MS = 150L
private const val PEN_HOLD_MS = 700L
private const val PEN_HOLD_TRAVEL_DP = 5f
private const val SNAP_HOLD_MS = 600L

private sealed interface RenderOp {
    class Stroke(
        val begin: Boolean,
        val end: Boolean,
        val brush: BrushState,
        val view: FloatArray,
        val samples: FloatArray,
        val predicted: FloatArray,
    ) : RenderOp {
        var drawn = false
    }
    data object Refresh : RenderOp
}

class BrushState(
    val kind: BrushKind,
    val diameter: Float,
    val color: Int,
    val opacity: Float,
    val alphaLock: Boolean,
    val pressureGamma: Float,
    /** How far each stroke and dab strays into close tones, from 0 to 1. */
    val variety: Float = 0f,
    /** How far strokes thin at their ends, from 0 to 1. */
    val taper: Float = 0f,
    /** For clone strokes: how far from the brush, in canvas pixels, they copy from. */
    val cloneOffset: FloatArray? = null,
    /** A shape you picked for this brush, used instead of its own tip. */
    val tip: ByteArray? = null,
    /** Whether the tip turns with the stroke, when you've set it for this brush. */
    val follow: Boolean? = null,
    val surface: BrushSurface = kind.surface,
)

private const val SLOW_MS = 32L
// Pen speed, in dp per millisecond, at which speed dynamics reach their full effect.
private const val SPEED_FULL_DP_PER_MS = 3f
private const val SPEED_SMOOTHING = 0.25f
// How far three fingers travel down to open cut, copy, and paste.
private const val THREE_SWIPE_DP = 60f
// How far a stroke moves before Drawing Assist picks the line it follows.
private const val ASSIST_DECIDE_DP = 14f

/** Logs work on the drawing thread that's long enough to miss a frame or more. */
private inline fun <T> timed(name: String, work: () -> T): T {
    val start = SystemClock.elapsedRealtime()
    val result = work()
    val elapsed = SystemClock.elapsedRealtime() - start
    if (elapsed >= SLOW_MS) {
        Log.d("CappuccinoPerf", "$name took $elapsed ms")
        SlowLog.add(name, elapsed)
    }
    return result
}

/** Starts a stroke in the engine with a brush's settings. */
internal fun beginEngineStroke(engine: Long, brush: BrushState) {
    val kind = brush.kind
    // A clone stroke with nowhere to copy from copies the layer onto itself, which changes nothing.
    val offset = brush.cloneOffset ?: floatArrayOf(0f, 0f)
    NativeEngine.setClone(engine, kind.mode == BrushMode.CLONE, offset[0], offset[1])
    val shaped = brush.tip != null
    NativeEngine.beginStroke(
        engine, brush.diameter,
        Color.red(brush.color) / 255f,
        Color.green(brush.color) / 255f,
        Color.blue(brush.color) / 255f,
        if (shaped) kind.shapeFlow(brush.opacity) else kind.stampFlow(brush.opacity), kind.minScale, if (shaped) kind.shapeSpacing else kind.spacing,
        kind.pressureFlow, kind.hardness, kind.grain, kind.isEraser, brush.alphaLock,
        kind.mode == BrushMode.SMUDGE, brush.pressureGamma,
        kind.scatter, max(kind.sizeJitter, brush.surface.rough * ROUGH_SIZE_JITTER),
        max(kind.angleJitter, brush.surface.rough * ROUGH_ANGLE_JITTER), kind.stampShade(brush.variety), kind.stampHue(brush.variety),
        brush.follow ?: kind.followStroke, if (kind.mode == BrushMode.PAINT) brush.taper else 0f,
        brush.surface.wet, if (brush.surface.paper == OWN_PAPER && kind.ownPaper == null) 0 else brush.surface.paper,
        brush.surface.depth, brush.surface.scale, brush.surface.rough, brush.tip ?: kind.tip, kind.ownPaper,
    )
}

enum class SelectionTool { NONE, LASSO, WAND }

/** How the lasso and lasso fill draw their outline. */
enum class LassoShape(val label: String) { FREEHAND("Freehand"), RECTANGLE("Rectangle"), ELLIPSE("Ellipse"), POLYGON("Polygon") }

private const val ELLIPSE_POINTS = 72
private const val QUICK_PINCH_MS = 350L
private const val QUICK_PINCH_SHARE = 0.6f
private const val ROTATION_SNAP_DEGREES = 6f
private const val CLOSE_POLYGON_DP = 24f

class CanvasView(
    context: Context,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
) : SurfaceView(context) {
    var brushKind = BrushKind.INK
    var brushDiameter = 24f
    var brushOpacity = 1f
    var brushColor = 0xFF2C2C2A.toInt()
    var eraserKind = BrushKind.ERASE_INK
    var alphaLock = false
    var stabilizerStrength = 0f
    /** The brush's color variety: how far strokes and dabs stray into close tones, from 0 to 1. */
    var colorVariety = 0f
    /** How far the brush's strokes thin at their ends, from 0 to 1. */
    var brushTaper = 0f
    var pressureGamma = 0.75f
    /** This brush's pressure curve: the pen's pressure, 0 to 255, to what the brush feels. */
    var pressureCurve: IntArray? = null
    /** Shapes picked for brushes, by brush id, used instead of their own tips. */
    val shapeTips = HashMap<String, ByteArray>()
    /** Brushes whose tip turns with the stroke, or doesn't, by your choice, by brush id. */
    val followChoices = HashMap<String, Boolean>()

    /** Wet mixing and paper you've set for brushes, by brush id. */
    val surfaces = HashMap<String, BrushSurface>()

    private fun brushState(kind: BrushKind, color: Int, cloneOffset: FloatArray? = null) = BrushState(
        kind, brushDiameter, color, brushOpacity, alphaLock, pressureGamma, colorVariety, brushTaper, cloneOffset,
        shapeTips[kind.id], followChoices[kind.id], surfaces[kind.id] ?: kind.surface,
    )
    /** Where the clone tool copies from, in canvas pixels, until a stroke fixes its distance. */
    var cloneSource: FloatArray? = null
        set(value) {
            field = value
            cloneOffset = null
        }
    /** How far clone strokes copy from, once the first stroke after placing the source sets it. */
    private var cloneOffset: FloatArray? = null
    /** Where clone strokes are copying from now, in canvas pixels, as the brush moves. */
    var onCloneMoved: ((Float, Float) -> Unit)? = null
    /** How much faster strokes thin and fade, from 0 to 1. */
    var speedDynamics = 0f
    /** How much leaning the pen widens the mark, from 0 to 1. */
    var tiltAmount = 1f
    // How fast the pen moves, smoothed, from 0 to 1, and where it was last, on screen.
    private var speedLevel = 0f
    private var speedX = 0f
    private var speedY = 0f
    private var speedTime = -1L
    var selectionTool = SelectionTool.NONE
        set(value) {
            field = value
            polygon.clear()
        }
    /** The eyedropper reads only the layer you're on, instead of everything you see. */
    var pickFromLayer = false
    var lassoShape = LassoShape.FREEHAND
        set(value) {
            field = value
            polygon.clear()
        }

    /** A polygon's corners so far, in canvas pixels, kept between taps. */
    private val polygon = ArrayList<Float>()
    private val closeDistance = CLOSE_POLYGON_DP * resources.displayMetrics.density
    var transformMode = false
        private set
    var acceptsInput = false
    var snapShapes = true
    var snapGuides: List<Float> = emptyList()

    /** The active liquify tool, or -1 while drawing normally. */
    var liquifyTool = -1
    var liquifyStrength = 0.5f

    var onStrokeStart: () -> Unit = {}
    var onStrokeEnd: () -> Unit = {}
    var onGestureStart: () -> Unit = {}
    var onColorPicked: (Int) -> Unit = {}
    var onToggleInterface: () -> Unit = {}
    var onViewChanged: () -> Unit = {}
    var onFillTap: (Int, Int) -> Unit = { _, _ -> }
    var onWandTap: (Int, Int) -> Unit = { _, _ -> }
    var onLassoMove: (Float, Float) -> Unit = { _, _ -> }
    var onLassoDone: (FloatArray) -> Unit = {}
    /** Shows a shaped lasso's outline so far, in screen pixels. */
    var onLassoShape: (FloatArray) -> Unit = {}
    var onLassoFill: (FloatArray, Boolean) -> Unit = { _, _ -> }
    var onLiquifyRing: (Float, Float, Float) -> Unit = { _, _, _ -> }
    var onGradientMove: (FloatArray) -> Unit = {}
    var onGradientDone: () -> Unit = {}
    var onPickMove: (Int, Float, Float) -> Unit = { _, _, _ -> }
    var onPickEnd: () -> Unit = {}
    var onShapeSnapped: (BrushKind, FloatArray, Float) -> Unit = { _, _, _ -> }
    var onTransformMoved: () -> Unit = {}
    var onStrokeCommitted: () -> Unit = {}
    var onUndoGesture: () -> Unit = {}
    var onRedoGesture: () -> Unit = {}
    /** Three fingers swiped down, here on screen: show cut, copy, and paste. */
    var onCopyMenu: (Float, Float) -> Unit = { _, _ -> }
    var onStrokePath: (FloatArray) -> Unit = {}
    var onStrokeRecord: (BrushState, FloatArray) -> Unit = { _, _ -> }
    var onPenNear: () -> Unit = {}
    /** Set while the layer you're on is a 3D one. */
    var sketching = false
    /** A gesture on a 3D layer ended: what it did, and the view's yaw and pitch. */
    var onSketchDone: (Int, FloatArray) -> Unit = { _, _ -> }
    private var sketchPointer = MotionEvent.INVALID_POINTER_ID
    private var sketchByPen = false
    /** The pen's button, set to open the QuickMenu, was pressed at this spot on the view. */
    var onQuickMenu: (Float, Float) -> Unit = { _, _ -> }
    /** Drawing Assist: the guide directions a stroke may follow from a canvas point, or null when off. */
    var assistDirections: ((Float, Float) -> FloatArray)? = null
    private var assistOrigin: FloatArray? = null
    private var assistLine = Float.NaN
    /**
     * Offered each single touch first while a guide is being edited. Returning true on the first
     * event of a touch keeps the whole touch for the guide instead of drawing.
     */
    var guideTouch: ((MotionEvent) -> Boolean)? = null
    private var guideOwnsTouch = false

    /** What the pen's side button does: 0 picks a color, 1 erases while held, 2 undoes. */
    var penButtonAction = 0

    private val viewMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val predictor = MotionEventPredictor.newInstance(this)
    private val point = FloatArray(2)
    private val tapTravel = TAP_TRAVEL_DP * resources.displayMetrics.density
    private val penHoldTravel = PEN_HOLD_TRAVEL_DP * resources.displayMetrics.density
    private var fitted = false

    // These cross to the GL thread outside the renderer's params, because it can merge
    // multi-buffered render requests and the latest state must survive that.
    @Volatile private var latestView = FloatArray(9)
    @Volatile private var composed = false
    private val pendingActions = ConcurrentLinkedQueue<(Long) -> Unit>()

    private val publishUntilComposed = object : Runnable {
        override fun run() {
            if (composed) return
            refresh()
            postDelayed(this, FIRST_FRAME_RETRY_MS)
        }
    }

    private var penPointerId = MotionEvent.INVALID_POINTER_ID
    private var strokeKind = BrushKind.INK
    private var strokePath = FloatArray(1024)
    private var strokePathSize = 0
    private var toolGesture = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var picking = false
    private var penPicking = false
    private var shapeFill: BrushKind? = null
    private var ignorePen = false
    private var snapAnchorX = 0f
    private var snapAnchorY = 0f
    private var pressureTotal = 0f
    private var pressureSamples = 0
    private val strokeSamples = ArrayList<FloatArray>()
    private val penHold = Runnable { startPenPick() }
    private val snapHold = Runnable { snapStroke() }
    private val stabilizer = LineStabilizer()
    private val layerMatrix = Matrix()
    private var transformLayer = 0
    private var strokeColor = 0
    private val colorRandom = java.util.Random()

    private var maxFingers = 0
    private var viewGestureStart = 0L
    private var viewGestureSpan = 0f
    // Set once the current fingers have tapped or moved, so the next fingers to land start a new tap.
    private var tapSpent = false
    private var gestureStart = 0L
    private var travel = 0f
    private var pressX = 0f
    private var pressY = 0f
    private var previousX = 0f
    private var previousY = 0f
    private var previousSpan = 0f
    private var previousAngle = 0f

    private val glCallback = object : GLFrontBufferedRenderer.Callback<RenderOp> {
        private var engine = 0L
        private val ortho = FloatArray(16)
        private val projection = FloatArray(16)

        fun drainActions() {
            if (engine == 0L) engine = NativeEngine.create(canvasWidth, canvasHeight)
            while (true) {
                val action = pendingActions.poll() ?: break
                timed("engine action") { action(engine) }
            }
        }

        private fun prepare(bufferInfo: BufferInfo, transform: FloatArray) {
            if (engine == 0L) engine = NativeEngine.create(canvasWidth, canvasHeight)
            GlMatrix.orthoM(
                ortho, 0,
                0f, bufferInfo.width.toFloat(),
                0f, bufferInfo.height.toFloat(),
                -1f, 1f,
            )
            GlMatrix.multiplyMM(projection, 0, ortho, 0, transform, 0)
        }

        override fun onDrawFrontBufferedLayer(
            eglManager: EGLManager,
            width: Int,
            height: Int,
            bufferInfo: BufferInfo,
            transform: FloatArray,
            param: RenderOp,
        ) {
            prepare(bufferInfo, transform)
            if (param is RenderOp.Stroke) drawStroke(param, bufferInfo)
        }

        private fun drawStroke(op: RenderOp.Stroke, bufferInfo: BufferInfo) {
            op.drawn = true
            if (op.begin) beginEngineStroke(engine, op.brush)
            timed(if (op.end) "stroke end" else "stroke frame") {
                NativeEngine.drawFront(
                    engine, projection, op.view,
                    bufferInfo.width, bufferInfo.height,
                    op.samples, op.predicted, op.end,
                )
            }
        }

        override fun onDrawMultiBufferedLayer(
            eglManager: EGLManager,
            width: Int,
            height: Int,
            bufferInfo: BufferInfo,
            transform: FloatArray,
            params: Collection<RenderOp>,
        ) {
            prepare(bufferInfo, transform)
            // Commit hands over the whole stroke, including samples the front layer
            // skipped because the GL thread fell behind.
            for (op in params) {
                if (op is RenderOp.Stroke && !op.drawn) drawStroke(op, bufferInfo)
            }
            drainActions()
            val view = latestView
            if (view[Matrix.MPERSP_2] == 0f) return
            timed("compose") {
                NativeEngine.compose(engine, projection, view, bufferInfo.width, bufferInfo.height)
            }
            composed = true
        }

        fun destroyEngine() {
            if (engine != 0L) NativeEngine.destroy(engine)
            engine = 0L
        }
    }

    private val renderer = GLFrontBufferedRenderer(this, glCallback)

    init {
        // Registered after the renderer's own callback, so the surface is ready to draw on.
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                composed = false
                removeCallbacks(publishUntilComposed)
                post(publishUntilComposed)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                removeCallbacks(publishUntilComposed)
            }
        })
    }

    /** Runs on the GL thread before the next frame, then shows the result. */
    fun act(action: (Long) -> Unit) {
        pendingActions.add(action)
        refresh()
    }

    /** Runs on the GL thread even while the surface is gone, as when the app goes to the background. */
    fun snapshot(action: (Long) -> Unit) {
        pendingActions.add(action)
        renderer.execute { glCallback.drainActions() }
    }

    /** A copy of the canvas-to-screen transform. */
    fun viewTransform() = Matrix(viewMatrix)

    fun canvasToScreen(x: Float, y: Float): FloatArray =
        floatArrayOf(x, y).also(viewMatrix::mapPoints)

    fun screenToCanvas(x: Float, y: Float): FloatArray {
        viewMatrix.invert(inverseMatrix)
        return floatArrayOf(x, y).also(inverseMatrix::mapPoints)
    }

    fun flip() {
        viewMatrix.postScale(-1f, 1f, width / 2f, height / 2f)
        publishView()
    }

    fun undo() = act { NativeEngine.undo(it) }

    fun redo() = act { NativeEngine.redo(it) }

    /** Closes the engine once everything queued has run, such as a last save, then calls [then]. */
    fun release(then: () -> Unit) {
        removeCallbacks(publishUntilComposed)
        removeCallbacks(pickAtPress)
        removeCallbacks(penHold)
        removeCallbacks(snapHold)
        renderer.execute {
            glCallback.destroyEngine()
            then()
        }
        // Not true: that would drop the saves still in the queue.
        renderer.release(false)
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width == 0 || height == 0) return
        if (!fitted) {
            setFitted()
            fitted = true
        } else if (oldWidth > 0 && oldHeight > 0) {
            // Keeps the same part of the canvas in the middle at the same share of the screen.
            val before = min(oldWidth / canvasWidth.toFloat(), oldHeight / canvasHeight.toFloat())
            val after = min(width / canvasWidth.toFloat(), height / canvasHeight.toFloat())
            viewMatrix.postScale(after / before, after / before, oldWidth / 2f, oldHeight / 2f)
            viewMatrix.postTranslate((width - oldWidth) / 2f, (height - oldHeight) / 2f)
        }
        publishView()
    }

    private fun setFitted() {
        val scale = min(width / canvasWidth.toFloat(), height / canvasHeight.toFloat()) * 0.95f
        viewMatrix.setScale(scale, scale)
        viewMatrix.postTranslate((width - canvasWidth * scale) / 2f, (height - canvasHeight * scale) / 2f)
    }

    /** Shows the whole canvas, straight and centered. */
    fun fitView() {
        if (width == 0 || height == 0) return
        setFitted()
        publishView()
    }

    private fun viewValues() = FloatArray(9).also(viewMatrix::getValues)

    /** How many screen pixels one canvas pixel covers. */
    val viewZoom: Float get() = viewValues().let { hypot(it[Matrix.MSCALE_X], it[Matrix.MSKEW_Y]) }

    private fun publishView() {
        latestView = viewValues()
        refresh()
        onViewChanged()
    }

    private fun refresh() {
        renderer.renderMultiBufferedLayer(listOf<RenderOp>(RenderOp.Refresh))
    }

    fun beginTransform(layer: Int) {
        transformLayer = layer
        layerMatrix.reset()
        transformMode = true
        publishTransform()
    }

    /** Ends the transform. A true [keep] applies it to the layer's pixels. */
    fun endTransform(keep: Boolean) {
        transformMode = false
        act {
            if (keep) {
                NativeEngine.commitLayerTransform(it)
            } else {
                NativeEngine.setLayerTransform(it, 0, FloatArray(9))
            }
        }
    }

    private fun publishTransform() {
        val values = FloatArray(9).also(layerMatrix::getValues)
        val id = transformLayer
        act { NativeEngine.setLayerTransform(it, id, values) }
    }

    private fun onTransformEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                previousX = event.x
                previousY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> captureGesture(event, skip = -1)
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount >= 3) {
                    captureGesture(event, skip = event.actionIndex)
                } else {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    previousX = event.getX(remaining)
                    previousY = event.getY(remaining)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val change = Matrix()
                if (event.pointerCount >= 2) {
                    val (first, second) = gesturePointers(event, skip = -1)
                    val x = (event.getX(first) + event.getX(second)) / 2f
                    val y = (event.getY(first) + event.getY(second)) / 2f
                    val span = hypot(event.getX(second) - event.getX(first), event.getY(second) - event.getY(first))
                    val angle = atan2(event.getY(second) - event.getY(first), event.getX(second) - event.getX(first))
                    if (span < 1f || previousSpan < 1f) return true
                    change.postTranslate(x - previousX, y - previousY)
                    change.postScale(span / previousSpan, span / previousSpan, x, y)
                    change.postRotate(Math.toDegrees((angle - previousAngle).toDouble()).toFloat(), x, y)
                    previousX = x
                    previousY = y
                    previousSpan = span
                    previousAngle = angle
                } else {
                    change.postTranslate(event.x - previousX, event.y - previousY)
                    previousX = event.x
                    previousY = event.y
                }
                applyTransform(change)
            }
        }
        return true
    }

    private fun applyTransform(change: Matrix) {
        val onScreen = Matrix(layerMatrix)
        onScreen.postConcat(viewMatrix)
        onScreen.postConcat(change)
        viewMatrix.invert(inverseMatrix)
        onScreen.postConcat(inverseMatrix)
        layerMatrix.set(onScreen)
        publishTransform()
        onTransformMoved()
    }

    /** Resizes what's being transformed around a point on screen, for dragging a corner handle. */
    fun scaleTransform(factor: Float, screenX: Float, screenY: Float) {
        applyTransform(Matrix().apply { postScale(factor, factor, screenX, screenY) })
    }

    /**
     * Pins one corner of [corners], given in layer space, to a point on screen while the other three
     * stay put, so the layer bends into perspective.
     */
    fun moveTransformCorner(corners: FloatArray, corner: Int, screenX: Float, screenY: Float) {
        val target = FloatArray(8)
        for (index in 0 until 4) {
            val spot = if (index == corner) floatArrayOf(screenX, screenY) else transformedToScreen(corners[index * 2], corners[index * 2 + 1])
            target[index * 2] = spot[0]
            target[index * 2 + 1] = spot[1]
        }
        viewMatrix.invert(inverseMatrix)
        inverseMatrix.mapPoints(target)
        val bent = Matrix()
        if (!bent.setPolyToPoly(corners, 0, target, 0, 4)) return
        layerMatrix.set(bent)
        publishTransform()
        onTransformMoved()
    }

    /** Where a point of the layer sits on screen right now, with its transform applied. */
    fun transformedToScreen(x: Float, y: Float): FloatArray {
        val point = floatArrayOf(x, y)
        layerMatrix.mapPoints(point)
        viewMatrix.mapPoints(point)
        return point
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (liquifyTool >= 0) showLiquifyRing(event.x, event.y)
        onPenNear()
        return super.onHoverEvent(event)
    }

    private fun showLiquifyRing(x: Float, y: Float) {
        val values = viewValues()
        val zoom = hypot(values[Matrix.MSCALE_X], values[Matrix.MSKEW_Y])
        onLiquifyRing(x, y, brushDiameter / 2f * zoom)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (ignorePen) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) ignorePen = false
            return true
        }
        if (guideOwnsTouch || (event.actionMasked == MotionEvent.ACTION_DOWN && guideTouch?.invoke(event) == true)) {
            if (guideOwnsTouch) guideTouch?.invoke(event)
            guideOwnsTouch = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            return true
        }
        if (transformMode) return onTransformEvent(event)
        if (toolGesture) return onToolGesture(event)
        if (penPicking) return onPenPick(event)
        if (sketchHeld && sketchByPen) return onSketchEvent(event)
        val index = event.actionIndex
        val startsStroke = acceptsInput &&
            event.actionMasked == MotionEvent.ACTION_DOWN && isPen(event, index)
        return if (startsStroke || penPointerId != MotionEvent.INVALID_POINTER_ID) {
            onPenEvent(event)
        } else {
            onFingerEvent(event)
        }
    }

    private fun isPen(event: MotionEvent, index: Int) = when (event.getToolType(index)) {
        MotionEvent.TOOL_TYPE_STYLUS,
        MotionEvent.TOOL_TYPE_ERASER,
        MotionEvent.TOOL_TYPE_MOUSE -> true
        else -> false
    }

    /** Hands a touch on a 3D layer to the engine, which decides if it draws, turns, or moves the surface. */
    private fun beginSketch(event: MotionEvent, kind: BrushKind, draws: Boolean, x: Float, y: Float) {
        sketchPointer = event.getPointerId(0)
        sketchByPen = draws
        viewMatrix.invert(inverseMatrix)
        val spot = floatArrayOf(x, y).also(inverseMatrix::mapPoints)
        val surface = surfaces[kind.id] ?: kind.surface
        val red = Color.red(brushColor) / 255f
        val green = Color.green(brushColor) / 255f
        val blue = Color.blue(brushColor) / 255f
        val diameter = brushDiameter
        val pressure = sketchPressure(event.pressure)
        val reach = SKETCH_REACH_DP * resources.displayMetrics.density / viewZoom
        act {
            NativeEngine.sketchDown(
                it, max(kind.sketch, 0), diameter, red, green, blue, surface.paper, surface.depth, surface.scale, surface.rough,
                kind.isEraser, draws, spot[0], spot[1], pressure, reach,
            )
        }
    }

    private fun sketchPressure(raw: Float) = max(0.01f, feltPressure(raw, pressureCurve, 0f, 0f))

    private fun moveSketch(event: MotionEvent) {
        val index = event.findPointerIndex(sketchPointer)
        if (index < 0) return
        val places = FloatArray((event.historySize + 1) * 3)
        val spot = FloatArray(2)
        for (step in 0..event.historySize) {
            val now = step == event.historySize
            spot[0] = if (now) event.getX(index) else event.getHistoricalX(index, step)
            spot[1] = if (now) event.getY(index) else event.getHistoricalY(index, step)
            inverseMatrix.mapPoints(spot)
            places[step * 3] = spot[0]
            places[step * 3 + 1] = spot[1]
            places[step * 3 + 2] = sketchPressure(if (now) event.getPressure(index) else event.getHistoricalPressure(index, step))
        }
        act { NativeEngine.sketchMove(it, places) }
    }

    private fun endSketch(cancelled: Boolean) {
        sketchPointer = MotionEvent.INVALID_POINTER_ID
        act { engine ->
            val did = if (cancelled) 0.also { NativeEngine.sketchCancel(engine) } else NativeEngine.sketchUp(engine)
            val view = NativeEngine.sketchView(engine)
            post { onSketchDone(did, view) }
        }
        if (sketchByPen) onStrokeEnd()
    }

    private val sketchHeld get() = sketchPointer != MotionEvent.INVALID_POINTER_ID

    private fun onSketchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> moveSketch(event)
            MotionEvent.ACTION_UP -> endSketch(cancelled = false)
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == sketchPointer) endSketch(cancelled = false)
            MotionEvent.ACTION_CANCEL -> endSketch(cancelled = true)
        }
        return true
    }

    private fun onPenEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            event.getToolType(0) != MotionEvent.TOOL_TYPE_ERASER
        ) {
            val spot = screenToCanvas(event.x, event.y)
            shapeFill = null
            if (liquifyTool >= 0) {
                toolGesture = true
                gestureStartX = spot[0]
                gestureStartY = spot[1]
                return onToolGesture(event)
            }
            if (selectionTool == SelectionTool.WAND) {
                onWandTap(spot[0].toInt(), spot[1].toInt())
                return true
            }
            if (selectionTool == SelectionTool.NONE && brushKind.mode == BrushMode.LASSO) shapeFill = brushKind
            if (selectionTool == SelectionTool.LASSO || brushKind.mode == BrushMode.GRADIENT || shapeFill != null) {
                toolGesture = true
                strokePathSize = 0
                gestureStartX = spot[0]
                gestureStartY = spot[1]
                return onToolGesture(event)
            }
            if (brushKind.mode == BrushMode.FILL) {
                onFillTap(spot[0].toInt(), spot[1].toInt())
                return true
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER && eraserKind.mode == BrushMode.LASSO
        ) {
            shapeFill = eraserKind
            toolGesture = true
            strokePathSize = 0
            return onToolGesture(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                penPointerId = event.getPointerId(0)
                requestUnbufferedDispatch(event)
                viewMatrix.invert(inverseMatrix)
                val tool = event.getToolType(0)
                strokePathSize = 0
                pressureTotal = 0f
                pressureSamples = 0
                speedTime = -1L
                speedLevel = 0f
                snapAnchorX = event.x
                snapAnchorY = event.y
                val buttonPressed = event.buttonState and
                    (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0
                if (buttonPressed && penButtonAction == 2) {
                    penPointerId = MotionEvent.INVALID_POINTER_ID
                    ignorePen = true
                    onUndoGesture()
                    return true
                }
                if (buttonPressed && penButtonAction == 3) {
                    penPointerId = MotionEvent.INVALID_POINTER_ID
                    ignorePen = true
                    onQuickMenu(event.x, event.y)
                    return true
                }
                val erasing = tool == MotionEvent.TOOL_TYPE_ERASER || (buttonPressed && penButtonAction == 1)
                if (sketching && !(buttonPressed && penButtonAction == 0)) {
                    penPointerId = MotionEvent.INVALID_POINTER_ID
                    onStrokeStart()
                    beginSketch(event, if (erasing) eraserKind else brushKind, draws = true, event.x, event.y)
                    return true
                }
                stabilizer.reset(if (erasing) 0f else stabilizerStrength)
                assistOrigin = null
                assistLine = Float.NaN
                strokeKind = if (erasing) eraserKind else brushKind
                onStrokeStart()
                predictor.record(event)
                sendStroke(event, begin = true, end = false)
                pressX = event.x
                pressY = event.y
                if (buttonPressed && penButtonAction == 0) {
                    startPenPick()
                } else if (!strokeKind.isEraser && strokeKind.mode == BrushMode.PAINT) {
                    postDelayed(penHold, PEN_HOLD_MS)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - pressX, event.y - pressY) > penHoldTravel) removeCallbacks(penHold)
                if (snapShapes && strokeKind.mode == BrushMode.PAINT &&
                    hypot(event.x - snapAnchorX, event.y - snapAnchorY) > penHoldTravel
                ) {
                    snapAnchorX = event.x
                    snapAnchorY = event.y
                    removeCallbacks(snapHold)
                    postDelayed(snapHold, SNAP_HOLD_MS)
                }
                predictor.record(event)
                sendStroke(event, begin = false, end = false)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(penHold)
                finishStroke(event)
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (event.getPointerId(event.actionIndex) == penPointerId) finishStroke(event)
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(penHold)
                cancelStroke()
            }
        }
        return true
    }

    private fun onLiquifyEvent(event: MotionEvent, x: Float, y: Float): Boolean {
        showLiquifyRing(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val fromX = gestureStartX
                val fromY = gestureStartY
                val radius = brushDiameter / 2f
                val strength = liquifyStrength * event.pressure.coerceIn(0.2f, 1f)
                val mode = liquifyTool
                act { NativeEngine.liquifyDab(it, fromX, fromY, x, y, radius, strength, mode) }
                gestureStartX = x
                gestureStartY = y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> toolGesture = false
        }
        return true
    }

    private fun onToolGesture(event: MotionEvent): Boolean {
        val spot = screenToCanvas(event.x, event.y)
        if (liquifyTool >= 0) return onLiquifyEvent(event, spot[0], spot[1])
        val lasso = selectionTool == SelectionTool.LASSO || shapeFill != null
        if (lasso && lassoShape != LassoShape.FREEHAND) return onShapedLasso(event, spot)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (lasso) {
                    // Every sample the pen sent, so a quick loop stays round instead of turning into corners.
                    for (index in 0 until event.historySize) {
                        val past = screenToCanvas(event.getHistoricalX(index), event.getHistoricalY(index))
                        rememberPath(floatArrayOf(past[0], past[1], 0f, 0f, 0f))
                        onLassoMove(event.getHistoricalX(index), event.getHistoricalY(index))
                    }
                    rememberPath(floatArrayOf(spot[0], spot[1], 0f, 0f, 0f))
                    onLassoMove(event.x, event.y)
                } else {
                    onGradientMove(floatArrayOf(gestureStartX, gestureStartY, spot[0], spot[1]))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                toolGesture = false
                val fill = shapeFill
                when {
                    fill != null -> onLassoFill(strokePath.copyOf(strokePathSize), fill.isEraser)
                    lasso -> onLassoDone(strokePath.copyOf(strokePathSize))
                    else -> onGradientDone()
                }
            }
        }
        return true
    }

    /** Rectangles and ellipses follow a drag from corner to corner; polygons gather a corner per tap. */
    private fun onShapedLasso(event: MotionEvent, spot: FloatArray): Boolean {
        val action = event.actionMasked
        if (lassoShape == LassoShape.POLYGON) {
            when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> showShape(polygon.toFloatArray() + spot[0] + spot[1])
                MotionEvent.ACTION_UP -> {
                    toolGesture = false
                    val first = if (polygon.size >= 2) canvasToScreen(polygon[0], polygon[1]) else null
                    // Tapping the first corner again closes the shape.
                    if (first != null && polygon.size >= 6 && hypot(event.x - first[0], event.y - first[1]) < closeDistance) {
                        val points = polygon.toFloatArray()
                        polygon.clear()
                        finishShape(points)
                    } else {
                        polygon.add(spot[0])
                        polygon.add(spot[1])
                        showShape(polygon.toFloatArray())
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    toolGesture = false
                    showShape(polygon.toFloatArray())
                }
            }
            return true
        }
        val points = boxShape(gestureStartX, gestureStartY, spot[0], spot[1])
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> showShape(points)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                toolGesture = false
                val wide = kotlin.math.abs(spot[0] - gestureStartX)
                val tall = kotlin.math.abs(spot[1] - gestureStartY)
                finishShape(if (action == MotionEvent.ACTION_UP && wide > 2f && tall > 2f) points else FloatArray(0))
            }
        }
        return true
    }

    /** The corners of a rectangle, or points around an ellipse, fitted between two corners. */
    private fun boxShape(fromX: Float, fromY: Float, toX: Float, toY: Float): FloatArray {
        if (lassoShape == LassoShape.RECTANGLE) return floatArrayOf(fromX, fromY, toX, fromY, toX, toY, fromX, toY)
        val centerX = (fromX + toX) / 2f
        val centerY = (fromY + toY) / 2f
        val radiusX = kotlin.math.abs(toX - fromX) / 2f
        val radiusY = kotlin.math.abs(toY - fromY) / 2f
        return FloatArray(ELLIPSE_POINTS * 2) { index ->
            val angle = (index / 2) * 2.0 * Math.PI / ELLIPSE_POINTS
            if (index % 2 == 0) centerX + radiusX * kotlin.math.cos(angle).toFloat() else centerY + radiusY * kotlin.math.sin(angle).toFloat()
        }
    }

    private fun showShape(points: FloatArray) {
        val screen = points.copyOf()
        viewMatrix.mapPoints(screen)
        onLassoShape(screen)
    }

    /** Draws the polygon in progress again, after the view moves. */
    fun redrawLassoShape() {
        if (polygon.isNotEmpty()) showShape(polygon.toFloatArray())
    }

    private fun finishShape(points: FloatArray) {
        val fill = shapeFill
        if (fill != null) onLassoFill(points, fill.isEraser) else onLassoDone(points)
    }

    /** Holding the pen at the end of a stroke swaps it for the clean shape it resembles. */
    private fun snapStroke() {
        if (penPointerId == MotionEvent.INVALID_POINTER_ID) return
        val shape = snapShape(strokePath.copyOf(strokePathSize), snapGuides) ?: return
        val kind = strokeKind
        val pressure = if (pressureSamples > 0) pressureTotal / pressureSamples else 0.5f
        ignorePen = true
        penPointerId = MotionEvent.INVALID_POINTER_ID
        renderer.cancel()
        act {
            NativeEngine.cancelStroke(it)
            post {
                drawShape(kind, shape, pressure)
                onShapeSnapped(kind, shape, pressure)
            }
        }
    }

    /** Takes back the last shape and draws it again, for dragging a snapped shape's handles. */
    fun redrawShape(kind: BrushKind, shape: FloatArray, pressure: Float) {
        act { post { drawShape(kind, shape, pressure) } }
    }

    private fun drawShape(kind: BrushKind, shape: FloatArray, pressure: Float) {
        val color = kind.strokeColor(brushColor, colorRandom, colorVariety)
        val count = shape.size / 2
        val samples = FloatArray(count * NativeEngine.SAMPLE_STRIDE)
        for (index in 0 until count) {
            samples[index * NativeEngine.SAMPLE_STRIDE] = shape[index * 2]
            samples[index * NativeEngine.SAMPLE_STRIDE + 1] = shape[index * 2 + 1]
            samples[index * NativeEngine.SAMPLE_STRIDE + 2] = pressure
        }
        renderer.renderFrontBufferedLayer(
            RenderOp.Stroke(
                begin = true,
                end = true,
                brush = brushState(kind, color),
                view = viewValues(),
                samples = samples,
                predicted = FloatArray(0),
            ),
        )
        renderer.commit()
        onStrokeRecord(brushState(kind, color), samples)
        onStrokeCommitted()
        onStrokeEnd()
        if (!kind.isEraser) onStrokePath(shape)
    }

    private fun cancelStroke() {
        removeCallbacks(snapHold)
        penPointerId = MotionEvent.INVALID_POINTER_ID
        renderer.cancel()
        act { NativeEngine.cancelStroke(it) }
        onStrokeEnd()
    }

    /** Holding the pen still turns the stroke into a color pick, leaving no mark. */
    private fun startPenPick() {
        removeCallbacks(penHold)
        cancelStroke()
        penPicking = true
        picking = true
        pickAt(pressX, pressY)
    }

    private fun onPenPick(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> pickAt(event.x, event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                penPicking = false
                endPick()
            }
        }
        return true
    }

    private fun finishStroke(event: MotionEvent) {
        removeCallbacks(snapHold)
        predictor.record(event)
        sendStroke(event, begin = false, end = true)
        renderer.commit()
        penPointerId = MotionEvent.INVALID_POINTER_ID
        val total = strokeSamples.sumOf { it.size }
        val recorded = FloatArray(total)
        var filled = 0
        strokeSamples.forEach {
            it.copyInto(recorded, filled)
            filled += it.size
        }
        strokeSamples.clear()
        onStrokeRecord(brushState(strokeKind, strokeColor), recorded)
        onStrokeCommitted()
        onStrokeEnd()
        if (!strokeKind.isEraser) onStrokePath(strokePath.copyOf(strokePathSize))
    }

    private fun sendStroke(event: MotionEvent, begin: Boolean, end: Boolean) {
        val predicted = if (end || stabilizer.isActive) null else predictor.predict()
        val samples = readSamples(event, stabilize = true)
        rememberPath(samples)
        if (begin) {
            strokeSamples.clear()
            strokeColor = strokeKind.strokeColor(brushColor, colorRandom, colorVariety)
            val source = cloneSource
            if (strokeKind.mode == BrushMode.CLONE && source != null && cloneOffset == null && samples.size >= 2) {
                cloneOffset = floatArrayOf(source[0] - samples[0], source[1] - samples[1])
            }
        }
        if (strokeKind.mode == BrushMode.CLONE && samples.size >= 2) {
            cloneOffset?.let { onCloneMoved?.invoke(samples[samples.size - NativeEngine.SAMPLE_STRIDE] + it[0], samples[samples.size - NativeEngine.SAMPLE_STRIDE + 1] + it[1]) }
        }
        strokeSamples.add(samples)
        val op = RenderOp.Stroke(
            begin = begin,
            end = end,
            brush = brushState(strokeKind, strokeColor, cloneOffset?.copyOf()),
            view = viewValues(),
            samples = samples,
            predicted = predicted?.let { readSamples(it, stabilize = false) } ?: FloatArray(0),
        )
        predicted?.recycle()
        renderer.renderFrontBufferedLayer(op)
    }

    private fun rememberPath(samples: FloatArray) {
        val needed = strokePathSize + samples.size / NativeEngine.SAMPLE_STRIDE * 2
        if (needed > strokePath.size) strokePath = strokePath.copyOf(needed * 2)
        for (offset in samples.indices step NativeEngine.SAMPLE_STRIDE) {
            strokePath[strokePathSize++] = samples[offset]
            strokePath[strokePathSize++] = samples[offset + 1]
            pressureTotal += samples[offset + 2]
            pressureSamples++
        }
    }

    private fun readSamples(event: MotionEvent, stabilize: Boolean): FloatArray {
        val index = event.findPointerIndex(penPointerId)
        if (index < 0) return FloatArray(0)
        val history = event.historySize
        val values = FloatArray((history + 1) * NativeEngine.SAMPLE_STRIDE)
        val rotation = viewRotation()
        for (position in 0..history) {
            val past = position < history
            val orientation = if (past) {
                event.getHistoricalOrientation(index, position)
            } else {
                event.getOrientation(index)
            }
            val tilt = if (past) {
                event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, index, position)
            } else {
                event.getAxisValue(MotionEvent.AXIS_TILT, index)
            }
            point[0] = if (past) event.getHistoricalX(index, position) else event.getX(index)
            point[1] = if (past) event.getHistoricalY(index, position) else event.getY(index)
            if (stabilize) {
                val time = if (past) event.getHistoricalEventTime(position) else event.eventTime
                if (speedTime >= 0 && time > speedTime) {
                    val dpPerMs = hypot(point[0] - speedX, point[1] - speedY) / resources.displayMetrics.density / (time - speedTime)
                    speedLevel += (min(dpPerMs / SPEED_FULL_DP_PER_MS, 1f) - speedLevel) * SPEED_SMOOTHING
                }
                if (time > speedTime) {
                    speedX = point[0]
                    speedY = point[1]
                    speedTime = time
                }
            }
            inverseMatrix.mapPoints(point)
            if (stabilize) stabilizer.next(point)
            if (stabilize) assist(point)
            var offset = position * NativeEngine.SAMPLE_STRIDE
            values[offset++] = point[0]
            values[offset++] = point[1]
            val raw = if (past) event.getHistoricalPressure(index, position) else event.getPressure(index)
            values[offset++] = feltPressure(raw, pressureCurve, speedDynamics, speedLevel)
            values[offset++] = tilt * tiltAmount
            values[offset] = orientation - PI.toFloat() / 2f + rotation
        }
        return values
    }

    /**
     * Keeps a stroke on a guide line while Drawing Assist is on: it waits at its start until it's
     * clear which way it heads, then follows the nearest guide direction through its start.
     */
    private fun assist(point: FloatArray) {
        val directions = assistDirections ?: return
        val origin = assistOrigin ?: floatArrayOf(point[0], point[1]).also {
            assistOrigin = it
            return
        }
        val dx = point[0] - origin[0]
        val dy = point[1] - origin[1]
        if (assistLine.isNaN()) {
            if (hypot(dx, dy) < ASSIST_DECIDE_DP * resources.displayMetrics.density / viewZoom) {
                point[0] = origin[0]
                point[1] = origin[1]
                return
            }
            assistLine = assistAngle(directions(origin[0], origin[1]), dx, dy) ?: Float.POSITIVE_INFINITY
        }
        if (assistLine.isInfinite()) return
        val cosine = kotlin.math.cos(assistLine)
        val sine = kotlin.math.sin(assistLine)
        val along = dx * cosine + dy * sine
        point[0] = origin[0] + along * cosine
        point[1] = origin[1] + along * sine
    }

    private fun viewRotation(): Float {
        val values = viewValues()
        return -atan2(values[Matrix.MSKEW_X], values[Matrix.MSCALE_X])
    }

    private fun onFingerEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                maxFingers = 1
                tapSpent = false
                gestureStart = event.eventTime
                travel = 0f
                pressX = event.x
                pressY = event.y
                onGestureStart()
                postDelayed(pickAtPress, LONG_PRESS_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(pickAtPress)
                if (sketchHeld) endSketch(cancelled = false)  // A second finger moves the canvas instead.
                removeCallbacks(holdRepeat)
                if (event.pointerCount == 2) {
                    viewGestureStart = event.eventTime
                    viewGestureSpan = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
                }
                // A finger still resting from the last tap doesn't count toward the next one.
                if (tapSpent) {
                    tapSpent = false
                    maxFingers = 0
                    gestureStart = event.eventTime
                    travel = 0f
                }
                maxFingers += 1
                captureGesture(event, skip = -1)
                if (event.pointerCount == 3) {
                    threeStartX = averageX(event)
                    threeStartY = averageY(event)
                    threeSwiped = false
                }
                if (maxFingers == 2 || maxFingers == 3) postDelayed(holdRepeat, HOLD_REPEAT_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (picking) {
                    pickAt(event.x, event.y)
                } else if (sketchHeld) {
                    moveSketch(event)
                } else if (event.pointerCount == 3) {
                    // Three fingers don't move the canvas: swiped down, they open cut, copy, and paste.
                    val down = averageY(event) - threeStartY
                    val across = kotlin.math.abs(averageX(event) - threeStartX)
                    travel = max(travel, hypot(averageX(event) - threeStartX, down))
                    if (travel >= tapTravel) removeCallbacks(holdRepeat)
                    if (!threeSwiped && down > THREE_SWIPE_DP * resources.displayMetrics.density && down > across) {
                        threeSwiped = true
                        tapSpent = true
                        onCopyMenu(averageX(event), averageY(event))
                    }
                } else if (event.pointerCount >= 2) {
                    applyGesture(event)
                    if (travel >= tapTravel) removeCallbacks(holdRepeat)
                } else if (hypot(event.x - pressX, event.y - pressY) > tapTravel) {
                    removeCallbacks(pickAtPress)
                    // On a 3D layer, one finger turns the view or carries the surface.
                    if (sketching && acceptsInput && maxFingers == 1) beginSketch(event, brushKind, draws = false, pressX, pressY)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pickAtPress)
                removeCallbacks(holdRepeat)
                if (sketchHeld) endSketch(cancelled = true)
                endPick()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount == 2) endViewGesture(event)
                // The first finger to lift ends a multi-finger tap, so quick taps in a row each count.
                endFingerTap(event)
                if (event.pointerCount >= 3) captureGesture(event, skip = event.actionIndex)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(pickAtPress)
                endPick()
                if (sketchHeld) endSketch(cancelled = false)
                val isTap = !tapSpent && travel < tapTravel && event.eventTime - gestureStart < TAP_TIMEOUT_MS
                if (isTap && maxFingers == 1 && acceptsInput && brushKind.mode == BrushMode.FILL &&
                    selectionTool == SelectionTool.NONE
                ) {
                    val spot = screenToCanvas(event.x, event.y)
                    onFillTap(spot[0].toInt(), spot[1].toInt())
                }
                endFingerTap(event)
            }
        }
        return true
    }

    private var threeStartX = 0f
    private var threeStartY = 0f
    private var threeSwiped = false

    private fun averageX(event: MotionEvent) = (0 until event.pointerCount).sumOf { event.getX(it).toDouble() }.toFloat() / event.pointerCount
    private fun averageY(event: MotionEvent) = (0 until event.pointerCount).sumOf { event.getY(it).toDouble() }.toFloat() / event.pointerCount

    private fun endFingerTap(event: MotionEvent) {
        removeCallbacks(holdRepeat)
        if (tapSpent || maxFingers < 2) return
        tapSpent = true
        if (travel >= tapTravel || event.eventTime - gestureStart >= TAP_TIMEOUT_MS) return
        when (maxFingers) {
            2 -> onUndoGesture()
            3 -> onRedoGesture()
            4 -> onToggleInterface()
        }
    }

    // Holding two or three fingers still keeps undoing or redoing until they lift or move.
    private val holdRepeat = object : Runnable {
        override fun run() {
            if (travel >= tapTravel) return
            tapSpent = true
            if (maxFingers == 2) onUndoGesture() else if (maxFingers == 3) onRedoGesture() else return
            postDelayed(this, REPEAT_MS)
        }
    }

    private fun pickAt(screenX: Float, screenY: Float) {
        val spot = screenToCanvas(screenX, screenY)
        val x = spot[0].toInt()
        val y = spot[1].toInt()
        if (x !in 0 until canvasWidth || y !in 0 until canvasHeight) return
        act { engine ->
            val color = if (pickFromLayer) {
                // A clear spot on the layer keeps the color you had.
                NativeEngine.pickLayerColor(engine, x, y).takeIf { it != 0 } ?: return@act
            } else {
                NativeEngine.pickColor(engine, x, y) or 0xFF000000.toInt()
            }
            post { onPickMove(color, screenX, screenY) }
        }
    }

    private val pickAtPress = Runnable {
        picking = true
        pickAt(pressX, pressY)
    }

    private fun endPick() {
        if (!picking) return
        picking = false
        // Waits its turn on the GL thread, so a color still being read can't reopen the ring.
        act { post { onPickEnd() } }
    }

    private fun gesturePointers(event: MotionEvent, skip: Int): Pair<Int, Int> {
        val indices = (0 until event.pointerCount).filter { it != skip }
        return indices[0] to indices[1]
    }

    /**
     * A quick pinch inward fits the whole canvas again. A slower gesture that leaves the canvas
     * nearly straight settles it exactly straight.
     */
    private fun endViewGesture(event: MotionEvent) {
        if (travel < tapTravel) return
        val quick = event.eventTime - viewGestureStart < QUICK_PINCH_MS
        if (quick && previousSpan < viewGestureSpan * QUICK_PINCH_SHARE) {
            fitView()
            return
        }
        val degrees = Math.toDegrees(viewRotation().toDouble()).toFloat()
        val straight = Math.round(degrees / 90f) * 90f
        if (degrees != straight && kotlin.math.abs(degrees - straight) < ROTATION_SNAP_DEGREES) {
            viewMatrix.postRotate(straight - degrees, previousX, previousY)
            publishView()
        }
    }

    private fun captureGesture(event: MotionEvent, skip: Int) {
        val (first, second) = gesturePointers(event, skip)
        previousX = (event.getX(first) + event.getX(second)) / 2f
        previousY = (event.getY(first) + event.getY(second)) / 2f
        previousSpan = hypot(event.getX(second) - event.getX(first), event.getY(second) - event.getY(first))
        previousAngle = atan2(event.getY(second) - event.getY(first), event.getX(second) - event.getX(first))
    }

    private fun applyGesture(event: MotionEvent) {
        val (first, second) = gesturePointers(event, skip = -1)
        val x = (event.getX(first) + event.getX(second)) / 2f
        val y = (event.getY(first) + event.getY(second)) / 2f
        val span = hypot(event.getX(second) - event.getX(first), event.getY(second) - event.getY(first))
        val angle = atan2(event.getY(second) - event.getY(first), event.getX(second) - event.getX(first))
        if (span < 1f || previousSpan < 1f) return

        var turn = angle - previousAngle
        if (turn > PI) turn -= 2f * PI.toFloat()
        if (turn < -PI) turn += 2f * PI.toFloat()
        travel += hypot(x - previousX, y - previousY) + kotlin.math.abs(span - previousSpan) +
            kotlin.math.abs(turn) * span / 2f

        if (travel >= tapTravel) {
            val values = viewValues()
            val zoom = hypot(values[Matrix.MSCALE_X], values[Matrix.MSKEW_Y])
            val scale = (zoom * span / previousSpan).coerceIn(MIN_ZOOM, MAX_ZOOM) / zoom
            viewMatrix.postTranslate(x - previousX, y - previousY)
            viewMatrix.postScale(scale, scale, x, y)
            viewMatrix.postRotate(Math.toDegrees(turn.toDouble()).toFloat(), x, y)
            publishView()
        }
        previousX = x
        previousY = y
        previousSpan = span
        previousAngle = angle
    }
}
