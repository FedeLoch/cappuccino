package art.cappuccino.paint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The figure guide over the canvas: the body as bones and joints, or the face as an oval with
 * the levels where features usually sit. Points the notes are about turn the accent color.
 */
class FigureOverlay(context: Context, private val toScreen: (Float, Float) -> FloatArray) : View(context) {
    var body: FloatArray? = null
    var face: FloatArray? = null
    var flagged: Set<Int> = emptySet()
    var showFace = false
    var landmarks = true
    var editing = false

    private val density = resources.displayMetrics.density
    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val boneShadow = Paint(bone).apply {
        strokeWidth = 4.5f * density
        color = Color.argb(110, 30, 22, 18)
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = ACCENT
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }
    private val joint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val jointRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.argb(160, 30, 22, 18)
    }
    private val warn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT
        textSize = 11f * density
    }

    private fun screen(points: FloatArray, index: Int) = toScreen(points[index * 2], points[index * 2 + 1])

    override fun onDraw(canvas: Canvas) {
        if (showFace) face?.let { drawFace(canvas, it) } else body?.let { drawBody(canvas, it) }
        // Both guides show while you draw; only the one being edited shows while editing.
        if (!editing) {
            if (showFace) body?.let { drawBody(canvas, it) } else face?.let { drawFace(canvas, it) }
        }
    }

    private fun drawBody(canvas: Canvas, points: FloatArray) {
        val spots = Array(BODY_JOINTS) { screen(points, it) }
        val top = spots[HEAD_TOP]
        val chin = spots[CHIN]
        val head = hypot(chin[0] - top[0], chin[1] - top[1])
        if (landmarks && head > 2f) drawLandmarks(canvas, spots, head)
        for ((from, to) in BODY_BONES) {
            if (from == CHIN && to == HEAD_TOP) continue
            canvas.drawLine(spots[from][0], spots[from][1], spots[to][0], spots[to][1], boneShadow)
            canvas.drawLine(spots[from][0], spots[from][1], spots[to][0], spots[to][1], bone)
        }
        // The head as an oval from its top to the chin, about three quarters as wide as it's tall.
        val angle = Math.toDegrees(atan2((chin[1] - top[1]).toDouble(), (chin[0] - top[0]).toDouble())).toFloat() - 90f
        canvas.save()
        canvas.rotate(angle, (top[0] + chin[0]) / 2f, (top[1] + chin[1]) / 2f)
        val oval = RectF(
            (top[0] + chin[0]) / 2f - head * 0.38f, (top[1] + chin[1]) / 2f - head / 2f,
            (top[0] + chin[0]) / 2f + head * 0.38f, (top[1] + chin[1]) / 2f + head / 2f,
        )
        canvas.drawOval(oval, boneShadow)
        canvas.drawOval(oval, bone)
        canvas.restore()
        spots.forEachIndexed { index, spot -> drawPoint(canvas, spot, index in flagged) }
    }

    private fun drawLandmarks(canvas: Canvas, spots: Array<FloatArray>, head: Float) {
        // Ticks at each landmark's height, beside the figure, measured in heads from the top.
        val right = spots.maxOf { it[0] } + head * 0.6f
        val top = spots[HEAD_TOP][1]
        for ((heads, name) in BODY_LANDMARKS) {
            val y = top + heads * head
            canvas.drawLine(right - head * 0.25f, y, right + head * 0.25f, y, dashed)
            canvas.drawText(tr(name), right + head * 0.35f, y + caption.textSize / 3f, caption)
        }
    }

    private fun drawFace(canvas: Canvas, points: FloatArray) {
        val crown = screen(points, 0)
        val chin = screen(points, 1)
        val length = hypot(chin[0] - crown[0], chin[1] - crown[1])
        if (length < 2f) return
        val angle = Math.toDegrees(atan2((chin[1] - crown[1]).toDouble(), (chin[0] - crown[0]).toDouble())).toFloat() - 90f
        val cx = (crown[0] + chin[0]) / 2f
        val cy = (crown[1] + chin[1]) / 2f
        canvas.save()
        canvas.rotate(angle, cx, cy)
        val top = cy - length / 2f
        val half = length * 0.37f
        val oval = RectF(cx - half, top, cx + half, top + length)
        canvas.drawOval(oval, boneShadow)
        canvas.drawOval(oval, bone)
        canvas.drawLine(cx, top, cx, top + length, dashed)
        for ((level, name) in FACE_LEVELS) {
            val y = top + level * length
            canvas.drawLine(cx - half * 0.9f, y, cx + half * 0.9f, y, dashed)
            canvas.drawText(tr(name), cx + half + 6f * density, y + caption.textSize / 3f, caption)
        }
        canvas.restore()
        for (index in 0 until FACE_POINTS) drawPoint(canvas, screen(points, index), index in flagged)
    }

    private fun drawPoint(canvas: Canvas, spot: FloatArray, flaggedPoint: Boolean) {
        val radius = (if (editing) 6.5f else 4.5f) * density
        canvas.drawCircle(spot[0], spot[1], radius, if (flaggedPoint) warn else joint)
        canvas.drawCircle(spot[0], spot[1], radius, jointRing)
    }

    /** The point under a touch, within reach of a finger, or -1. */
    fun pointAt(x: Float, y: Float): Int {
        val points = (if (showFace) face else body) ?: return -1
        val reach = 28f * density
        var best = -1
        var bestDistance = reach
        for (index in 0 until points.size / 2) {
            val spot = screen(points, index)
            val distance = hypot(spot[0] - x, spot[1] - y)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }
}

/**
 * The 3D model's preview over the canvas, drawn where the model will land. While a new frame
 * renders, the last one slides to wherever the model has moved since, so moving it follows the finger.
 */
private const val DOT_REACH_DP = 26

class ModelPreview(
    context: Context,
    private val canvasMatrix: () -> Matrix,
    private val center: () -> FloatArray,
) : View(context) {
    var bitmap: Bitmap? = null
    var scale = 1f
    var renderedX = 0f
    var renderedY = 0f
    /** Where each joint shows in canvas pixels, while the figure is posed by hand. */
    var joints: FloatArray? = null
        set(value) {
            field = value
            invalidate()
        }
    var heldJoint = -1
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val place = Matrix()

    private fun spot(joint: Int): FloatArray? = joints?.let { floatArrayOf(it[joint * 2], it[joint * 2 + 1]).also(canvasMatrix()::mapPoints) }

    /** The joint whose dot is under a spot on screen, or -1. */
    fun jointAt(x: Float, y: Float): Int {
        fun reach(joint: Int) = spot(joint)?.let { hypot(it[0] - x, it[1] - y) } ?: Float.MAX_VALUE
        return POSE_DOTS.minByOrNull(::reach)?.takeIf { reach(it) < context.dp(DOT_REACH_DP) } ?: -1
    }

    override fun onDraw(canvas: Canvas) {
        bitmap?.let { drawModel(canvas, it) }
        for (joint in POSE_DOTS) {
            val at = spot(joint) ?: return
            dot.color = if (joint == heldJoint) Color.WHITE else ACCENT
            canvas.drawCircle(at[0], at[1], context.dp(8).toFloat(), dot)
            dot.color = if (joint == heldJoint) ACCENT else Color.WHITE
            canvas.drawCircle(at[0], at[1], context.dp(5).toFloat(), dot)
        }
    }

    private fun drawModel(canvas: Canvas, image: Bitmap) {
        val now = center()
        place.setScale(1f / scale, 1f / scale)
        place.postTranslate(now[0] - renderedX, now[1] - renderedY)
        place.postConcat(canvasMatrix())
        canvas.drawBitmap(image, place, paint)
    }
}

/** Where the warp surface puts a spot of its box, s and t from 0 to 1, as the engine's cubic surface. */
fun warpPoint(controls: FloatArray, s: Float, t: Float): FloatArray {
    fun bernstein(i: Int, value: Float): Float {
        val u = 1f - value
        return when (i) {
            0 -> u * u * u
            1 -> 3f * value * u * u
            2 -> 3f * value * value * u
            else -> value * value * value
        }
    }
    var x = 0f
    var y = 0f
    for (row in 0 until 4) {
        for (column in 0 until 4) {
            val weight = bernstein(column, s) * bernstein(row, t)
            x += weight * controls[(row * 4 + column) * 2]
            y += weight * controls[(row * 4 + column) * 2 + 1]
        }
    }
    return floatArrayOf(x, y)
}

/** The warp's grid over the canvas: the bent surface's lines, and its 16 points to drag. */
class WarpOverlay(context: Context, private val toScreen: (Float, Float) -> FloatArray, private val controls: FloatArray) : View(context) {
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.WHITE
    }
    private val shadow = Paint(line).apply {
        strokeWidth = 3.5f * density
        color = Color.argb(100, 30, 22, 18)
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ACCENT
    }

    override fun onDraw(canvas: Canvas) {
        val path = android.graphics.Path()
        for (lineIndex in 0..3) {
            val fixed = lineIndex / 3f
            for (direction in 0..1) {
                for (step in 0..24) {
                    val moving = step / 24f
                    val spot = if (direction == 0) warpPoint(controls, moving, fixed) else warpPoint(controls, fixed, moving)
                    val screen = toScreen(spot[0], spot[1])
                    if (step == 0) path.moveTo(screen[0], screen[1]) else path.lineTo(screen[0], screen[1])
                }
            }
        }
        canvas.drawPath(path, shadow)
        canvas.drawPath(path, line)
        for (index in 0 until 16) {
            val screen = toScreen(controls[index * 2], controls[index * 2 + 1])
            canvas.drawCircle(screen[0], screen[1], 7f * density, handle)
            canvas.drawCircle(screen[0], screen[1], 7f * density, ring)
        }
    }

    /** The point under a touch, within reach of a finger, or -1. */
    fun pointAt(x: Float, y: Float): Int {
        var best = -1
        var bestDistance = 36f * density
        for (index in 0 until 16) {
            val screen = toScreen(controls[index * 2], controls[index * 2 + 1])
            val distance = kotlin.math.hypot(screen[0] - x, screen[1] - y)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }
}

/** The clone tool's source: a ring with a cross where paint is copied from. */
class CloneRing(
    context: Context,
    private val toScreen: (Float, Float) -> FloatArray,
    private val source: () -> FloatArray?,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val radius = 16f * density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }
    private val shadow = Paint(line).apply {
        strokeWidth = 4.5f * density
        color = Color.argb(110, 30, 22, 18)
    }

    override fun onDraw(canvas: Canvas) {
        val spot = source() ?: return
        val at = toScreen(spot[0], spot[1])
        for (paint in listOf(shadow, line)) {
            canvas.drawCircle(at[0], at[1], radius, paint)
            canvas.drawLine(at[0] - radius * 0.45f, at[1], at[0] + radius * 0.45f, at[1], paint)
            canvas.drawLine(at[0], at[1] - radius * 0.45f, at[0], at[1] + radius * 0.45f, paint)
        }
    }

    /** Whether a touch at [x], [y] on screen is close enough to grab the ring. */
    fun near(x: Float, y: Float): Boolean {
        val spot = source() ?: return false
        val at = toScreen(spot[0], spot[1])
        return kotlin.math.hypot(x - at[0], y - at[1]) < radius * 2.2f
    }
}
