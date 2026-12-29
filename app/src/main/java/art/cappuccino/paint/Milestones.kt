package art.cappuccino.paint

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import java.io.File

/** A kept copy of an artwork. One with a [name] is a milestone, and is never cleared away on its own. */
class ArtworkVersion(val time: Long, val picture: File, val name: String)

/** The kept copies to clear away: all but the newest [most] of those without a name. */
fun versionsToDrop(times: List<Pair<Long, Boolean>>, most: Int): List<Long> =
    times.filter { (_, named) -> !named }.map { it.first }.sortedDescending().drop(most)

private const val LINE_DP = 2
private const val KNOB_DP = 18

/** Two pictures of one artwork on top of each other, with a line to drag between then and now. */
@SuppressLint("ViewConstructor")
class CompareView(context: Context, private val before: Bitmap, private val after: Bitmap) : View(context) {
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT_COLOR
        textSize = context.dp(13).toFloat()
    }
    private val place = RectF()

    /** Where the line stands, from 0 at the picture's left edge to 1 at its right. */
    var share = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        contentDescription = tr("Drag to compare then and now")
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width / after.width.toFloat(), height / after.height.toFloat())
        val wide = after.width * scale
        val tall = after.height * scale
        place.set((width - wide) / 2f, (height - tall) / 2f, (width + wide) / 2f, (height + tall) / 2f)
        val line = place.left + wide * share
        canvas.drawBitmap(after, null, place, picture)
        canvas.save()
        canvas.clipRect(place.left, place.top, line, place.bottom)
        canvas.drawBitmap(before, null, place, picture)
        canvas.restore()
        tag(canvas, tr("Then"), place.left, line, true)
        tag(canvas, tr("Now"), line, place.right, false)
        fill.color = ACCENT
        canvas.drawRect(line - context.dp(LINE_DP) / 2f, place.top, line + context.dp(LINE_DP) / 2f, place.bottom, fill)
        fill.color = Color.WHITE
        canvas.drawCircle(line, place.centerY(), context.dp(KNOB_DP).toFloat(), fill)
        fill.color = ACCENT
        canvas.drawCircle(line, place.centerY(), context.dp(KNOB_DP - 3).toFloat(), fill)
    }

    /** Names one side, unless the line has left it too little room. */
    private fun tag(canvas: Canvas, name: String, left: Float, right: Float, atLeft: Boolean) {
        val pad = context.dp(8).toFloat()
        val wide = text.measureText(name) + pad * 2
        if (right - left < wide + pad * 2) return
        val start = if (atLeft) left + pad else right - pad - wide
        val top = place.top + pad
        fill.color = SURFACE
        canvas.drawRoundRect(start, top, start + wide, top + pad * 3, pad, pad, fill)
        canvas.drawText(name, start + pad, top + pad * 1.5f - (text.ascent() + text.descent()) / 2f, text)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP && place.width() > 0f) share = (event.x - place.left) / place.width()
        return true
    }
}

/** Shows a kept version over the artwork as it is now, full screen, with [actions] along the top. */
fun Activity.compareSheet(title: String, before: Bitmap, after: Bitmap, actions: (Dialog) -> List<View>): Dialog {
    val dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen)
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(16))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label(title, 16f).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
                actions(dialog).forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }) }
                addView(
                    iconButton(R.drawable.ic_close, tr("Close")) { dialog.dismiss() },
                    LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6) },
                )
            },
        )
        addView(CompareView(context, before, after), LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
    }
    dialog.setContentView(body)
    dialog.window?.setBackgroundDrawable(ColorDrawable(BACKDROP))
    dialog.show()
    return dialog
}

private const val BACKDROP = 0xFF1E1C1B.toInt()
