package art.cappuccino.paint

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

private const val PIN_DP = 13
private const val REACH_DP = 24

/** Something to fix, pinned to a spot on the canvas. It never becomes part of the artwork. */
data class Correction(val x: Float, val y: Float, val text: String, val done: Boolean = false)

fun correctionsToJson(corrections: List<Correction>): JSONArray = JSONArray().apply {
    corrections.forEach {
        put(JSONObject().put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("text", it.text).put("done", it.done))
    }
}

fun correctionsFromJson(items: JSONArray?): List<Correction> = items?.let {
    (0 until it.length()).map { index ->
        val item = it.getJSONObject(index)
        Correction(item.getDouble("x").toFloat(), item.getDouble("y").toFloat(), item.getString("text"), item.optBoolean("done"))
    }
}.orEmpty()

/** The pins of the corrections still to make, numbered as in the list. Touches go through to the canvas. */
@SuppressLint("ViewConstructor")
class CorrectionOverlay(context: Context, private val toScreen: (Float, Float) -> FloatArray) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = context.dp(13).toFloat()
        textAlign = Paint.Align.CENTER
    }
    var corrections: List<Correction> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val radius = context.dp(PIN_DP).toFloat()
        corrections.forEachIndexed { index, correction ->
            if (correction.done) return@forEachIndexed
            val (x, y) = toScreen(correction.x, correction.y)
            fill.color = Color.WHITE
            canvas.drawCircle(x, y, radius, fill)
            fill.color = ACCENT
            canvas.drawCircle(x, y, radius - context.dp(2), fill)
            canvas.drawText("${index + 1}", x, y - (number.ascent() + number.descent()) / 2f, number)
        }
    }

    /** The pin under a spot on screen, or -1. */
    fun pinAt(x: Float, y: Float): Int = corrections.indices.filter { !corrections[it].done }
        .minByOrNull { distance(it, x, y) }?.takeIf { distance(it, x, y) < context.dp(REACH_DP) } ?: -1

    private fun distance(index: Int, x: Float, y: Float): Float {
        val spot = toScreen(corrections[index].x, corrections[index].y)
        return hypot(spot[0] - x, spot[1] - y)
    }
}
