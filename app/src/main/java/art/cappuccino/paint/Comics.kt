package art.cappuccino.paint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

// Speech balloons behind lettering, and pages of comic panels. The web's comics.js draws the same.

val BALLOONS = listOf("None", "Speech", "Thought", "Shout", "Caption")
const val THOUGHT_BALLOON = 2
const val SHOUT_BALLOON = 3
const val CAPTION_BALLOON = 4

/** Where a tail can point, as shown and as the way across and down. */
val BALLOON_TAILS = listOf("None", "↙", "↘", "↖", "↗")
private val TAIL_WAYS = listOf(0 to 0, -1 to 1, 1 to 1, -1 to -1, 1 to -1)

/** The line around a balloon, as a share of the text size. */
const val BALLOON_LINE = 0.07f
private const val AROUND = 180
private const val ROUNDNESS = 2.5f
private const val PUFFS = 11
private const val SPIKES = 14
private val SPIKE_LENGTHS = floatArrayOf(1f, 0.6f, 0.85f, 0.5f, 1f, 0.7f, 0.9f)

/**
 * The outlines of a balloon around a block of text, as x and y pairs from the text's middle: the body
 * with its tail, then the bubbles that trail off a thought. [size] is the text size.
 */
fun balloonOutlines(kind: Int, tail: Int, textWidth: Float, textHeight: Float, size: Float): List<FloatArray> {
    if (kind == CAPTION_BALLOON) {
        val x = textWidth / 2 + size * 0.35f
        val y = textHeight / 2 + size * 0.2f
        return listOf(floatArrayOf(-x, -y, x, -y, x, y, -x, y))
    }
    // Wide enough for the corners of the text to fit inside the round body.
    val snug = 0.5f.pow(1f / ROUNDNESS)
    val halfWidth = textWidth / 2 / snug + size * 0.45f
    val halfHeight = textHeight / 2 / snug + size * 0.45f
    fun rim(angle: Float, out: Float): FloatArray {
        val x = cos(angle)
        val y = sin(angle)
        return floatArrayOf(
            sign(x) * abs(x).pow(2f / ROUNDNESS) * halfWidth + x * out,
            sign(y) * abs(y).pow(2f / ROUNDNESS) * halfHeight + y * out,
        )
    }
    val (across, down) = TAIL_WAYS[tail.coerceIn(0, TAIL_WAYS.lastIndex)]
    val points = ArrayList<Float>()
    fun add(point: FloatArray) = point.forEach(points::add)
    if (kind == SHOUT_BALLOON) {
        for (i in 0 until SPIKES) {
            val angle = 2 * PI.toFloat() * i / SPIKES
            add(rim(angle, size * 0.05f))
            add(rim(angle + PI.toFloat() / SPIKES, size * SPIKE_LENGTHS[i % SPIKE_LENGTHS.size]))
        }
    } else {
        for (i in 0 until AROUND) {
            val angle = 2 * PI.toFloat() * i / AROUND
            add(rim(angle, if (kind == THOUGHT_BALLOON) size * 0.4f * abs(sin(angle * PUFFS / 2)) else 0f))
        }
    }
    if (down == 0) return listOf(points.toFloatArray())
    // Tails leave from under the text, a little to their side.
    val toward = down * PI.toFloat() / 2 - across * down * 0.42f
    val root = rim(toward, 0f)
    if (kind == THOUGHT_BALLOON) {
        val bubbles = listOf(0.75f to 0.3f, 1.35f to 0.2f, 1.8f to 0.12f).map { (away, radius) ->
            val x = root[0] + across * size * away * 0.75f
            val y = root[1] + down * size * (away + 0.1f)
            FloatArray(48) { val angle = 2 * PI.toFloat() * (it / 2) / 24; if (it % 2 == 0) x + cos(angle) * radius * size else y + sin(angle) * radius * size }
        }
        return listOf(points.toFloatArray()) + bubbles
    }
    val tip = floatArrayOf(root[0] + across * size * 0.95f, root[1] + down * size * 1.5f)
    // Both sides start inside the body, so the tail joins it with no line across.
    val spread = size * 0.42f
    val inside = root[1] - down * size * 0.5f
    val near = root[0] + across * spread
    val far = root[0] - across * spread
    val tailPoints = ArrayList<Float>()
    fun curve(from: Float, bend: Float, back: Boolean) {
        for (i in 0..12) {
            val t = if (back) 1 - i / 12f else i / 12f
            val u = 1 - t
            tailPoints += u * u * from + 2 * u * t * bend + t * t * tip[0]
            tailPoints += u * u * inside + 2 * u * t * (root[1] + down * size * 0.55f) + t * t * tip[1]
        }
    }
    val straight = kind == SHOUT_BALLOON
    curve(far, if (straight) (far + tip[0]) / 2 else far + across * size * 0.08f, back = false)
    curve(near, if (straight) (near + tip[0]) / 2 else near, back = true)
    return listOf(points.toFloatArray(), tailPoints.toFloatArray())
}

/** How far the middle of the whole balloon sits from the middle of its text, before it's turned. */
fun balloonShift(outlines: List<FloatArray>): FloatArray {
    val xs = outlines.flatMap { it.filterIndexed { i, _ -> i % 2 == 0 } }
    val ys = outlines.flatMap { it.filterIndexed { i, _ -> i % 2 == 1 } }
    return floatArrayOf((xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2)
}

/** Paints a balloon around the middle of its text: paper inside, and a line in the text's color. */
fun drawBalloon(canvas: Canvas, outlines: List<FloatArray>, size: Float, color: Int) {
    val shape = Path()
    outlines.forEach { points ->
        val part = Path().apply {
            moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
            close()
        }
        shape.op(part, Path.Op.UNION)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = size * BALLOON_LINE * 2
        this.color = color
    }
    // The line sits outside the shape, and the paper covers its inner half.
    canvas.drawPath(shape, paint)
    paint.style = Paint.Style.FILL
    paint.color = if (Color.luminance(color) > 0.5f) Color.BLACK else Color.WHITE
    canvas.drawPath(shape, paint)
}

/** Pages to choose from: how tall each row is, and how wide each panel in it. */
val COMIC_PAGES = listOf(
    listOf(1f to listOf(1f), 1f to listOf(1f)),
    listOf(1f to listOf(1f), 1f to listOf(1f), 1f to listOf(1f)),
    listOf(1f to listOf(1f, 1f), 1f to listOf(1f, 1f)),
    listOf(1f to listOf(1f, 1f), 1f to listOf(1f, 1f), 1f to listOf(1f, 1f)),
    listOf(1.5f to listOf(1f), 1f to listOf(1f, 1f)),
    listOf(1f to listOf(3f, 2f), 1f to listOf(2f, 3f)),
    listOf(1f to listOf(1f, 1f), 1.3f to listOf(1f), 1f to listOf(1f, 1f)),
    listOf(1f to listOf(1f, 1f, 1f), 1.6f to listOf(1f), 1f to listOf(3f, 2f)),
)

private const val PAGE_MARGIN = 0.045f
private const val GUTTER = 0.018f

/** The panels of a page as left, top, right, and bottom. Rows stand further apart, so they read across. */
fun comicPanels(page: List<Pair<Float, List<Float>>>, width: Int, height: Int): List<FloatArray> {
    val short = min(width, height)
    val margin = short * PAGE_MARGIN
    val gutter = short * GUTTER
    val rowGutter = gutter * 1.6f
    val tall = height - margin * 2 - rowGutter * (page.size - 1)
    var top = margin
    return page.flatMap { (share, panels) ->
        val bottom = top + tall * share / page.sumOf { it.first.toDouble() }.toFloat()
        val wide = width - margin * 2 - gutter * (panels.size - 1)
        var left = margin
        val row = panels.map { panel ->
            val right = left + wide * panel / panels.sum()
            floatArrayOf(left, top, right, bottom).also { left = right + gutter }
        }
        top = bottom + rowGutter
        row
    }
}

/** White paper around clear panels, so whatever is drawn under it stays inside them. */
fun drawComicPage(page: List<Pair<Float, List<Float>>>, width: Int, height: Int): Bitmap {
    val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    canvas.drawColor(Color.WHITE)
    val clear = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (min(width, height) * 0.0045f).coerceAtLeast(1.5f)
        color = INK
    }
    comicPanels(page, width, height).forEach {
        canvas.drawRect(it[0], it[1], it[2], it[3], clear)
        canvas.drawRect(it[0], it[1], it[2], it[3], line)
    }
    return image
}

private val INK = 0xFF1E1C1B.toInt()

/** A small picture of a page to pick it from: its panels as solid blocks. */
fun comicPagePicture(context: Context, page: List<Pair<Float, List<Float>>>, width: Int, height: Int): Bitmap {
    val scale = context.dp(72).toFloat() / maxOf(width, height)
    val image = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(8), (height * scale).toInt().coerceAtLeast(8), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    val block = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR }
    val inset = context.dp(1) / 2f
    comicPanels(page, image.width, image.height).forEach {
        canvas.drawRect(it[0] + inset, it[1] + inset, it[2] - inset, it[3] - inset, block)
    }
    return image
}
