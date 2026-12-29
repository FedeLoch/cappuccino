package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot

/**
 * A layer's row and its gestures: slide it left for its quick actions, right to pick it, or hold
 * it and carry it to another place. Taps still reach the picture, the name, and the eye.
 */
@SuppressLint("ViewConstructor")
class LayerRowFrame(
    context: Context,
    private val content: View,
    private val actions: View,
    private val pickMark: View,
    /** Touches that start left of this belong to the drag handle. */
    private val handleWidth: Int,
) : FrameLayout(context) {
    private enum class Mode { NONE, SWIPE, HELD, CARRY, CLOSING }

    var gestures = true
    var canOpen = true
    var onTouch: () -> Unit = {}
    var onOpen: () -> Unit = {}
    var onPick: () -> Unit = {}
    var onHold: () -> Unit = {}
    var onCarryStart: (Float) -> Unit = {}
    var onCarry: (Float) -> Unit = {}
    var onCarryEnd: (Float, Boolean) -> Unit = { _, _ -> }

    private var mode = Mode.NONE
    private var tracking = false
    private var opened = false
    private var startX = 0f
    private var startY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val hold = Runnable {
        if (!tracking || mode != Mode.NONE) return@Runnable
        mode = Mode.HELD
        cancelContent()
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        content.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
    }

    init {
        // They stay out of sight until the row slides, so no corner of them shows around it.
        actions.visibility = INVISIBLE
        pickMark.visibility = INVISIBLE
        addView(actions)
        addView(pickMark)
        addView(content, LayoutParams(-1, -1))
    }

    fun close() {
        if (!opened) return
        opened = false
        slideTo(0f)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!gestures) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouch()
                startX = event.rawX
                startY = event.rawY
                mode = Mode.NONE
                tracking = event.x > handleWidth
                if (opened) {
                    if (event.x >= actions.left) {
                        tracking = false
                        return super.dispatchTouchEvent(event)
                    }
                    // A tap on the slid row only puts it back.
                    mode = Mode.CLOSING
                    close()
                    return true
                }
                if (tracking) postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                super.dispatchTouchEvent(event)
                return true
            }
            // Two fingers on a row change its opacity, which the row handles.
            MotionEvent.ACTION_POINTER_DOWN -> if (mode == Mode.NONE) stopTracking()
            MotionEvent.ACTION_MOVE -> if (move(event)) return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val done = mode
                stopTracking()
                mode = Mode.NONE
                if (finish(done, event)) return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun move(event: MotionEvent): Boolean {
        if (mode == Mode.CLOSING) return true
        if (!tracking) return false
        val dx = event.rawX - startX
        val dy = event.rawY - startY
        if (mode == Mode.NONE) {
            if (abs(dx) > slop && abs(dx) > abs(dy) * 1.5f) {
                removeCallbacks(hold)
                mode = Mode.SWIPE
                cancelContent()
                parent?.requestDisallowInterceptTouchEvent(true)
            } else {
                if (hypot(dx, dy) > slop) removeCallbacks(hold)
                return false
            }
        }
        if (mode == Mode.HELD && abs(dy) > slop) {
            mode = Mode.CARRY
            settleHold()
            onCarryStart(startY)
        }
        if (mode == Mode.CARRY) onCarry(event.rawY)
        if (mode == Mode.SWIPE) {
            val left = if (canOpen) -actions.width.toFloat() else 0f
            content.translationX = dx.coerceIn(left, pickMark.width.toFloat())
            actions.visibility = if (dx < 0 && canOpen) VISIBLE else INVISIBLE
            pickMark.visibility = if (dx > 0) VISIBLE else INVISIBLE
        }
        return true
    }

    private fun finish(done: Mode, event: MotionEvent): Boolean {
        val lifted = event.actionMasked == MotionEvent.ACTION_UP
        when (done) {
            Mode.NONE -> return false
            Mode.CLOSING -> Unit
            Mode.CARRY -> onCarryEnd(event.rawY, lifted)
            Mode.HELD -> {
                settleHold()
                if (lifted) onHold()
            }
            Mode.SWIPE -> {
                val shift = content.translationX
                opened = lifted && canOpen && shift < -actions.width / 2f
                slideTo(if (opened) -actions.width.toFloat() else 0f)
                if (opened) onOpen()
                if (lifted && shift > pickMark.width * 0.6f) onPick()
            }
        }
        return true
    }

    private fun stopTracking() {
        tracking = false
        removeCallbacks(hold)
    }

    private fun settleHold() = content.animate().scaleX(1f).scaleY(1f).setDuration(90).start()

    private fun slideTo(x: Float) {
        content.animate().translationX(x).setDuration(140).withEndAction {
            if (x == 0f) {
                actions.visibility = INVISIBLE
                pickMark.visibility = INVISIBLE
            }
        }.start()
    }

    private fun cancelContent() {
        val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onDetachedFromWindow() {
        stopTracking()
        super.onDetachedFromWindow()
    }
}
