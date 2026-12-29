package art.cappuccino.paint

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.PopupWindow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

private const val PAGE_WIDTH = 120f
private const val PAGE_HEIGHT = 72f
private const val LOOP_MS = 4200L
private const val REST_MS = 550L
private const val CARD_WIDTH = 232

/** One flat shape of a demo. shared/tool_demos.py explains each field. */
internal class DemoShape(json: JSONObject) {
    val points = json.getJSONArray("p").floats()
    val morphed = json.optJSONArray("q")?.floats()
    val fill = json.color("f")
    val fillTo = json.color("f2")
    val line = json.color("l")
    val width = json.optDouble("w", 0.0).toFloat()
    val clip = json.optJSONArray("in")?.floats()
    val center = json.optJSONArray("o")?.floats() ?: floatArrayOf(0f, 0f)
    val eased = json.optInt("s") == 1
    val crawls = json.optInt("t") == 1
    val gradient = json.optJSONArray("g")
    val keys = json.optJSONObject("k")?.let { all -> all.keys().asSequence().associateWith { all.getJSONArray(it).floats() } }.orEmpty()

    fun at(key: String, t: Float, rest: Float) = keys[key]?.let { track(it, t, eased) } ?: rest

    private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }
    private fun JSONObject.color(key: String) = optString(key).takeIf { it.isNotEmpty() }?.let(::demoColor)
}

internal class ToolDemo(val text: String, val shapes: List<DemoShape>)

/** Reads #RRGGBB without android.graphics, so tests can load the demos too. */
internal fun demoColor(hex: String) = (0xFF shl 24) or hex.drop(1).toInt(16)

/** The value of a keyframe track at [t]; it holds before the first key and after the last. */
internal fun track(keys: FloatArray, t: Float, eased: Boolean): Float {
    if (t <= keys[0]) return keys[1]
    for (i in 2 until keys.size step 2) {
        if (t > keys[i]) continue
        val span = keys[i] - keys[i - 2]
        var part = if (span > 0f) (t - keys[i - 2]) / span else 1f
        if (eased) part = part * part * (3 - 2 * part)
        return keys[i - 1] + (keys[i + 1] - keys[i - 1]) * part
    }
    return keys.last()
}

internal fun readDemos(json: String): Map<String, ToolDemo> {
    val all = JSONObject(json)
    return all.keys().asSequence().associateWith { name ->
        val demo = all.getJSONObject(name)
        val shapes = demo.getJSONArray("shapes")
        ToolDemo(demo.getString("text"), List(shapes.length()) { DemoShape(shapes.getJSONObject(it)) })
    }
}

/**
 * Short looping demos of the tools. One shows when the pen or mouse rests on a button, or a finger
 * holds it, and leaves with the next touch. The web version plays the same file in demos.js.
 */
object ToolDemos {
    private var demos: Map<String, ToolDemo>? = null
    private var card: PopupWindow? = null

    internal val showing get() = card?.isShowing == true

    private fun all(context: Context) = demos ?: runCatching {
        readDemos(context.assets.open("tool_demos.json").bufferedReader().use { it.readText() })
    }.getOrDefault(emptyMap()).also { demos = it }

    /** The demo whose name reads [title] in the app's language. */
    internal fun nameFor(context: Context, title: String) = all(context).keys.firstOrNull { tr(it) == title }

    fun hide() {
        card?.dismiss()
        card = null
    }

    internal fun show(anchor: View, name: String) {
        hide()
        val context = anchor.context
        val demo = all(context)[name] ?: return
        val activity = context.activity() ?: return
        if (!anchor.isAttachedToWindow || activity.isFinishing) return
        val page = activity.window.decorView
        val width = context.dp(CARD_WIDTH)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(SURFACE, 14)
            setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(10))
            addView(DemoView(context, demo), LinearLayout.LayoutParams(-1, ((width - context.dp(12)) * PAGE_HEIGHT / PAGE_WIDTH).toInt()))
            addView(
                context.label(tr(name), 14f).apply { typeface = Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(context.dp(6), context.dp(8), context.dp(6), 0) },
            )
            addView(
                context.label(tr(demo.text), 12f, MUTED_TEXT),
                LinearLayout.LayoutParams(-1, -2).apply { setMargins(context.dp(6), context.dp(2), context.dp(6), 0) },
            )
        }
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val height = content.measuredHeight
        // Beside the panel the button is in, or under its bar, so it never covers the other tools.
        val spot = IntArray(2).also(anchor::getLocationOnScreen)
        val host = anchor.rootView
        val hostSpot = IntArray(2).also(host::getLocationOnScreen)
        val inPanel = host.height > context.dp(100) && host.width < page.width / 2
        val gap = context.dp(10)
        val x = when {
            !inPanel -> spot[0] + anchor.width / 2 - width / 2
            hostSpot[0] > page.width - hostSpot[0] - host.width -> hostSpot[0] - width - gap
            else -> hostSpot[0] + host.width + gap
        }
        val y = if (inPanel) spot[1] - context.dp(40) else spot[1] + anchor.height + context.dp(14)
        val edge = context.dp(8)
        card = PopupWindow(content, width, height).apply {
            isTouchable = false
            isOutsideTouchable = true
            isClippingEnabled = false
            elevation = context.dp(10).toFloat()
            animationStyle = android.R.style.Animation_Toast
            showAtLocation(
                page, Gravity.NO_GRAVITY,
                x.coerceIn(edge, maxOf(edge, page.width - width - edge)), y.coerceIn(edge, maxOf(edge, page.height - height - edge)),
            )
        }
        // The button may leave with its panel, and its demo goes with it.
        anchor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                hide()
            }
        })
    }

    private fun Context.activity(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
}

/**
 * Shows the demo called [title], if there is one, when the pen rests on this view or a finger
 * holds it. Bar buttons pass [hold] false, because holding one lifts it to another bar.
 */
@SuppressLint("ClickableViewAccessibility")
fun <T : View> T.explained(title: String, hold: Boolean = true): T = apply {
    val name = ToolDemos.nameFor(context, title) ?: return@apply
    val rest = Runnable { ToolDemos.show(this, name) }
    setOnHoverListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                tooltipText = null
                removeCallbacks(rest)
                postDelayed(rest, REST_MS)
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                removeCallbacks(rest)
                ToolDemos.hide()
            }
        }
        false
    }
    if (hold) {
        setOnLongClickListener {
            ToolDemos.show(this, name)
            true
        }
    }
}

/** Gives every option of a segmented control the same demo. */
fun LinearLayout.explainedOptions(title: String) = apply { (0 until childCount).forEach { getChildAt(it).explained(title) } }

internal class DemoView(context: Context, private val demo: ToolDemo) : View(context) {
    private val start = SystemClock.uptimeMillis()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.context.dp(9).toFloat())
        }
    }

    override fun onDraw(canvas: Canvas) {
        // With animations turned off, it rests on the middle of the story.
        val moving = ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) (SystemClock.uptimeMillis() - start) % LOOP_MS / LOOP_MS.toFloat() else 0.5f
        canvas.scale(width / PAGE_WIDTH, width / PAGE_WIDTH)
        canvas.drawColor(0xFFFBF6EC.toInt())
        demo.shapes.forEach { draw(canvas, it, t) }
        if (moving) postInvalidateOnAnimation()
    }

    private fun draw(canvas: Canvas, shape: DemoShape, t: Float) {
        val alpha = shape.at("a", t, 1f).coerceAtMost(1f)
        val drawn = shape.at("d", t, 1f)
        if (alpha <= 0f || drawn <= 0f) return
        canvas.save()
        shape.clip?.let {
            trace(it, 1f)
            canvas.clipPath(path)
        }
        canvas.translate(shape.at("x", t, 0f) + shape.center[0], shape.at("y", t, 0f) + shape.center[1])
        canvas.rotate(shape.at("r", t, 0f))
        shape.at("z", t, 1f).let { canvas.scale(it, it) }
        canvas.translate(-shape.center[0], -shape.center[1])
        val morph = if (shape.morphed != null) shape.at("m", t, 0f) else 0f
        val points = shape.morphed?.takeIf { morph > 0f }?.let { to -> FloatArray(to.size) { shape.points[it] + (to[it] - shape.points[it]) * morph } } ?: shape.points
        trace(points, drawn)
        paint.pathEffect = null
        paint.shader = null
        shape.gradient?.let { g ->
            paint.shader = LinearGradient(
                g.getDouble(2).toFloat(), g.getDouble(3).toFloat(), g.getDouble(4).toFloat(), g.getDouble(5).toFloat(),
                demoColor(g.getString(0)), demoColor(g.getString(1)), Shader.TileMode.CLAMP,
            )
        }
        val fill = if (shape.gradient != null) Color.BLACK else shape.fill?.let { from -> shape.fillTo?.let { blend(from, it, shape.at("c", t, 0f)) } ?: from }
        if (fill != null) {
            paint.style = Paint.Style.FILL
            paint.color = fill
            paint.alpha = (alpha * 255).toInt()
            canvas.drawPath(path, paint)
            paint.shader = null
        }
        shape.line?.let {
            paint.style = Paint.Style.STROKE
            paint.color = it
            paint.alpha = (alpha * 255).toInt()
            paint.strokeWidth = shape.width
            paint.strokeCap = if (shape.crawls) Paint.Cap.BUTT else Paint.Cap.ROUND
            if (shape.crawls) paint.pathEffect = DashPathEffect(floatArrayOf(3f, 2.5f), -t * 22 + 22)
            canvas.drawPath(path, paint)
        }
        canvas.restore()
    }

    /** Puts the first [drawn] share of the line through [points] in the path. */
    private fun trace(points: FloatArray, drawn: Float) {
        path.rewind()
        path.moveTo(points[0], points[1])
        fun length(i: Int) = hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1])
        var left = Float.MAX_VALUE
        if (drawn < 1f) left = (2 until points.size step 2).sumOf { length(it).toDouble() }.toFloat() * drawn
        for (i in 2 until points.size step 2) {
            val long = length(i)
            if (long >= left) {
                val part = if (long > 0f) left / long else 0f
                path.lineTo(points[i - 2] + (points[i] - points[i - 2]) * part, points[i - 1] + (points[i + 1] - points[i - 1]) * part)
                return
            }
            left -= long
            path.lineTo(points[i], points[i + 1])
        }
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun part(shift: Int) = (((from shr shift) and 0xFF) + (((to shr shift) and 0xFF) - ((from shr shift) and 0xFF)) * t).toInt() shl shift
        return (0xFF shl 24) or part(16) or part(8) or part(0)
    }
}
