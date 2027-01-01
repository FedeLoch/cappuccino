package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.max

/**
 * A saturation and brightness square above a hue bar. With [round], both have rounded corners, and
 * the rings show over white too.
 */
class ColorPicker(context: Context, color: Int, private val round: Int = 0, private val onPick: (Int) -> Unit) : View(context) {
    private val hsv = FloatArray(3).also { Color.colorToHSV(color, it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
        setColor(Color.WHITE)
    }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(4).toFloat()
        setColor(0x732A1D16)
    }
    private val corner = context.dp(round).toFloat()
    private val barHeight = context.dp(28).toFloat()
    private val gap = context.dp(12).toFloat()
    private var draggingHue = false

    private val squareHeight get() = height - barHeight - gap

    /** Follows a color chosen elsewhere. */
    fun show(color: Int) {
        Color.colorToHSV(color, hsv)
        invalidate()
    }

    private fun drawRing(canvas: Canvas, x: Float, y: Float) {
        if (round > 0) canvas.drawCircle(x, y, gap * 0.7f, shade)
        canvas.drawCircle(x, y, gap * 0.7f, ring)
    }

    /** Keeps a ring whole at the ends when the corners are round. */
    private fun inside(at: Float, end: Float) = if (round > 0) at.coerceIn(gap, max(gap, end - gap)) else at

    override fun onDraw(canvas: Canvas) {
        val pure = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        val width = width.toFloat()
        paint.shader = LinearGradient(0f, 0f, width, 0f, Color.WHITE, pure, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, 0f, width, squareHeight, corner, corner, paint)
        paint.shader = LinearGradient(
            0f, 0f, 0f, squareHeight, 0, Color.BLACK, Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(0f, 0f, width, squareHeight, corner, corner, paint)
        val hues = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        paint.shader = LinearGradient(0f, 0f, width, 0f, hues, null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, height - barHeight, width, height.toFloat(), corner, corner, paint)
        paint.shader = null
        drawRing(canvas, inside(hsv[1] * width, width), inside((1f - hsv[2]) * squareHeight, squareHeight))
        drawRing(canvas, inside(hsv[0] / 360f * width, width), height - barHeight / 2f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) draggingHue = event.y > squareHeight
        val x = (event.x / width).coerceIn(0f, 1f)
        if (draggingHue) {
            hsv[0] = x * 359.9f
        } else {
            hsv[1] = x
            hsv[2] = 1f - (event.y / squareHeight).coerceIn(0f, 1f)
        }
        invalidate()
        onPick(Color.HSVToColor(hsv))
        return true
    }
}

/**
 * Picks by lightness as the eye sees it: every color on a row looks equally light, so you can
 * change hue or strength without moving your values. Strength runs across, from gray to the
 * strongest a screen shows.
 */
class LightnessPicker(context: Context, color: Int, private val onPick: (Int) -> Unit) : View(context) {
    private var light = 0f
    private var strength = 0f
    private var hue = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
    }
    private val barHeight = context.dp(28).toFloat()
    private val gap = context.dp(12).toFloat()
    private var draggingHue = false
    private val plane = Bitmap.createBitmap(PLANE_SIZE, PLANE_SIZE, Bitmap.Config.ARGB_8888)
    private val hues = Bitmap.createBitmap(HUE_STEPS, 1, Bitmap.Config.ARGB_8888).apply {
        setPixels(IntArray(HUE_STEPS) { fromOklch(0.74f, 0.13f, it * TURN / (HUE_STEPS - 1)) }, 0, HUE_STEPS, 0, 0, HUE_STEPS, 1)
    }
    private val area = RectF()

    private val squareHeight get() = height - barHeight - gap

    init {
        val (l, c, h) = toOklch(color)
        light = l
        hue = (h + TURN) % TURN
        strength = (c / max(mostChroma(l, hue), 0.001f)).coerceIn(0f, 1f)
        fillPlane()
    }

    private fun fillPlane() {
        val pixels = IntArray(PLANE_SIZE * PLANE_SIZE)
        for (y in 0 until PLANE_SIZE) {
            val l = 1f - (y + 0.5f) / PLANE_SIZE
            val most = mostChroma(l, hue)
            for (x in 0 until PLANE_SIZE) pixels[y * PLANE_SIZE + x] = fromOklch(l, most * x / (PLANE_SIZE - 1f), hue)
        }
        plane.setPixels(pixels, 0, PLANE_SIZE, 0, 0, PLANE_SIZE, PLANE_SIZE)
    }

    override fun onDraw(canvas: Canvas) {
        val width = width.toFloat()
        area.set(0f, 0f, width, squareHeight)
        canvas.drawBitmap(plane, null, area, paint)
        area.set(0f, height - barHeight, width, height.toFloat())
        canvas.drawBitmap(hues, null, area, paint)
        ring.color = if (light > 0.7f) Color.BLACK else Color.WHITE
        canvas.drawCircle(strength * width, (1f - light) * squareHeight, gap * 0.7f, ring)
        ring.color = Color.WHITE
        canvas.drawCircle(hue / TURN * width, height - barHeight / 2f, gap * 0.7f, ring)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) draggingHue = event.y > squareHeight
        val x = (event.x / width).coerceIn(0f, 1f)
        if (draggingHue) {
            hue = x * TURN * 0.999f
            fillPlane()
        } else {
            strength = x
            light = 1f - (event.y / squareHeight).coerceIn(0f, 1f)
        }
        invalidate()
        onPick(fromOklch(light, strength * mostChroma(light, hue), hue))
        return true
    }

    private companion object {
        const val PLANE_SIZE = 40
        const val HUE_STEPS = 64
        const val TURN = 6.2831853f
    }
}
