package art.cappuccino.paint

import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// The quick menu and quick opacity. Part of MainActivity, which holds the state.

private const val QUICK_KEY = "quickMenu"
private const val QUICK_SIZE = 200
private const val QUICK_RING = 68

internal fun MainActivity.quickIcon(key: String) = when (key) {
    "undo" -> R.drawable.ic_undo
    "redo" -> R.drawable.ic_redo
    "brush" -> R.drawable.ic_brush
    "eraser" -> R.drawable.ic_eraser
    "layer" -> R.drawable.ic_add
    "merge" -> R.drawable.ic_merge
    "flip" -> R.drawable.ic_flip
    "fit" -> R.drawable.ic_fit
    "hide" -> R.drawable.ic_view
    "select" -> R.drawable.ic_select
    else -> R.drawable.ic_opacity
}

internal fun MainActivity.quickTitle(key: String) = tr(
    when (key) {
        "undo" -> "Undo"
        "redo" -> "Redo"
        "brush" -> "Brush"
        "eraser" -> "Eraser"
        "layer" -> "New layer"
        "merge" -> "Merge down"
        "flip" -> "Flip canvas"
        "fit" -> "Fit canvas"
        "hide" -> "Hide tools"
        "select" -> "Select layer"
        else -> "Layer opacity"
    },
)

internal fun MainActivity.runQuick(key: String) {
    val layer = activeLayer()
    when (key) {
        "undo" -> undoEdit()
        "redo" -> redoEdit()
        "brush" -> selectTool(lastBrush)
        "eraser" -> selectTool(lastEraser)
        "layer" -> addLayer()
        "merge" -> layer?.let(::mergeDown)
        "flip" -> canvas.flip()
        "fit" -> canvas.fitView()
        "hide" -> setFocusMode(true)
        "select" -> layer?.let(::selectWholeLayer)
        else -> layer?.let(::quickOpacity)
    }
}

/**
 * Six shortcuts in a ring around [x], [y] on the canvas. Tap one to use it; hold one to choose
 * what it does.
 */
internal fun MainActivity.showQuickMenu(x: Float, y: Float, choosing: Int = -1) {
    quickWindow?.dismiss()
    val slots = readQuickMenu(preferences.getString(QUICK_KEY, null)).toMutableList()
    val size = dp(QUICK_SIZE)
    val ring = FrameLayout(this)
    if (choosing >= 0) {
        // Choosing a shortcut for a slot: every shortcut, in a small grid where the ring was.
        val grid = tileGrid(
            QUICK_ACTIONS.map { key ->
                iconTile(quickIcon(key), quickTitle(key), key == slots[choosing]) {
                    slots[choosing] = key
                    preferences.edit().putString(QUICK_KEY, slots.joinToString(",")).apply()
                    showQuickMenu(x, y)
                }
            },
            columns = 4,
        ).apply {
            background = rounded(SURFACE, 16)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        ring.addView(grid, FrameLayout.LayoutParams(size + dp(60), -2, Gravity.CENTER))
    } else {
        ring.addView(
            View(this).apply { background = rounded(SURFACE, 10) },
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
        )
        slots.forEachIndexed { index, key ->
            val angle = -Math.PI / 2 + index * 2 * Math.PI / slots.size
            val radius = dp(QUICK_RING)
            val button = FrameLayout(this).apply {
                background = rounded(SURFACE, 26)
                elevation = dp(4).toFloat()
                contentDescription = quickTitle(key)
                addView(ImageView(context).apply { setImageResource(quickIcon(key)) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
                setOnClickListener {
                    quickWindow?.dismiss()
                    runQuick(key)
                }
                setOnLongClickListener {
                    showQuickMenu(x, y, index)
                    true
                }
            }
            ring.addView(
                button,
                FrameLayout.LayoutParams(dp(52), dp(52)).apply {
                    leftMargin = (size / 2 + radius * kotlin.math.cos(angle) - dp(26)).roundToInt()
                    topMargin = (size / 2 + radius * kotlin.math.sin(angle) - dp(26)).roundToInt()
                },
            )
        }
    }
    val width = if (choosing >= 0) size + dp(60) else size
    val window = PopupWindow(ring, width, if (choosing >= 0) ViewGroup.LayoutParams.WRAP_CONTENT else size, true).apply {
        isOutsideTouchable = true
        isClippingEnabled = true
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
    }
    val left = (x - width / 2f).roundToInt().coerceIn(0, max(0, canvas.width - width))
    val top = (y - size / 2f).roundToInt().coerceIn(0, max(0, canvas.height - size))
    window.showAtLocation(canvas, Gravity.NO_GRAVITY, left, top)
    ring.scaleX = 0.7f
    ring.scaleY = 0.7f
    ring.alpha = 0f
    ring.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start()
    quickWindow = window
}

/**
 * Changes a layer's opacity by sliding anywhere on the canvas, as a two-finger tap on its row
 * starts it. A tap ends it.
 */
internal fun MainActivity.quickOpacity(layer: LayerInfo) {
    closePanel()
    hideMoreBar()
    opacityWindow?.dismiss()
    val text = label("", 14f)
    fun show() {
        text.text = tr("%1 · %2%", layer.name, (layer.opacity * 100).roundToInt())
    }
    show()
    val pill = column().apply {
        background = rounded(SURFACE, 18)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        gravity = Gravity.CENTER_HORIZONTAL
        addView(text)
        addView(label(tr("Slide left or right. Tap to finish."), 11f, MUTED_TEXT))
    }
    val window = PopupWindow(pill, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        isTouchable = false
        showAtLocation(canvas, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(72))
    }
    opacityWindow = window
    var startX = 0f
    var startOpacity = layer.opacity
    var travelled = 0f
    canvas.guideTouch = { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startOpacity = layer.opacity
                travelled = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                travelled = max(travelled, abs(event.x - startX))
                val opacity = (startOpacity + (event.x - startX) / (canvas.width * 0.6f)).coerceIn(0f, 1f)
                editLayers(mergeKey = "opacity-${layer.id}", structural = false) { layer.opacity = opacity }
                show()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (travelled < dp(8)) {
                canvas.guideTouch = null
                opacityWindow?.dismiss()
                opacityWindow = null
            }
        }
        true
    }
}
