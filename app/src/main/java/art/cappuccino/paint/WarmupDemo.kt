package art.cappuccino.paint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Each lesson shows its exercise being solved. A demo is plain data, strokes and flat shapes in the
// order you'd draw them, so the same list plays in the lesson and proves the scoring in tests.
// The web version mirrors this file.

/** A stroke of [width], as a share of the page, or a filled shape when [width] is 0. */
internal class DemoMark(val points: List<Spot>, val color: Int, val width: Float = 0f, val alpha: Float = 1f)

internal const val DEMO_INK = 0xFF2A1D16.toInt()
private const val DEMO_SHADE = 0xFF8A7668.toInt()
private const val DEMO_ACCENT = 0xFFD85A30.toInt()
private const val DEMO_LINE = 0.009f

private fun ink(points: List<Spot>, width: Float = DEMO_LINE, color: Int = DEMO_INK) = DemoMark(points, color, width)

private fun straight(from: Spot, to: Spot, samples: Int = 16) =
    List(samples + 1) { Spot(from.x + (to.x - from.x) * it / samples, from.y + (to.y - from.y) * it / samples) }

private fun oval(cx: Float, cy: Float, rx: Float, ry: Float = rx, samples: Int = 40) = List(samples + 1) { index ->
    val angle = index * 2f * PI.toFloat() / samples
    Spot(cx + rx * cos(angle), cy + ry * sin(angle))
}

private fun rectangle(box: FloatArray) = listOf(Spot(box[0], box[1]), Spot(box[2], box[1]), Spot(box[2], box[3]), Spot(box[0], box[3]))

private fun spots(points: FloatArray) = List(points.size / 2) { Spot(points[it * 2], points[it * 2 + 1]) }

private fun gray(value: Float): Int = (value.coerceIn(0f, 1f) * 255).toInt().let { (0xFF shl 24) or (it shl 16) or (it shl 8) or it }

private fun blend(from: Int, to: Int, t: Float): Int {
    fun channel(shift: Int) = (((from shr shift) and 0xFF) * (1 - t) + ((to shr shift) and 0xFF) * t).toInt()
    return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/** Parallel lines at 45 degrees across [bounds], kept where [inside] is true. */
private fun hatch(bounds: FloatArray, gap: Float, inside: (Float, Float) -> Boolean): List<List<Spot>> {
    val lines = ArrayList<List<Spot>>()
    val step = 0.004f
    var offset = bounds[0] + bounds[1] + gap / 2f
    while (offset < bounds[2] + bounds[3]) {
        var from: Spot? = null
        var last: Spot? = null
        var x = max(bounds[0], offset - bounds[3])
        while (x <= min(bounds[2], offset - bounds[1])) {
            val y = offset - x
            if (inside(x, y)) {
                if (from == null) from = Spot(x, y)
                last = Spot(x, y)
            } else if (from != null) {
                break
            }
            x += step
        }
        if (from != null && last != null && last.x - from.x > step * 3) lines += straight(from, last, 8)
        offset += gap * 1.414f
    }
    return lines
}

/** A ball lit from [sun]: rings from the shadow edge in to the highlight, colored by [tone] from 0 to 1. */
private fun ball(cx: Float, cy: Float, r: Float, sun: SunSpot, tone: (Float) -> Int): List<DemoMark> = List(22) { index ->
    val t = index / 21f
    val shift = r * 0.52f * t
    DemoMark(oval(cx + sun.x * shift, cy + sun.y * shift, r * (1f - t * 0.94f)), tone(t))
}

private fun castShadow(form: LightForm): DemoMark {
    val floor = form.planes.maxOf { it.bounds[3] }
    return DemoMark(oval(form.center.x - form.sun.x * form.radius * 0.9f, floor + 0.012f, form.radius * 1.25f, form.radius * 0.2f + 0.02f), gray(0.42f))
}

private fun litForm(form: LightForm): List<DemoMark> {
    fun value(plane: Plane) = gray(0.52f + 0.36f * (plane.normalX * form.sun.x + plane.normalY * form.sun.y))
    if (form.name == "cube") {
        val (cx, cy) = form.center
        return listOf(castShadow(form)) + cubeFaces(cx, cy, form.radius).mapIndexed { index, face -> DemoMark(spots(face), value(form.planes[index])) }
    }
    if (form.name == "cylinder") {
        val (cx) = form.center
        val r = form.radius
        val top = form.planes[0].bounds
        val lid = (top[1] + top[3]) / 2f
        val tilt = (top[3] - top[1]) / 2f
        val base = form.planes[1].bounds[3] - tilt
        val strips = 18
        return listOf(castShadow(form)) + List(strips) { index ->
            val a = PI.toFloat() * index / strips
            val b = PI.toFloat() * (index + 1) / strips
            val facing = -cos((a + b) / 2f) * form.sun.x
            DemoMark(
                listOf(
                    Spot(cx - r * cos(a), lid), Spot(cx - r * cos(b), lid),
                    Spot(cx - r * cos(b), base + tilt * sin(b)), Spot(cx - r * cos(a), base + tilt * sin(a)),
                ),
                gray(0.5f + 0.32f * facing),
            )
        } + DemoMark(oval(cx, lid, r, tilt), value(form.planes[0]))
    }
    return listOf(castShadow(form)) + ball(form.center.x, form.center.y, form.radius, form.sun) { gray(0.2f + 0.75f * it) }
}

/** The little landscape, painted from back to front with the colors given. */
private fun landscape(layout: WarmupLayout, sky: Int, moon: Int, far: Int, near: Int, dark: Int, light: Int): List<DemoMark> {
    fun ridge(points: FloatArray): List<Spot> {
        val knots = spots(points)
        return listOf(Spot(0f, knots[0].y)) + knots.zipWithNext { a, b -> Spot((a.x + b.x) / 2f, (a.y + b.y) / 2f) } + knots.last() + Spot(1f, knots.last().y) + Spot(1f, 1f) + Spot(0f, 1f)
    }
    val left = layout.houseX
    val right = left + layout.houseWide
    val top = layout.houseTop
    val bottom = top + layout.houseWide * 0.75f
    val middle = (left + right) / 2f
    return listOf(
        DemoMark(rectangle(floatArrayOf(0f, 0f, 1f, 1f)), sky),
        DemoMark(oval(layout.moon.x, layout.moon.y, 0.045f), moon),
        DemoMark(ridge(layout.farHills), far),
        DemoMark(ridge(layout.nearHills), near),
        DemoMark(listOf(Spot(middle - 0.07f, 1f), Spot(middle, 1f), Spot(middle + 0.015f, bottom), Spot(middle - 0.015f, bottom)), light),
        DemoMark(rectangle(floatArrayOf(left, top, right, bottom)), light),
        DemoMark(listOf(Spot(left - 0.02f, top), Spot(middle, top - layout.houseWide * 0.5f), Spot(right + 0.02f, top)), dark),
        DemoMark(rectangle(floatArrayOf(middle - 0.015f, bottom - 0.08f, middle + 0.015f, bottom)), dark),
        DemoMark(rectangle(floatArrayOf(right - 0.05f, top + 0.03f, right - 0.015f, top + 0.065f)), dark),
    ) + layout.trees.flatMap { tree ->
        listOf(
            ink(straight(Spot(tree.x, tree.y - 0.03f), tree), 0.012f, dark),
            DemoMark(listOf(Spot(tree.x, tree.y - 0.2f), Spot(tree.x + 0.05f, tree.y - 0.03f), Spot(tree.x - 0.05f, tree.y - 0.03f)), dark),
        )
    }
}

private fun mannequin(figure: Figure): List<DemoMark> {
    val s = figure.scale
    fun limb(from: Spot, to: Spot, wide: Float) = ink(straight(from, to, 6), wide * s, 0xFF000000.toInt())
    val starts = figure.shoulders + figure.hipJoints
    val body = listOf(figure.shoulders[0], figure.shoulders[1], figure.hipJoints[1], figure.hipJoints[0])
    return listOf(
        DemoMark(oval(figure.head.x, figure.head.y, 0.024f * s, 0.032f * s), 0xFF000000.toInt()),
        limb(figure.neck, figure.chest, 0.026f),
        DemoMark(body, 0xFF000000.toInt()),
        DemoMark(oval(figure.chest.x, figure.chest.y, 0.036f * s, 0.05f * s), 0xFF000000.toInt()),
        limb(figure.chest, figure.hips, 0.05f),
        DemoMark(oval(figure.hips.x, figure.hips.y, 0.034f * s, 0.028f * s), 0xFF000000.toInt()),
    ) + figure.limbs.flatMapIndexed { index, (middle, end) ->
        val thick = if (index < figure.shoulders.size) 0.02f else 0.03f
        listOf(limb(starts[index], middle, thick), limb(middle, end, thick * 0.8f))
    }
}

/** Where two lines cross, each given by two points. */
private fun crossing(a: Spot, b: Spot, c: Spot, d: Spot): Spot {
    val bottom = (a.x - b.x) * (c.y - d.y) - (a.y - b.y) * (c.x - d.x)
    if (abs(bottom) < 1e-6f) return b
    val t = ((a.x - c.x) * (c.y - d.y) - (a.y - c.y) * (c.x - d.x)) / bottom
    return Spot(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
}

private fun boxFrom(corner: FloatArray, layout: WarmupLayout): List<DemoMark> {
    val top = Spot(corner[0], corner[1])
    val bottom = Spot(corner[2], corner[3])
    fun toward(from: Spot, to: Spot, x: Float) = Spot(x, from.y + (to.y - from.y) * (x - from.x) / (to.x - from.x))
    val wide = min(0.13f, 0.4f * min(top.x - layout.vanishLeft.x, layout.vanishRight.x - top.x))
    val lt = toward(top, layout.vanishLeft, top.x - wide)
    val lb = toward(bottom, layout.vanishLeft, top.x - wide)
    val rt = toward(top, layout.vanishRight, top.x + wide)
    val rb = toward(bottom, layout.vanishRight, top.x + wide)
    // Below the horizon you see the top, above it the underside.
    val below = corner[1] > layout.horizon
    val (l, r) = if (below) lt to rt else lb to rb
    val back = crossing(l, layout.vanishRight, r, layout.vanishLeft)
    return listOf(top to bottom, top to lt, bottom to lb, top to rt, bottom to rb, lt to lb, rt to rb, l to back, r to back).map { (a, b) -> ink(straight(a, b)) }
}

/**
 * One-line letters for the lettering demo. Each stroke lists points as x and height, where 0 is the
 * baseline, 10 the x-height, and 18 the cap line, and a curve runs through them.
 */
private val LETTERS = mapOf(
    'a' to "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,2 8.5,0", 'b' to "0,18 0,9 0,0|0,4 3.5,10 7,5 3.5,0 0,2",
    'c' to "7,8 4,10 0.5,5 4,0 7,2", 'd' to "7,8 4,10 0.5,5 3.5,0 7,4|7,18 7,9 7,0", 'e' to "0.8,5 7,6 4,10 0.5,5 4,0 7,2",
    'f' to "6,17 3,18 2,13 2,0", 'g' to "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,0 6,-6 1,-5", 'h' to "0,18 0,9 0,0|0,5 3.5,10 6.5,6 6.5,0",
    'i' to "1,10 1,5 1,0", 'k' to "0,18 0,9 0,0|6,10 3,7 0,4|2,5.5 4,3 6.5,0", 'l' to "1,18 1,9 1,0", 'm' to "0,10 0,5 0,0|0,5 2.8,10 5,6 5,0|5,5 7.8,10 10,6 10,0",
    'n' to "0,10 0,5 0,0|0,5 3.5,10 6.5,6 6.5,0", 'o' to "4,10 0.5,5 4,0 7.5,5 4,10", 'p' to "0,10 0,2 0,-7|0,4 3.5,10 7,5 3.5,0 0,2",
    'q' to "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,2 7,-7", 'r' to "0,10 0,5 0,0|0,5 2,9 5,10", 's' to "6,8.5 3.5,10 1,7.5 5.5,3 3,0 0.5,1.5",
    't' to "2,18 2,8 3,1 5,0", 'u' to "0,10 0,4 3,0 6.5,5|6.5,10 6.5,5 6.5,0", 'v' to "0,10 1.7,5 3.5,0|3.5,0 5.2,5 7,10",
    'w' to "0,10 1.4,5 2.8,0|2.8,0 4.2,5 5.5,10|5.5,10 6.8,5 8.2,0|8.2,0 9.6,5 11,10", 'x' to "0,10 3.5,5 7,0|7,10 3.5,5 0,0",
    'y' to "0,10 1.7,5 3.5,0|7,10 3.5,0 1.5,-6", 'z' to "0,10 7,10|7,10 0,0|0,0 7,0",
)

private fun lettered(word: String, row: FloatArray): List<DemoMark> {
    val unit = (row[3] - row[2]) / 10f
    val high = (row[3] - row[1]) / 18f
    var pen = row[0] + 0.01f
    return word.flatMap { letter ->
        val strokes = LETTERS[letter].orEmpty().split("|").filter { it.isNotEmpty() }.map { stroke ->
            stroke.split(" ").map { it.split(",").let { (x, y) -> x.toFloat() to y.toFloat() } }
        }
        val marks = strokes.map { stroke ->
            // Points above the x-height stretch to the cap line instead.
            val points = stroke.map { (x, y) -> Spot(pen + x * unit, row[3] - if (y > 10f) y * high else y * unit) }
            ink(smooth(*points.toTypedArray(), samples = 10), 0.008f)
        }
        pen += ((strokes.flatten().maxOfOrNull { it.first } ?: 4f) + 3.2f) * unit
        marks
    }
}

private fun hillside(study: StudyLayout, index: Int) = List(41) { Spot(it / 40f, study.ridgeTop(index, it / 40f)) } + Spot(1f, 1f) + Spot(0f, 1f)

/** How a careful hand would solve the exercise, mark by mark. */
internal fun warmupDemo(kind: WarmupKind, layout: WarmupLayout): List<DemoMark> = when (kind) {
    WarmupKind.STRAIGHT_LINES -> layout.dots.map { (from, to) -> ink(straight(from, to)) }
    WarmupKind.HATCHING -> layout.hatchBoxes.flatMap { box -> hatch(box, 0.02f) { _, _ -> true }.map { ink(it, 0.006f) } }
    WarmupKind.ELLIPSES -> layout.ellipseBoxes.map { box ->
        ink(oval((box[0] + box[2]) / 2f, (box[1] + box[3]) / 2f, (box[2] - box[0]) / 2f, (box[3] - box[1]) / 2f))
    }
    WarmupKind.TRACING -> layout.tracePaths.map { ink(it) }
    WarmupKind.SILHOUETTES -> layout.figures.flatMap(::mannequin)
    WarmupKind.SPHERE_LIGHT, WarmupKind.CUBE_SHADOW -> lightForms(kind, layout).flatMap(::litForm)
    WarmupKind.THREE_VALUES -> landscape(layout, gray(0.92f), gray(0.92f), gray(0.55f), gray(0.16f), gray(0.55f), gray(0.92f))
    WarmupKind.VALUE_SCALE -> layout.valueBoxes.let { boxes -> boxes.mapIndexed { index, box -> DemoMark(rectangle(box), gray(0.92f - 0.8f * index / (boxes.size - 1))) } }
    WarmupKind.ONE_HUE -> landscape(layout, 0xFFF3D9BE.toInt(), 0xFFFFF4E2.toInt(), 0xFFE0A278.toInt(), 0xFFC4683F.toInt(), 0xFF6B3226.toInt(), 0xFFB9C4B4.toInt())
    WarmupKind.WARM_COOL -> layout.colorSphere.let { (cx, cy, r) ->
        ball(cx, cy, r, layout.suns[0]) { if (it < 0.5f) blend(0xFF3F4A7A.toInt(), 0xFFB07A86.toInt(), it * 2) else blend(0xFFB07A86.toInt(), 0xFFFFDC96.toInt(), it * 2 - 1) }
    }
    WarmupKind.HUE_SHIFT -> layout.colorSphere.let { (cx, cy, r) ->
        ball(cx, cy, r, layout.suns[0]) { if (it < 0.5f) blend(0xFF8E2A4F.toInt(), 0xFFDC5A3C.toInt(), it * 2) else blend(0xFFDC5A3C.toInt(), 0xFFF9C25A.toInt(), it * 2 - 1) }
    }
    WarmupKind.FACE_EYE, WarmupKind.FACE_NOSE, WarmupKind.FACE_LIPS -> feature(kind, layout)?.let { feature ->
        hatch(feature.shade.bounds, 0.015f, feature.shade.contains).map { ink(it, 0.006f, DEMO_SHADE) } + feature.contours.map { ink(it) }
    }.orEmpty()
    WarmupKind.PERSPECTIVE -> layout.corners.flatMap { boxFrom(it, layout) }
    WarmupKind.GRADIENT -> {
        val box = layout.blendBox
        val horizontal = box[2] - box[0] > box[3] - box[1]
        val strips = 40
        List(strips) { index ->
            val from = index / strips.toFloat()
            val to = (index + 1) / strips.toFloat()
            val area = if (horizontal) {
                floatArrayOf(box[0] + (box[2] - box[0]) * from, box[1], box[0] + (box[2] - box[0]) * to, box[3])
            } else {
                floatArrayOf(box[0], box[1] + (box[3] - box[1]) * from, box[2], box[1] + (box[3] - box[1]) * to)
            }
            DemoMark(rectangle(area), gray(0.1f + 0.85f * if (layout.blendDarkFirst) from else 1f - from))
        }.let { if (layout.blendDarkFirst) it else it.reversed() }
    }
    WarmupKind.MIRROR -> listOf(ink(layout.mirrorHalf.map { Spot(1f - it.x, it.y) }))
    WarmupKind.LETTERING -> layout.letterRows.flatMapIndexed { index, row -> lettered(layout.letterWords[index], row) }
    WarmupKind.ANGLES -> layout.study.let { study ->
        val copy = study.shape.map { Spot(it.x + study.shapeShift, it.y) }
        (1 until copy.size).map { ink(straight(copy[it], copy[(it + 1) % copy.size])) }
    }
    WarmupKind.WRAP -> layout.study.tubes.flatMap { tube -> (1..5).map { ink(tube.band(it / 6f)) } }
    WarmupKind.FACE_THIRDS -> layout.study.heads.flatMap { head -> FACE_LINES.map { down -> ink(straight(head.at(down, -0.82f), head.at(down, 0.82f))) } }
    WarmupKind.AIR -> layout.study.let { study -> List(study.ridgeCount) { DemoMark(hillside(study, it), gray(0.84f - 0.68f * it / (study.ridgeCount - 1))) } }
    WarmupKind.COLOR_MATCH -> layout.study.let { study -> study.swatches.mapIndexed { index, color -> DemoMark(rectangle(study.answerBox(index)), color) } }
}

/** Draws the first [progress] of a demo, growing the stroke it's on and fading in the shape it's on. */
internal fun drawDemo(canvas: Canvas, marks: List<DemoMark>, progress: Float, size: Float) {
    if (marks.isEmpty()) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    // Longer strokes take longer, but never so long that the short ones flash by.
    val weights = marks.map { mark -> if (mark.width == 0f) 0.35f else 0.12f + mark.points.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum() }
    var left = weights.sum() * progress.coerceIn(0f, 1f)
    var tip: Spot? = null
    marks.forEachIndexed { index, mark ->
        if (left <= 0f) return@forEachIndexed
        val share = (left / weights[index]).coerceAtMost(1f)
        left -= weights[index]
        val path = Path()
        val count = if (mark.width == 0f || progress >= 1f) mark.points.size else (mark.points.size * share).toInt().coerceAtLeast(2)
        mark.points.take(count).forEachIndexed { at, spot -> if (at == 0) path.moveTo(spot.x * size, spot.y * size) else path.lineTo(spot.x * size, spot.y * size) }
        paint.color = mark.color
        if (mark.width == 0f) {
            paint.style = Paint.Style.FILL
            paint.alpha = (255 * share).toInt()
            path.close()
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = mark.width * size
            if (share < 1f && progress < 1f) tip = mark.points[count.coerceAtMost(mark.points.size) - 1]
        }
        canvas.drawPath(path, paint)
    }
    tip?.let {
        paint.style = Paint.Style.FILL
        paint.color = DEMO_ACCENT
        canvas.drawCircle(it.x * size, it.y * size, size * 0.016f, paint)
    }
}

private const val DEMO_REST_MS = 1800L
private const val DEMO_GUIDE_PIXELS = 720

/** Plays an exercise being solved over its guide, again and again. Still when the system asks for less motion. */
class WarmupDemoView(context: Context) : View(context) {
    private var guide: Bitmap? = null
    private var marks = emptyList<DemoMark>()
    private var startedAt = 0L
    private var lasting = 4000L
    private val smoothPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = android.graphics.RectF()
    private val moves = android.animation.ValueAnimator.areAnimatorsEnabled()

    fun show(kind: WarmupKind, layout: WarmupLayout) {
        guide = drawWarmupGuide(kind, DEMO_GUIDE_PIXELS, DEMO_GUIDE_PIXELS, layout)
        marks = warmupDemo(kind, layout)
        lasting = (1800L + marks.size * 160L).coerceAtMost(6000L)
        replay()
    }

    fun replay() {
        startedAt = android.os.SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        guide?.let {
            area.set(0f, 0f, size, size)
            canvas.drawBitmap(it, null, area, smoothPaint)
        }
        if (!moves) return drawDemo(canvas, marks, 1f, size)
        val time = android.os.SystemClock.uptimeMillis() - startedAt
        val progress = ((time - 400f) / lasting).coerceIn(0f, 1f)
        drawDemo(canvas, marks, progress, size)
        if (time > lasting + 400L + DEMO_REST_MS) startedAt = android.os.SystemClock.uptimeMillis()
        if (progress >= 1f) postInvalidateDelayed(200) else postInvalidateOnAnimation()
    }
}

/** Lessons show the same example every time, while each session lays its exercise out fresh. */
internal fun demoLayout(level: Int) = WarmupLayout(DEMO_SEED, level)

private const val DEMO_SEED = 7
