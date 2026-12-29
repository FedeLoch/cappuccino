package art.cappuccino.paint

import android.annotation.SuppressLint
import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageView
import android.widget.PopupWindow
import java.nio.ByteBuffer
import kotlin.math.abs

private const val LONG_SIDE_DP = 168
private const val FRAME_DP = 4
private const val EDGE_DP = 12
private const val DRAWING_ALPHA = 0.35f

/** Shrinks RGBA pixels to [width] by [height], averaging each [factor] by [factor] block. */
fun averagedDown(pixels: ByteBuffer, width: Int, height: Int, factor: Int): ByteBuffer {
    val source = ByteArray(width * height * factor * factor * 4)
    pixels.rewind()
    pixels.get(source)
    val out = ByteArray(width * height * 4)
    val stride = width * factor * 4
    for (y in 0 until height) for (x in 0 until width) for (channel in 0 until 4) {
        var sum = 0
        for (row in 0 until factor) for (column in 0 until factor) {
            sum += source[(y * factor + row) * stride + (x * factor + column) * 4 + channel].toInt() and 0xFF
        }
        out[(y * width + x) * 4 + channel] = (sum / (factor * factor)).toByte()
    }
    return ByteBuffer.wrap(out)
}

/** The whole drawing at a small size, floating, however close the canvas is. A tap turns it gray. */
@SuppressLint("ClickableViewAccessibility")
class SmallView(
    private val activity: Activity,
    private val anchor: View,
    private val preferences: SharedPreferences,
    canvasWidth: Int,
    canvasHeight: Int,
) {
    val width: Int
    val height: Int
    private val bitmap: Bitmap
    private var x = preferences.getInt(X_KEY, Int.MAX_VALUE)
    private var y = preferences.getInt(Y_KEY, Int.MAX_VALUE)
    private val image = ImageView(activity)
    private val window: PopupWindow

    init {
        val long = activity.dp(LONG_SIDE_DP)
        val largest = maxOf(canvasWidth, canvasHeight)
        width = (long * canvasWidth / largest).coerceAtLeast(1)
        height = (long * canvasHeight / largest).coerceAtLeast(1)
        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val frame = activity.dp(FRAME_DP)
        image.background = activity.rounded(SURFACE, 10)
        image.setPadding(frame, frame, frame, frame)
        image.setImageBitmap(bitmap)
        window = PopupWindow(image, width + frame * 2, height + frame * 2).apply { isClippingEnabled = false }
        showGray()
        image.setOnTouchListener(Mover())
    }

    private fun showGray() {
        val gray = preferences.getBoolean(GRAY_KEY, false)
        image.colorFilter = if (gray) ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) else null
        image.contentDescription = if (gray) tr("Small view in gray. Tap for color.") else tr("Small view. Tap for gray.")
    }

    fun show() {
        keepOnScreen()
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
    }

    fun update(pixels: ByteBuffer) {
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        image.invalidate()
    }

    fun setDrawing(drawing: Boolean) = image.animate().alpha(if (drawing) DRAWING_ALPHA else 1f).setDuration(120).start()

    fun refit() {
        keepOnScreen()
        window.update(x, y, -1, -1)
    }

    fun dismiss() = window.dismiss()

    private fun keepOnScreen() {
        val edge = activity.dp(EDGE_DP)
        x = x.coerceIn(edge, maxOf(edge, anchor.width - window.width - edge))
        y = y.coerceIn(edge, maxOf(edge, anchor.height - window.height - edge))
    }

    private inner class Mover : View.OnTouchListener {
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = x
                    startY = y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) moved = true
                    if (moved) {
                        x = startX + (event.rawX - downX).toInt()
                        y = startY + (event.rawY - downY).toInt()
                        refit()
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) {
                    preferences.edit().putInt(X_KEY, x).putInt(Y_KEY, y).apply()
                } else {
                    preferences.edit().putBoolean(GRAY_KEY, !preferences.getBoolean(GRAY_KEY, false)).apply()
                    showGray()
                    view.performClick()
                }
            }
            return true
        }
    }

    companion object {
        const val SHOWN_KEY = "smallView"
        const val OVERSAMPLE = 3
        private const val X_KEY = "smallViewX"
        private const val Y_KEY = "smallViewY"
        private const val GRAY_KEY = "smallViewGray"
    }
}
