package art.cappuccino.paint

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.drawable.LayerDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

private const val MIN_WIDTH_DP = 96
private const val MAX_TOOL_DP = 36
private const val MIN_TOOL_DP = 22
private const val MAX_ZOOM = 12f
private const val VISIBLE_EDGE_DP = 56
private const val DRAWING_ALPHA = 0.35f

interface ReferenceHost {
    fun onReferenceChanged()
    fun onReferenceClosed(reference: ReferenceWindow)
    fun onReferencePick(color: Int, screenX: Float, screenY: Float)
    fun onReferencePickEnd()
    fun onReferencePalette(reference: ReferenceWindow)
    fun onReferenceToLayer(reference: ReferenceWindow)
}

/** A floating image that can be moved, resized, zoomed, and checked while drawing. */
@SuppressLint("ClickableViewAccessibility")
class ReferenceWindow(
    private val activity: Activity,
    private val anchor: View,
    val state: ReferenceState,
    val bitmap: Bitmap,
    private val host: ReferenceHost,
) {
    private val imageRatio = bitmap.height / bitmap.width.toFloat()
    // Follows the image's quarter turns, so a reference on its side gets a window on its side.
    private var ratio = if (referenceSideways(state.rotation)) 1f / imageRatio else imageRatio
    private val toolButtons = ArrayList<ImageButton>()
    private val image = ReferenceImage()
    private val bar: View = createBar()
    private val root = FrameLayout(activity).apply {
        background = activity.rounded(SURFACE, 12)
        clipToOutline = true
        foreground = createFrame()
        addView(image)
        addView(createResizeHandle(), FrameLayout.LayoutParams(activity.dp(36), activity.dp(36), Gravity.BOTTOM or Gravity.END))
        addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
    }
    private val window: PopupWindow = PopupWindow(root, state.width, windowHeight()).apply {
        isClippingEnabled = false
        isTouchable = !state.pinned
    }

    init {
        fitToolbar()
        bar.visibility = View.GONE
        root.alpha = state.opacity
    }

    /** A cream frame with a thin dark edge, so it shows on both light and dark artwork. */
    private fun createFrame(): LayerDrawable {
        val outer = activity.rounded(Color.TRANSPARENT, 12).apply { setStroke(activity.dp(1), SURFACE) }
        val inner = activity.rounded(Color.TRANSPARENT, 11).apply { setStroke(activity.dp(2), FOAM) }
        val inset = activity.dp(1)
        return LayerDrawable(arrayOf(outer, inner)).apply { setLayerInset(1, inset, inset, inset, inset) }
    }

    private fun windowHeight(): Int = (state.width * ratio).toInt()

    fun show() {
        clampToScreen()
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, state.x, state.y)
    }

    fun dismiss() = window.dismiss()

    fun setDrawing(drawing: Boolean) {
        val alpha = if (drawing && !state.pinned) minOf(DRAWING_ALPHA, state.opacity) else state.opacity
        root.animate().alpha(alpha).setDuration(120).start()
    }

    fun refit() {
        clampToScreen()
        applyBounds()
    }

    private fun clampToScreen() {
        val edge = activity.dp(VISIBLE_EDGE_DP)
        state.x = clampReferencePosition(state.x, state.width, anchor.width, edge)
        state.y = clampReferencePosition(state.y, windowHeight(), anchor.height, edge)
    }

    private fun applyBounds() {
        window.update(state.x, state.y, state.width, windowHeight(), true)
        fitToolbar()
    }

    /** Keeps all the tools in one row by shrinking them as the window gets smaller. */
    private fun fitToolbar() {
        val available = state.width - activity.dp(10)
        val size = (available / toolButtons.size)
            .coerceIn(activity.dp(MIN_TOOL_DP), activity.dp(MAX_TOOL_DP))
        val padding = size / 5
        toolButtons.forEach { button ->
            button.setPadding(padding, padding, padding, padding)
            button.layoutParams = button.layoutParams.apply {
                width = size
                height = size
            }
        }
    }

    private fun createResizeHandle(): View = TextView(activity).apply {
        text = "◢"
        textSize = 16f
        gravity = Gravity.BOTTOM or Gravity.END
        setPadding(0, 0, activity.dp(5), activity.dp(1))
        setTextColor(FOAM)
        setShadowLayer(3f, 0f, 0f, SURFACE)
        contentDescription = tr("Resize reference")
        var startX = 0f
        var startWidth = 0
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startWidth = state.width
                }
                MotionEvent.ACTION_MOVE -> {
                    state.width = (startWidth + event.rawX - startX).toInt()
                        .coerceIn(activity.dp(MIN_WIDTH_DP), anchor.width)
                    applyBounds()
                    image.limitPan()
                }
                MotionEvent.ACTION_UP -> host.onReferenceChanged()
            }
            true
        }
    }

    private fun createBar(): View {
        fun toggle(button: ImageView, on: Boolean) {
            button.background = if (on) activity.rounded(SELECTED, 8) else null
            if (on) button.setColorFilter(SURFACE) else button.clearColorFilter()
        }
        lateinit var grayButton: ImageView
        lateinit var flipButton: ImageView
        val actions = listOf<Triple<Int, String, () -> Unit>>(
            Triple(R.drawable.ic_invert, tr("Grayscale")) {
                state.grayscale = !state.grayscale
                toggle(grayButton, state.grayscale)
                image.invalidate()
                host.onReferenceChanged()
            },
            Triple(R.drawable.ic_flip, tr("Flip")) {
                state.flipped = !state.flipped
                toggle(flipButton, state.flipped)
                image.invalidate()
                host.onReferenceChanged()
            },
            Triple(R.drawable.ic_rotate, tr("Rotate")) { rotateQuarter() },
            Triple(R.drawable.ic_fit, tr("Fit")) { fit() },
            Triple(R.drawable.ic_pin, tr("Pin for tracing")) { pin() },
            Triple(R.drawable.ic_palette, tr("Save its palette")) { host.onReferencePalette(this) },
            Triple(R.drawable.ic_layersfile, tr("Add as layer")) { host.onReferenceToLayer(this) },
            Triple(R.drawable.ic_close, tr("Close")) { host.onReferenceClosed(this) },
        )
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            actions.forEach { (icon, name, action) ->
                val button = activity.iconButton(icon, name) { action() }.apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    tooltipText = name
                }
                toolButtons += button
                if (icon == R.drawable.ic_invert) grayButton = button
                if (icon == R.drawable.ic_flip) flipButton = button
                addView(button, LinearLayout.LayoutParams(activity.dp(MAX_TOOL_DP), activity.dp(MAX_TOOL_DP)))
            }
        }
        toggle(grayButton, state.grayscale)
        toggle(flipButton, state.flipped)
        val opacity = SeekBar(activity).apply {
            max = 100
            min = 15
            progress = (state.opacity * 100).roundToInt()
            contentDescription = tr("Reference opacity")
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(SELECTED)
            onChange {
                state.opacity = it / 100f
                root.alpha = state.opacity
                host.onReferenceChanged()
            }
        }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SURFACE)
            setPadding(activity.dp(4), activity.dp(2), activity.dp(4), activity.dp(2))
            isClickable = true
            addView(
                HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                },
            )
            addView(opacity, LinearLayout.LayoutParams(-1, activity.dp(22)))
        }
    }

    /** Shows the whole image again in the window's current size. */
    private fun fit() {
        state.zoom = 1f
        state.panX = 0f
        state.panY = 0f
        image.invalidate()
        host.onReferenceChanged()
    }

    private fun rotateQuarter() {
        state.rotation = snapReferenceRotation(Math.round(state.rotation / 90f) * 90f + 90f)
        val sideways = referenceSideways(state.rotation)
        ratio = if (sideways) 1f / imageRatio else imageRatio
        state.panX = 0f
        state.panY = 0f
        refit()
        image.limitPan()
        host.onReferenceChanged()
    }

    private fun pin() {
        state.pinned = true
        bar.visibility = View.GONE
        window.isTouchable = false
        applyBounds()
        host.onReferenceChanged()
        activity.say(tr("Pinned. You can draw over it. Tap it in References to close it."), long = true)
    }

    private inner class ReferenceImage : View(activity) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val gray = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        private val drawMatrix = Matrix()
        private val inverse = Matrix()
        private var lastX = 0f
        private var lastY = 0f
        private var lastAngle = 0f
        private var twisting = false

        private val scale = ScaleGestureDetector(
            activity,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    state.zoom = (state.zoom * detector.scaleFactor).coerceIn(1f, MAX_ZOOM)
                    limitPan()
                    return true
                }
            },
        )
        private var picking = false
        private val press = GestureDetector(
            activity,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(event: MotionEvent): Boolean {
                    fit()
                    return true
                }

                override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                    bar.visibility = if (bar.visibility == VISIBLE) GONE else VISIBLE
                    return true
                }

                override fun onLongPress(event: MotionEvent) {
                    if (scale.isInProgress) return
                    picking = true
                    host.onReferencePick(pickColor(event.x, event.y), event.rawX, event.rawY)
                }
            },
        )

        init {
            contentDescription = tr("Floating reference")
        }

        fun limitPan() {
            state.panX = clampReferencePan(state.panX, state.zoom, width)
            state.panY = clampReferencePan(state.panY, state.zoom, height)
            invalidate()
        }

        private fun updateMatrix() {
            // Fits the turned image inside the window, then zooms and pans from there.
            val radians = Math.toRadians(state.rotation.toDouble())
            val cos = kotlin.math.abs(kotlin.math.cos(radians)).toFloat()
            val sin = kotlin.math.abs(kotlin.math.sin(radians)).toFloat()
            val turnedWidth = bitmap.width * cos + bitmap.height * sin
            val turnedHeight = bitmap.width * sin + bitmap.height * cos
            val base = minOf(width / turnedWidth, height / turnedHeight) * state.zoom
            drawMatrix.setTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
            drawMatrix.postScale(base, base)
            drawMatrix.postRotate(state.rotation)
            if (state.flipped) drawMatrix.postScale(-1f, 1f)
            drawMatrix.postTranslate(width / 2f + state.panX, height / 2f + state.panY)
        }

        private fun pickColor(x: Float, y: Float): Int {
            updateMatrix()
            drawMatrix.invert(inverse)
            val point = floatArrayOf(x, y).also(inverse::mapPoints)
            val pixelX = point[0].toInt().coerceIn(0, bitmap.width - 1)
            val pixelY = point[1].toInt().coerceIn(0, bitmap.height - 1)
            return bitmap.getPixel(pixelX, pixelY) or Color.BLACK
        }

        private fun angle(event: MotionEvent): Float = Math.toDegrees(
            kotlin.math.atan2(
                (event.getY(1) - event.getY(0)).toDouble(),
                (event.getX(1) - event.getX(0)).toDouble(),
            ),
        ).toFloat()

        override fun onDraw(canvas: Canvas) {
            updateMatrix()
            paint.colorFilter = if (state.grayscale) gray else null
            canvas.drawBitmap(bitmap, drawMatrix, paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            scale.onTouchEvent(event)
            press.onTouchEvent(event)
            if (picking) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE ->
                        host.onReferencePick(pickColor(event.x, event.y), event.rawX, event.rawY)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        picking = false
                        host.onReferencePickEnd()
                    }
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                    lastAngle = angle(event)
                    twisting = true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    if (twisting && event.pointerCount == 2) {
                        twisting = false
                        state.rotation = snapReferenceRotation(state.rotation)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_MOVE -> if (event.pointerCount >= 2 && twisting) {
                    // Two fingers turn the image, while the pinch between them zooms it.
                    val now = angle(event)
                    var turn = now - lastAngle
                    if (turn > 180f) turn -= 360f
                    if (turn < -180f) turn += 360f
                    lastAngle = now
                    state.rotation = ((state.rotation + turn) % 360f + 360f) % 360f
                    invalidate()
                } else if (event.pointerCount == 1 && !scale.isInProgress) {
                    val dx = event.rawX - lastX
                    val dy = event.rawY - lastY
                    lastX = event.rawX
                    lastY = event.rawY
                    if (state.zoom > 1.01f) {
                        state.panX += dx
                        state.panY += dy
                        limitPan()
                    } else {
                        state.x += dx.toInt()
                        state.y += dy.toInt()
                        clampToScreen()
                        window.update(state.x, state.y, -1, -1)
                    }
                }
                MotionEvent.ACTION_UP -> host.onReferenceChanged()
            }
            return true
        }
    }
}
