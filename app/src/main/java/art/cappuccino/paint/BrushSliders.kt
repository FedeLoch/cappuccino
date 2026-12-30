package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val SLIDER_MAX = 1000
const val MAX_MARKS = 4
// The bar you see is slimmer than the area you can touch.
private const val SLIDER_WIDTH = 40
private const val SLIDER_INSET = 4
private const val SLIDER_HEIGHT = 156
private const val SLIDER_EDGE = 17
private const val FINE_DP = 40
private const val FINE = 0.2f
// How close, out of SLIDER_MAX, the handle settles on a mark, and counts as being on it.
private const val SNAP = 25
private const val ON_MARK = 8
private const val MARK_TAP = 70
private const val STEP = 20
private const val CARD_WIDTH = 112
private const val CARD_HEIGHT = 134
private const val CARD_TIP = 92
private const val MARK_WIDTH = 40
private const val MARK_HEIGHT = 34
private const val CARD_GAP = 6
private const val CARD_MS = 3000L
private const val MARK_COLOR = 0xFF8B887F.toInt()

/** The mark within [reach] of a slider's [value], or null. */
fun markNear(marks: List<Int>, value: Float, reach: Int): Int? =
    marks.minByOrNull { abs(it - value) }?.takeIf { abs(it - value) <= reach }

/** The marks once the one at [value] is taken off, or a new one is put there. */
fun toggleMark(marks: List<Int>, value: Int): List<Int> {
    val near = markNear(marks, value.toFloat(), ON_MARK)
    return when {
        near != null -> marks - near
        marks.size < MAX_MARKS -> (marks + value).sorted()
        else -> marks
    }
}

fun readMarks(text: String?): List<Int> =
    text.orEmpty().split(",").mapNotNull { it.toIntOrNull()?.coerceIn(0, SLIDER_MAX) }.distinct().sorted().take(MAX_MARKS)

/**
 * A bar with a flat handle that moves from where it is, so brushing against it changes nothing.
 * Drag away from the bar for finer steps, tap a thin mark to go to it, and tap twice to reset.
 */
@SuppressLint("ViewConstructor")
class BrushSlider(
    context: Context,
    private val change: (Int) -> Unit,
    private val touched: (fingerX: Float) -> Unit,
    private val reset: () -> Unit,
) : View(context) {
    var value = 0
        set(next) { field = next.coerceIn(0, SLIDER_MAX); invalidate() }
    var marks = emptyList<Int>()
        set(next) { field = next; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val edge = context.dp(SLIDER_EDGE).toFloat()
    private var raw = 0f
    private var lastY = 0f
    private var downY = 0f
    private var dragging = false
    private var lastTap = 0L

    init { background = InsetDrawable(context.rounded(SURFACE, SLIDER_WIDTH / 2 - SLIDER_INSET), context.dp(SLIDER_INSET), 0, context.dp(SLIDER_INSET), 0) }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(context.dp(SLIDER_WIDTH), context.dp(SLIDER_HEIGHT))

    private val travel get() = height - edge * 2f

    /** Where a value sits, in pixels from the bar's top. */
    fun spotOf(value: Int) = edge + travel * (1f - value / SLIDER_MAX.toFloat())

    override fun onDraw(canvas: Canvas) {
        marks.forEach { drawBar(canvas, spotOf(it), 12f, 1.5f, MARK_COLOR) }
        drawBar(canvas, spotOf(value), 18f, 6f, TEXT_COLOR)
    }

    private fun drawBar(canvas: Canvas, y: Float, widthDp: Float, heightDp: Float, color: Int) {
        val density = resources.displayMetrics.density
        val halfWidth = widthDp * density / 2f
        val halfHeight = heightDp * density / 2f
        paint.color = color
        box.set(width / 2f - halfWidth, y - halfHeight, width / 2f + halfWidth, y + halfHeight)
        canvas.drawRoundRect(box, halfHeight, halfHeight, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                raw = value.toFloat()
                downY = event.y
                lastY = event.y
                dragging = false
                touched(event.x)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    if (abs(event.y - downY) < ViewConfiguration.get(context).scaledTouchSlop) return true
                    dragging = true
                    lastY = event.y
                }
                val fine = event.x > width + context.dp(FINE_DP) || event.x < -context.dp(FINE_DP)
                raw = (raw - (event.y - lastY) / travel * SLIDER_MAX * (if (fine) FINE else 1f)).coerceIn(0f, SLIDER_MAX.toFloat())
                lastY = event.y
                go((if (fine) null else markNear(marks, raw, SNAP)) ?: raw.roundToInt())
                touched(event.x)
            }
            MotionEvent.ACTION_UP -> if (!dragging) tap(event)
        }
        return true
    }

    private fun tap(event: MotionEvent) {
        val at = (1f - (event.y - edge) / travel) * SLIDER_MAX
        val mark = markNear(marks, at, MARK_TAP)
        if (mark != null) {
            lastTap = 0L
            go(mark)
        } else if (event.eventTime - lastTap < ViewConfiguration.getDoubleTapTimeout()) {
            lastTap = 0L
            reset()
        } else {
            lastTap = event.eventTime
        }
        touched(event.x)
    }

    private fun go(next: Int) {
        if (next == value) return
        value = next
        if (next in marks) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        change(value)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = SeekBar::class.java.name
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, SLIDER_MAX.toFloat(), value.toFloat())
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> STEP
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -STEP
            else -> return super.performAccessibilityAction(action, arguments)
        }
        go((value + step).coerceIn(0, SLIDER_MAX))
        return true
    }
}

/** The brush's tip as it paints, at its real size on screen until it outgrows the view. */
class TipView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        color = Color.argb(60, 74, 52, 38)
    }
    private val box = RectF()
    private var tip: Bitmap? = null
    private var tipKey: Any? = null
    private var side = 0f
    private var faint = false

    fun show(key: Any, pixels: () -> ByteArray, side: Float, color: Int, opacity: Float) {
        if (key != tipKey) {
            tipKey = key
            val alpha = pixels()
            val size = kotlin.math.sqrt(alpha.size.toFloat()).toInt()
            tip = Bitmap.createBitmap(IntArray(alpha.size) { Color.argb(alpha[it].toInt() and 0xFF, 255, 255, 255) }, size, size, Bitmap.Config.ARGB_8888)
        }
        this.side = side
        paint.colorFilter = PorterDuffColorFilter(color or (0xFF shl 24), PorterDuff.Mode.SRC_IN)
        paint.alpha = (opacity * 255f).roundToInt()
        // On the cream card, light or see-through paint needs an edge to be seen.
        faint = opacity < 0.25f || Color.luminance(color) > 0.6f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val picture = tip ?: return
        val half = min(side, width.toFloat()) / 2f
        box.set(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half)
        canvas.drawBitmap(picture, null, box, paint)
        if (faint) canvas.drawCircle(width / 2f, height / 2f, half, outline)
    }
}

/**
 * The tip, its value, and a button that puts a mark on the bar or takes it off. The button goes in
 * a window of its own, over the card's corner, so the pen paints through the rest.
 */
@SuppressLint("ViewConstructor")
class BrushCard(context: Context, toggle: () -> Unit) : FrameLayout(context) {
    val tip = TipView(context)
    val value: TextView = context.label("", 13f, COCOA)
    val mark: TextView = context.label("", 19f, COCOA).apply {
        gravity = Gravity.CENTER
        setOnClickListener { toggle() }
    }

    init {
        background = context.rounded(FOAM, 16)
        addView(tip, LayoutParams(context.dp(CARD_TIP), context.dp(CARD_TIP), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = context.dp(8) })
        addView(value, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = context.dp(12)
            bottomMargin = context.dp(9)
        })
    }
}

/** The size and opacity bars, one above the other. */
internal fun MainActivity.brushSliders(): View {
    val size = BrushSlider(this, change = {
        val share = it / SLIDER_MAX.toFloat()
        keepBrushSize(MIN_BRUSH + (MAX_BRUSH - MIN_BRUSH) * share * share)
    }, touched = { showBrushCard(true, it) }, reset = {
        keepBrushSize(canvas.brushKind.defaultSize)
        sizeBar?.value = sizeProgress()
    }).apply { contentDescription = tr("Brush size") }
    val opacity = BrushSlider(this, change = {
        canvas.brushOpacity = max(it, 10) / SLIDER_MAX.toFloat()
        toolFor(canvas.brushKind).opacity = canvas.brushOpacity
    }, touched = { showBrushCard(false, it) }, reset = {
        canvas.brushOpacity = 1f
        toolFor(canvas.brushKind).opacity = 1f
        opacityBar?.value = SLIDER_MAX
    }).apply { contentDescription = tr("Brush opacity") }
    sizeBar = size
    opacityBar = opacity
    return android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        addView(size)
        addView(opacity, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
    }
}

private fun MainActivity.keepBrushSize(diameter: Float) {
    canvas.brushDiameter = diameter
    toolFor(canvas.brushKind).diameter = diameter
}

private fun marksKey(size: Boolean, kind: BrushKind) = "${if (size) "sizeMarks" else "opacityMarks"}-${kind.id}"

/** Moves both handles to the brush in hand and shows its own marks. */
internal fun MainActivity.syncBrushSliders() {
    hideBrushCard.run()
    val kind = canvas.brushKind
    sizeBar?.value = sizeProgress()
    sizeBar?.marks = readMarks(preferences.getString(marksKey(true, kind), null))
    opacityBar?.value = (canvas.brushOpacity * SLIDER_MAX).roundToInt()
    opacityBar?.marks = readMarks(preferences.getString(marksKey(false, kind), null))
    // Opacity belongs to the layer on a 3D one: strokes in space are solid.
    opacityBar?.alpha = if (onSketch) 0.3f else 1f
    opacityBar?.isEnabled = !onSketch
}

internal fun MainActivity.toggleBrushMark() {
    val size = cardShowsSize
    val bar = (if (size) sizeBar else opacityBar) ?: return
    bar.marks = toggleMark(bar.marks, bar.value)
    preferences.edit().putString(marksKey(size, canvas.brushKind), bar.marks.joinToString(",")).apply()
    showBrushCard(size)
}

/** Shows what the brush looks like now, beside the handle and clear of a finger at [fingerX] on the bar. */
internal fun MainActivity.showBrushCard(size: Boolean, fingerX: Float = 0f) {
    val bar = (if (size) sizeBar else opacityBar) ?: return
    val diameter = canvas.brushDiameter * canvas.viewZoom
    if (size && (interfaceHidden || diameter > dp(CARD_TIP))) showSizeRing()
    if (interfaceHidden || !bar.isAttachedToWindow) return
    cardShowsSize = size
    val card = brushCard ?: BrushCard(this) { toggleBrushMark() }.also { brushCard = it }
    val kind = canvas.brushKind
    val shaped = canvas.shapeTips[kind.id] ?: kind.tip
    // A drawn shape leaves a margin in its picture; a brush without one is a plain round tip.
    val side = if (shaped == null) diameter / ROUND_TIP_SHARE else diameter
    card.tip.show(shaped ?: kind.id, { shaped ?: shapeTip("Round", 1f - kind.hardness) }, side, if (kind.isEraser) COCOA else canvas.brushColor, canvas.brushOpacity)
    card.value.text = if (size) "${canvas.brushDiameter.roundToInt()} px" else "${(canvas.brushOpacity * 100f).roundToInt()} %"
    val marked = markNear(bar.marks, bar.value.toFloat(), ON_MARK) != null
    card.mark.text = if (marked) "−" else "+"
    card.mark.contentDescription = if (marked) tr("Remove this mark") else tr("Mark this value on the bar")
    card.mark.visibility = if (marked || bar.marks.size < MAX_MARKS) View.VISIBLE else View.INVISIBLE

    val onScreen = IntArray(2).also(bar::getLocationOnScreen)
    val height = dp(CARD_HEIGHT)
    val x = onScreen[0] + max(bar.width.toFloat() + dp(CARD_GAP), if (fingerX > bar.width) fingerX + dp(FINE_DP) else 0f).roundToInt()
    val y = (onScreen[1] + bar.spotOf(bar.value) - height / 2f).roundToInt().coerceIn(dp(8), max(dp(8), canvas.height - height - dp(8)))
    val window = brushCardWindow
    if (window?.isShowing == true) {
        window.update(x, y, -1, -1)
        brushMarkWindow?.update(x + dp(CARD_WIDTH - MARK_WIDTH), y + height - dp(MARK_HEIGHT), -1, -1)
    } else {
        brushCardWindow = PopupWindow(card, dp(CARD_WIDTH), height).apply {
            isClippingEnabled = false
            isTouchable = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, x, y)
        }
        brushMarkWindow = PopupWindow(card.mark, dp(MARK_WIDTH), dp(MARK_HEIGHT)).apply {
            isClippingEnabled = false
            showAtLocation(canvas, Gravity.NO_GRAVITY, x + dp(CARD_WIDTH - MARK_WIDTH), y + height - dp(MARK_HEIGHT))
        }
    }
    handler.removeCallbacks(hideBrushCard)
    handler.postDelayed(hideBrushCard, CARD_MS)
}

// How much of its picture a drawn tip shape covers, as shapeTip() draws it.
private const val ROUND_TIP_SHARE = 0.84f
