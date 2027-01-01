package art.cappuccino.paint

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

const val SURFACE = 0xFF2C2C2A.toInt()
const val SURFACE_RAISED = 0xFF444441.toInt()
const val TEXT_COLOR = 0xFFF1EFE8.toInt()
const val MUTED_TEXT = 0xFFB4B2A9.toInt()
const val ACCENT = 0xFFD85A30.toInt()
/** What is chosen in a dark panel, with SURFACE on it. The accent is for the tool in hand and a panel's main action. */
const val SELECTED = 0xFFD9D6CC.toInt()
const val ESPRESSO = 0xFF2A1D16.toInt()
const val ROAST = 0xFF3A291F.toInt()
const val FOAM = 0xFFFBFAF6.toInt()
const val LATTE = 0xFFC9C6BB.toInt()
const val PAGE_CREAM = 0xFFF1EFE8.toInt()
const val OAT = 0xFFE3E0D6.toInt()
const val COCOA = 0xFF6B4226.toInt()

val SKETCHBOOK_COLORS = listOf(
    0xFFD85A30.toInt() to 0xFF993C1D.toInt(),
    0xFF1D9E75.toInt() to 0xFF0F6E56.toInt(),
    0xFF534AB7.toInt() to 0xFF3C3489.toInt(),
    0xFFBA7517.toInt() to 0xFF854F0B.toInt(),
    0xFFD4537E.toInt() to 0xFF993556.toInt(),
    0xFF378ADD.toInt() to 0xFF185FA5.toInt(),
)

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radiusDp).toFloat()
}

fun Context.label(content: String, size: Float = 14f, color: Int = TEXT_COLOR) =
    TextView(this).apply {
        text = content
        textSize = size
        setTextColor(color)
    }

/** Turns the words and icons in it dark, to read on [SELECTED]. */
fun <T : View> T.darkened(): T = apply {
    when (this) {
        is TextView -> setTextColor(SURFACE)
        is ImageView -> setColorFilter(SURFACE)
        is ViewGroup -> for (index in 0 until childCount) getChildAt(index).darkened()
    }
}

/** Sinks a little while it's held, so a tap feels answered. */
fun <T : View> T.pressable(): T = apply {
    fun to(scale: Float, time: Long) = ObjectAnimator.ofPropertyValuesHolder(
        this,
        PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
        PropertyValuesHolder.ofFloat(View.SCALE_Y, scale),
    ).setDuration(time)
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), to(0.95f, 70))
        addState(intArrayOf(), to(1f, 160))
    }
}

fun Context.chip(content: String, selected: Boolean = false, main: Boolean = false, onClick: () -> Unit) =
    label(content, color = if (selected) SURFACE else TEXT_COLOR).apply {
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = rounded(chipColor(selected, main), 20)
        pressable()
        setOnClickListener { onClick() }
    }

private fun chipColor(selected: Boolean, main: Boolean) = if (main) ACCENT else if (selected) SELECTED else SURFACE_RAISED

/** A small button for compact surfaces, such as the companion bubble. */
/** A chip for the cream home screen. */
fun Context.creamChip(content: String, selected: Boolean = false, onClick: () -> Unit) =
    chip(content, main = selected, onClick = onClick).apply {
        if (!selected) {
            background = rounded(OAT, 20)
            setTextColor(ESPRESSO)
        }
    }

fun Context.smallChip(content: String, selected: Boolean = false, main: Boolean = false, onClick: () -> Unit) =
    label(content, 12f, if (selected) SURFACE else TEXT_COLOR).apply {
        gravity = Gravity.CENTER
        minHeight = dp(28)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = rounded(chipColor(selected, main), 14)
        pressable()
        setOnClickListener { onClick() }
    }

/** One choice from a short list, in a single rounded track. */
fun Context.segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit) =
    LinearLayout(this).apply {
        background = rounded(SURFACE_RAISED, 10)
        setPadding(dp(2), dp(2), dp(2), dp(2))
        options.forEachIndexed { index, option ->
            addView(
                label(option, 11f, if (index == selected) SURFACE else TEXT_COLOR).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    minHeight = dp(30)
                    if (index == selected) background = rounded(SELECTED, 8)
                    setOnClickListener { onPick(index) }
                },
                // Many options share the row by the length of their names, so none is cut short.
                LinearLayout.LayoutParams(0, -2, if (options.size > EVEN_SEGMENTS) option.length + 2f else 1f),
            )
        }
    }

private const val EVEN_SEGMENTS = 5

/** A compact icon and caption for a grid of actions. */
fun Context.iconTile(icon: Int, title: String, selected: Boolean = false, onClick: () -> Unit) =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(2), dp(7), dp(2), dp(5))
        background = rounded(if (selected) SELECTED else SURFACE_RAISED, 10)
        contentDescription = title
        pressable()
        setOnClickListener { onClick() }
        explained(title)
        addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(
            label(title, 10f).apply {
                maxLines = 1
                gravity = Gravity.CENTER
                setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            },
            LinearLayout.LayoutParams(-1, dp(14)).apply { topMargin = dp(3) },
        )
        if (selected) darkened()
    }

fun Context.tileGrid(tiles: List<View>, columns: Int = 4) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    tiles.chunked(columns).forEachIndexed { rowIndex, row ->
        addView(
            LinearLayout(context).apply {
                row.forEachIndexed { index, tile ->
                    addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(4) })
                }
                repeat(columns - row.size) {
                    addView(View(context), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(4) })
                }
            },
            LinearLayout.LayoutParams(-1, -2).apply { if (rowIndex > 0) topMargin = dp(4) },
        )
    }
}

/** A list row with an icon, a title, and an optional line of detail. */
fun Context.actionRow(icon: Int, title: String, detail: String? = null, onClick: () -> Unit) =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(52)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = rounded(SURFACE_RAISED, 10)
        pressable()
        setOnClickListener { onClick() }
        addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 14f))
                detail?.let { addView(label(it, 12f, MUTED_TEXT)) }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
    }

/** A square card with an icon, a title, and a short explanation of the tool. */
fun Context.toolCard(icon: Int, title: String, detail: String, selected: Boolean, onClick: () -> Unit) =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = rounded(if (selected) SELECTED else SURFACE_RAISED, 12)
        pressable()
        setOnClickListener { onClick() }
        addView(ImageView(context).apply { setImageResource(icon) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(label(title, 13f), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        addView(label(detail, 11f, MUTED_TEXT))
        if (selected) darkened()
    }

/** A scroll area that stops growing at [maxHeight]. */
class BoundedScrollView(context: Context) : ScrollView(context) {
    var maxHeight = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limit = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.UNSPECIFIED -> maxHeight
            else -> minOf(maxHeight, MeasureSpec.getSize(heightMeasureSpec))
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}

fun Context.iconButton(icon: Int, description: String, onClick: (View) -> Unit) =
    ImageButton(this).apply {
        setImageResource(icon)
        contentDescription = description
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        pressable()
        setOnClickListener(onClick)
        explained(description)
    }

fun Context.pill(vertical: Boolean = false) = LinearLayout(this).apply {
    orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER
    background = rounded(SURFACE, 24)
    setPadding(dp(6), dp(2), dp(6), dp(2))
}

/** Paints a sample stroke with a rough match of the brush, without using the GL engine. */
class BrushPreview(
    context: Context,
    private val kind: BrushKind,
    private val color: Int,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val random = Random(kind.id.hashCode().toLong())
    private val tipBitmap = kind.tip?.let { tip ->
        val side = sqrt(tip.size.toFloat()).toInt()
        Bitmap.createBitmap(side, side, Bitmap.Config.ALPHA_8).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(tip))
        }
    }

    // The brush's paper, laid over the stroke; it shows less where the brush lets less grain through.
    private val grainBitmap = if (kind.surface.paper > 0) {
        val grain = NativeEngine.paperSwatch(kind.surface.paper, GRAIN_SIZE, kind.ownPaper)
        for (i in grain.indices) grain[i] = (255 - (255 - (grain[i].toInt() and 0xFF)) * kind.surface.depth * GRAIN_SHOWN).toInt().toByte()
        // In full color: an alpha-only bitmap draws as a stencil, which would keep the stroke whole.
        Bitmap.createBitmap(IntArray(grain.size) { (grain[it].toInt() and 0xFF) shl 24 }, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888)
    } else {
        null
    }
    private val grainPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }

    private companion object {
        const val GRAIN_SIZE = 128
        const val GRAIN_SHOWN = 0.85f
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = tr("%1 preview", tr(kind.label))
    }

    override fun onDraw(canvas: Canvas) {
        if (drawSketch(canvas)) return
        random.setSeed(kind.id.hashCode().toLong())
        val scattered = kind.scatter > 0f
        val maxRadius = height * if (scattered) 0.1f else 0.22f
        val softness = (1f - kind.hardness) * maxRadius
        paint.maskFilter = if (softness > 0.5f) BlurMaskFilter(softness, BlurMaskFilter.Blur.NORMAL) else null
        val steps = if (scattered) 36 else 90
        val spread = minOf(kind.scatter, 0.5f) * height
        for (step in 0..steps) {
            val t = step / steps.toFloat()
            val pressure = sin(t * PI.toFloat())
            val scale = kind.minScale + (1f - kind.minScale) * pressure
            val x = width * (0.1f + 0.8f * t) + spread * (random.nextFloat() - 0.5f)
            val y = height * (0.5f + 0.26f * sin(t * 2f * PI.toFloat())) +
                spread * (random.nextFloat() - 0.5f)
            val grainHole = kind.grain * 0.55f > random.nextFloat()
            if (grainHole) continue
            val flow = kind.flow * (1f - kind.pressureFlow * (1f - pressure))
            paint.color = color
            paint.alpha = (255 * minOf(1f, flow * 1.6f + 0.05f)).toInt()
            val radius = maxOf(1.5f, maxRadius * scale * (1f - kind.sizeJitter * 0.5f * random.nextFloat()))
            val stamp = tipBitmap
            if (stamp != null) {
                canvas.drawBitmap(stamp, null, RectF(x - radius, y - radius, x + radius, y + radius), paint)
            } else {
                canvas.drawCircle(x, y, radius, paint)
            }
        }
        grainBitmap?.let { canvas.drawBitmap(it, null, RectF(0f, 0f, width.toFloat(), width.toFloat()), grainPaint) }
    }

    /** The 3D pencils that aren't a trail of stamps: ink, ribbon, tube, and hatching, as in web/studio/brush.js. */
    private fun drawSketch(canvas: Canvas): Boolean {
        if (kind.sketch !in 1..4) return false
        val tall = height.toFloat()
        fun x(t: Float) = width * (0.1f + 0.8f * t)
        fun y(t: Float) = tall * (0.5f + 0.26f * sin(t * 2f * PI.toFloat()))
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        fun wave(half: Float, down: Float, tint: Int, cap: Paint.Cap = Paint.Cap.ROUND) {
            val path = android.graphics.Path()
            for (step in 0..48) {
                val t = step / 48f
                if (step == 0) path.moveTo(x(t), y(t) + down) else path.lineTo(x(t), y(t) + down)
            }
            line.color = tint
            line.strokeWidth = half * 2f
            line.strokeCap = cap
            canvas.drawPath(path, line)
        }
        when (kind.sketch) {
            1 -> wave(tall * 0.05f, 0f, color)
            2 -> wave(tall * 0.16f, 0f, color, Paint.Cap.BUTT)
            3 -> {
                wave(tall * 0.18f, 0f, color)
                wave(tall * 0.05f, tall * 0.11f, 0x47000000)
                wave(tall * 0.035f, -tall * 0.08f, 0x8CFFFFFF.toInt())
            }
            else -> {
                line.color = color
                line.strokeWidth = tall * 0.035f
                line.strokeCap = Paint.Cap.ROUND
                for (step in 0..26) {
                    val t = step / 26f
                    val reach = tall * (0.13f + 0.07f * sin(step * 2.4f))
                    canvas.drawLine(x(t) + reach * 0.35f, y(t) - reach, x(t) - reach * 0.35f, y(t) + reach, line)
                }
            }
        }
        return true
    }
}

fun SeekBar.onChange(change: (Int) -> Unit) {
    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
            if (fromUser) change(value)
        }
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    })
}

/** Lays out its children in rows, starting a new row when the next one doesn't fit. */
class FlowRow(context: Context, private val gap: Int) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        var x = 0
        var y = 0
        var rowHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + child.measuredWidth > width) {
                x = 0
                y += rowHeight + gap
                rowHeight = 0
            }
            x += child.measuredWidth + gap
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
        setMeasuredDimension(width, y + rowHeight)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        var x = 0
        var y = 0
        var rowHeight = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (x > 0 && x + child.measuredWidth > width) {
                x = 0
                y += rowHeight + gap
                rowHeight = 0
            }
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth + gap
            rowHeight = maxOf(rowHeight, child.measuredHeight)
        }
    }
}

/**
 * A rounded card with a small tail on one side, pointing at whoever is speaking. The tail sits in
 * the [tail] wide margin on that side, [tailY] from the top.
 */
class SpeechBubble(color: Int, private val radius: Float, private val tail: Float, private val tailLeft: Boolean, private val tailY: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val shape = Path()
    private val box = RectF()

    override fun draw(canvas: Canvas) {
        val area = bounds
        box.set(area.left + if (tailLeft) tail else 0f, area.top.toFloat(), area.right - if (tailLeft) 0f else tail, area.bottom.toFloat())
        val edge = if (tailLeft) box.left else box.right
        val tip = if (tailLeft) area.left.toFloat() else area.right.toFloat()
        val y = tailY.coerceIn(box.top + radius + tail, box.bottom - radius - tail)
        shape.reset()
        shape.addRoundRect(box, radius, radius, Path.Direction.CW)
        shape.moveTo(edge, y - tail)
        shape.quadTo(edge - (edge - tip) * 0.35f, y - tail * 0.2f, tip, y)
        shape.quadTo(edge - (edge - tip) * 0.35f, y + tail * 0.2f, edge, y + tail)
        shape.close()
        canvas.drawPath(shape, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(filter: ColorFilter?) {
        paint.colorFilter = filter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
