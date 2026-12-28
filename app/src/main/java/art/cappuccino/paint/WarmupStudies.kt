package art.cappuccino.paint

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

// Five drills from drawing schools: copying angles by eye, wrapping a form with lines, the thirds
// of the face, the values of distance, and matching a color. The web version mirrors this file.

/**
 * A tube you look into at [end], like a cup seen from above. The visible half of each cross section
 * curves away from that end, and grows rounder the farther it is from it: from [openEnd] to [openStart].
 */
internal class Tube(val start: Spot, val end: Spot, val radius: Float, val openStart: Float, val openEnd: Float) {
    val length = hypot(end.x - start.x, end.y - start.y)
    val ux = (end.x - start.x) / length
    val uy = (end.y - start.y) / length

    /** How round the cross section is at a share of the way along, where 0 is a straight line. */
    fun open(at: Float) = openStart + (openEnd - openStart) * at

    /** The visible half of the cross section at a share of the way along. */
    fun band(at: Float, from: Float = 0f, to: Float = PI.toFloat(), samples: Int = 24) = List(samples + 1) { index ->
        val angle = from + (to - from) * index / samples
        val across = cos(angle) * radius
        val along = -sin(angle) * radius * open(at)
        Spot(start.x + ux * (length * at + along) - uy * across, start.y + uy * (length * at + along) + ux * across)
    }
}

/** A head in front view: a ball for the skull, with the middle line tilted by [tilt]. */
internal class Head(val center: Spot, val radius: Float, val tilt: Float) {
    /** A place on the head: [down] along the middle line and [side] across it, in radii. */
    fun at(down: Float, side: Float) = Spot(
        center.x + (-sin(tilt) * down + cos(tilt) * side) * radius,
        center.y + (cos(tilt) * down + sin(tilt) * side) * radius,
    )
}

/** Where the brow and the base of the nose sit below the ball's middle, in radii. */
internal val FACE_LINES = floatArrayOf(0f, THIRD)
private const val THIRD = 0.667f

class StudyLayout(seed: Int, val level: Int) {
    private val random = Random(seed * 31L + 7L)

    private fun between(low: Float, high: Float) = low + random.nextFloat() * (high - low)

    private fun <T> byLevel(easy: T, medium: T, hard: T) = when (level) { 1 -> easy; 3 -> hard; else -> medium }

    /** A closed shape on the left, and how far right its copy goes. */
    internal val shape: List<Spot> = run {
        val count = byLevel(4, 5, 7)
        val turn = between(0f, 2f * PI.toFloat())
        List(count) { index ->
            val angle = turn + (index + between(-0.22f, 0.22f)) * 2f * PI.toFloat() / count
            val reach = between(0.1f, 0.19f)
            Spot(0.26f + cos(angle) * reach, 0.5f + sin(angle) * reach * 1.4f)
        }
    }
    internal val shapeShift = 0.48f

    internal val tubes: List<Tube> = run {
        val count = byLevel(1, 2, 3)
        List(count) { index ->
            val y = (index + 0.5f) / count
            val lean = between(-0.07f, 0.07f)
            val radius = byLevel(0.13f, 0.1f, 0.075f)
            val flip = random.nextBoolean()
            val left = Spot(0.18f, y - lean)
            val right = Spot(0.78f, y + lean)
            val tight = between(0.12f, 0.22f)
            val wide = tight + byLevel(0.1f, 0.25f, 0.4f)
            if (flip) Tube(right, left, radius, wide, tight) else Tube(left, right, radius, wide, tight)
        }
    }

    internal val heads: List<Head> = run {
        val count = byLevel(1, 2, 3)
        val most = byLevel(0.15f, 0.35f, 0.55f)
        val radius = byLevel(0.2f, 0.15f, 0.115f)
        List(count) { index ->
            val tilt = between(most * 0.35f, most) * if (random.nextBoolean()) 1f else -1f
            Head(Spot((index + 0.5f) / count, between(0.4f, 0.46f)), radius, tilt)
        }
    }

    /** How many flat ridges the landscape has. */
    internal val ridgeCount = byLevel(3, 4, 5)
    private val ridgeWaves = List(ridgeCount) { floatArrayOf(between(0f, 6.28f), between(5f, 9f), between(0f, 6.28f), between(13f, 19f)) }

    /** The height of a ridge's top edge at [x]. Ridge 0 is the farthest. */
    internal fun ridgeTop(index: Int, x: Float): Float {
        val gap = 0.66f / ridgeCount
        val (a, b, c, d) = ridgeWaves[index]
        return 0.3f + index * gap + gap * (0.24f * sin(x * b + a) + 0.1f * sin(x * d + c))
    }

    /** The colors to match, each beside an empty box. Harder ones are quieter and closer to gray. */
    internal val swatches: List<Int> = run {
        val count = byLevel(3, 4, 5)
        val turn = between(0f, 2f * PI.toFloat())
        List(count) { index ->
            val hue = turn + (index + between(-0.25f, 0.25f)) * 2f * PI.toFloat() / count
            val light = between(byLevel(0.6f, 0.45f, 0.3f), byLevel(0.78f, 0.82f, 0.85f))
            val chroma = byLevel(0.13f to 0.17f, 0.07f to 0.14f, 0.025f to 0.08f).let { (low, high) -> between(low, high) }
            fromOklch(light, min(chroma, mostChroma(light, hue)), hue)
        }
    }

    private fun swatchBox(index: Int, left: Float): FloatArray {
        val slot = 0.86f / swatches.size
        val tall = min(slot * 0.78f, 0.2f)
        val top = 0.07f + slot * (index + 0.5f) - tall / 2f
        return floatArrayOf(left, top, left + 0.3f, top + tall)
    }
    internal fun sampleBox(index: Int) = swatchBox(index, 0.18f)
    internal fun answerBox(index: Int) = swatchBox(index, 0.52f)
}

/** Paints what each study starts from. */
internal fun drawStudyGuide(canvas: Canvas, kind: WarmupKind, study: StudyLayout, width: Float, height: Float, line: Paint) {
    val side = min(width, height)
    fun trace(points: List<Spot>, paint: Paint = line, close: Boolean = false) {
        val path = Path()
        points.forEachIndexed { index, spot -> if (index == 0) path.moveTo(spot.x * width, spot.y * height) else path.lineTo(spot.x * width, spot.y * height) }
        if (close) path.close()
        canvas.drawPath(path, paint)
    }
    val strong = Paint(line).apply { strokeWidth = side * 0.006f }
    val dashed = Paint(line).apply {
        strokeWidth = side * 0.003f
        pathEffect = DashPathEffect(floatArrayOf(side * 0.014f, side * 0.012f), 0f)
    }
    when (kind) {
        WarmupKind.ANGLES -> {
            trace(study.shape, strong, close = true)
            trace(study.shape.take(2).map { Spot(it.x + study.shapeShift, it.y) }, strong)
        }
        WarmupKind.WRAP -> study.tubes.forEach { tube ->
            val full = 2f * PI.toFloat()
            trace(listOf(tube.band(0f)[0], tube.band(1f)[0]))
            trace(listOf(tube.band(0f).last(), tube.band(1f).last()))
            trace(tube.band(0f))
            trace(tube.band(1f, 0f, full, 48))
            trace(listOf(tube.start, tube.end), dashed)
        }
        WarmupKind.FACE_THIRDS -> study.heads.forEach { head ->
            canvas.drawCircle(head.center.x * width, head.center.y * height, head.radius * width, line)
            val jaw = listOf(-0.97f to 0.25f, -0.86f to 0.8f, -0.42f to 1.24f, 0f to 2 * THIRD, 0.42f to 1.24f, 0.86f to 0.8f, 0.97f to 0.25f)
            trace(jaw.map { (across, down) -> head.at(down, across) })
            trace(listOf(head.at(-1f, 0f), head.at(2 * THIRD, 0f)), dashed)
            // The hairline and the chin are given.
            trace(listOf(head.at(-THIRD, -0.3f), head.at(-THIRD, 0.3f)), strong)
            trace(listOf(head.at(2 * THIRD, -0.16f), head.at(2 * THIRD, 0.16f)), strong)
        }
        WarmupKind.AIR -> {
            for (index in 0 until study.ridgeCount) trace(List(61) { Spot(it / 60f, study.ridgeTop(index, it / 60f)) })
        }
        WarmupKind.COLOR_MATCH -> study.swatches.forEachIndexed { index, color ->
            val sample = study.sampleBox(index)
            val answer = study.answerBox(index)
            val round = side * 0.018f
            canvas.drawRoundRect(sample[0] * width, sample[1] * height, sample[2] * width, sample[3] * height, round, round, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
            canvas.drawRoundRect(answer[0] * width, answer[1] * height, answer[2] * width, answer[3] * height, round, round, line)
        }
        else -> Unit
    }
}

/** What one study measured: a score from 0 to 100, what to say, and where to look. Null means it's still blank. */
internal class StudyResult(val score: Int, val text: String, val marks: List<NoteMark> = emptyList())

/** Turns a measurement into points: full at [best], none at [worst]. */
internal fun points(value: Double, best: Double, worst: Double) = ((worst - value) / (worst - best)).coerceIn(0.0, 1.0) * 100

internal fun studyReview(kind: WarmupKind, work: WarmupWork): WarmupReview {
    val result = studyResult(kind, work) ?: return WarmupReview(
        when (kind) {
            WarmupKind.ANGLES -> tr("Draw the missing edges on the right first, then ask me again.")
            WarmupKind.WRAP -> tr("Wrap a few lines around a tube first, then ask me again.")
            WarmupKind.FACE_THIRDS -> tr("Draw a brow or nose line across a head first, then ask me again.")
            WarmupKind.AIR -> tr("Paint the ridges first, then ask me again.")
            else -> tr("Fill a box on the right first, then ask me again.")
        },
        emptyList(),
    )
    return WarmupReview(result.text, result.marks)
}

internal fun studyResult(kind: WarmupKind, work: WarmupWork): StudyResult? = when (kind) {
    WarmupKind.ANGLES -> anglesResult(work)
    WarmupKind.WRAP -> wrapResult(work)
    WarmupKind.FACE_THIRDS -> thirdsResult(work)
    WarmupKind.AIR -> airResult(work)
    WarmupKind.COLOR_MATCH -> colorResult(work)
    else -> null
}

private fun near(label: String, spot: Spot, radius: Float = 0.04f) = NoteMark(label, MarkShape.RING, spot.x, spot.y, radius)

private fun anglesResult(work: WarmupWork): StudyResult? {
    val study = work.layout.study
    val strokes = work.strokes.filter { it.size >= 4 && it.span() > 0.02f }
    val drawn = strokes.flatMap { stroke -> (stroke.indices step 2).map { Spot(stroke[it], stroke[it + 1]) } }.filter { it.x > 0.5f }
    if (drawn.isEmpty()) return null
    val corners = study.shape.drop(2).map { Spot(it.x + study.shapeShift, it.y) }
    val misses = corners.map { corner -> drawn.minOf { hypot(it.x - corner.x, it.y - corner.y) } }
    val mean = misses.average()
    val worst = misses.indices.maxBy { misses[it] }
    val marks = if (misses[worst] > 0.02f) listOf(near(tr("This corner sits here"), corners[worst])) else emptyList()
    val text = when {
        mean < 0.015 -> tr("Every corner lands where it should. You're really seeing the angles.")
        mean < 0.04 -> tr("Close. Check each corner against a plumb line: is it left or right of the one above?")
        else -> tr("The shape drifted. Compare each edge with the clock: which hour does it point to?")
    }
    return StudyResult(points(mean, 0.008, 0.12).toInt(), text, marks)
}

private fun wrapResult(work: WarmupWork): StudyResult? {
    val study = work.layout.study
    class Band(val error: Float, val signed: Float, val middle: Spot, val tube: Int, val reach: Float)
    val bands = work.strokes.filter { it.size >= 6 }.mapNotNull { stroke ->
        val spots = (stroke.indices step 2).map { Spot(stroke[it], stroke[it + 1]) }
        val first = spots.first()
        val last = spots.last()
        val chord = Spot((first.x + last.x) / 2f, (first.y + last.y) / 2f)
        val index = study.tubes.indices.minBy { tubeIndex ->
            val tube = study.tubes[tubeIndex]
            abs(-(chord.x - tube.start.x) * tube.uy + (chord.y - tube.start.y) * tube.ux)
        }
        val tube = study.tubes[index]
        fun along(spot: Spot) = (spot.x - tube.start.x) * tube.ux + (spot.y - tube.start.y) * tube.uy
        fun across(spot: Spot) = -(spot.x - tube.start.x) * tube.uy + (spot.y - tube.start.y) * tube.ux
        val at = along(chord) / tube.length
        val reach = abs(across(first) - across(last)) / (2 * tube.radius)
        if (at !in -0.05f..1.05f || reach < 0.5f || abs(across(chord)) > tube.radius) return@mapNotNull null
        val middle = spots.minBy { abs(across(it) - across(chord)) }
        val bulge = (along(chord) - along(middle)) / tube.radius
        val signed = bulge - tube.open(at.coerceIn(0f, 1f))
        Band(abs(signed), signed, middle, index, reach.coerceAtMost(1f))
    }
    if (bands.isEmpty()) return null
    val mean = bands.map { it.error }.average()
    val worst = bands.maxBy { it.error }
    val wrapped = bands.map { it.tube }.distinct().size
    val enough = (bands.size / (study.tubes.size * WRAPS_EACH)).coerceAtMost(1f)
    val marks = if (worst.error > 0.12f) listOf(near(if (worst.signed < 0) tr("Curve this more") else tr("Flatten this one"), worst.middle)) else emptyList()
    val shape = when {
        mean < 0.09 -> tr("Your lines hug the form. That tube feels round.")
        worst.signed < -0.6f -> tr("Some lines curve the wrong way. They should bulge away from the open end.")
        mean < 0.2 -> tr("Nearly there. The curves get rounder little by little, away from the open end.")
        bands.map { it.signed }.average() < 0 -> tr("The lines are too flat, so the tube reads flat too. Copy the curve of the closed end.")
        else -> tr("The lines bulge too much. Copy the curve of the end you're closest to.")
    }
    val rest = if (wrapped < study.tubes.size || enough < 1f) " " + tr("Add more, four or so on each tube.") else ""
    return StudyResult((points(mean, 0.05, 0.6) * bands.map { it.reach }.average() * (0.5 + 0.5 * enough)).toInt(), shape + rest, marks)
}

private const val WRAPS_EACH = 4f

private fun thirdsResult(work: WarmupWork): StudyResult? {
    val heads = work.layout.study.heads
    class Found(val down: Float, val degrees: Double, val head: Head, val line: Int)
    val found = work.strokes.filter { it.size >= 4 }.mapNotNull { stroke ->
        val a = Spot(stroke[0], stroke[1])
        val b = Spot(stroke[stroke.size - 2], stroke[stroke.size - 1])
        val middle = Spot((a.x + b.x) / 2f, (a.y + b.y) / 2f)
        val head = heads.minBy { hypot(it.center.x - middle.x, it.center.y - middle.y) }
        val dx = (middle.x - head.center.x) / head.radius
        val dy = (middle.y - head.center.y) / head.radius
        val down = -sin(head.tilt) * dx + cos(head.tilt) * dy
        if (stroke.span() < head.radius * 0.5f || hypot(dx, dy) > 1.4f) return@mapNotNull null
        val angle = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()) - head.tilt
        val off = degrees(abs(((angle % PI) + 1.5 * PI) % PI - PI / 2))
        Found(down, off, head, FACE_LINES.indices.minBy { abs(FACE_LINES[it] - down) })
    }
    if (found.isEmpty()) return null
    val wanted = heads.flatMap { head -> FACE_LINES.indices.map { head to it } }
    val matched = wanted.map { (head, index) -> found.filter { it.head === head && it.line == index }.minByOrNull { abs(it.down - FACE_LINES[index]) } }
    val done = matched.filterNotNull()
    val place = done.map { abs(it.down - FACE_LINES[it.line]).toDouble() }.average()
    val turn = done.map { it.degrees }.average()
    val worst = done.maxBy { abs(it.down - FACE_LINES[it.line]) + it.degrees / 60 }
    val missing = matched.indexOfFirst { it == null }
    val marks = ArrayList<NoteMark>()
    if (abs(worst.down - FACE_LINES[worst.line]) > 0.12f || worst.degrees > 8) {
        val left = worst.head.at(FACE_LINES[worst.line], -0.8f)
        val right = worst.head.at(FACE_LINES[worst.line], 0.8f)
        marks += NoteMark(if (worst.line == 0) tr("The brow sits here") else tr("The nose ends here"), MarkShape.LINE, left.x, left.y, right.x, right.y)
    }
    val shape = when {
        turn > 10 -> tr("Tilt the lines with the head. They cross the middle line squarely, whatever its angle.")
        place > 0.15 -> tr("The thirds aren't even yet. Measure hairline to brow, then step that distance down twice.")
        else -> tr("Even thirds, square to the tilt. Features will sit well on that.")
    }
    val rest = if (missing >= 0) " " + tr("%1 lines to go.", matched.count { it == null }) else ""
    val score = (points(place, 0.04, 0.4) * 0.6 + points(turn, 2.0, 25.0) * 0.4) * done.size / wanted.size
    return StudyResult(score.toInt(), shape + rest, marks)
}

/** The mean value of each ridge's own band, from the farthest to the nearest. */
private fun ridgeValues(work: WarmupWork): List<Float> {
    val study = work.layout.study
    return List(study.ridgeCount) { index ->
        meanIn(work, { x, y ->
            y > study.ridgeTop(index, x) + 0.02f && y < (if (index + 1 < study.ridgeCount) study.ridgeTop(index + 1, x) - 0.02f else 0.98f)
        }, work::luminance) ?: 1f
    }
}

private fun airResult(work: WarmupWork): StudyResult? {
    val study = work.layout.study
    val values = ridgeValues(work)
    if (values.all { it > 0.95f }) return null
    val steps = values.zipWithNext { a, b -> (a - b).toDouble() }
    val range = values.first() - values.last()
    fun band(index: Int): FloatArray {
        val top = study.ridgeTop(index, 0.5f)
        return floatArrayOf(0.3f, top + 0.02f, 0.7f, top + 0.5f / study.ridgeCount)
    }
    val back = steps.indexOfFirst { it < 0.03 }
    if (back >= 0) {
        return StudyResult(
            (35 * steps.count { it >= 0.03 } / steps.size.toFloat()).toInt() + 5,
            tr("One ridge is as dark as the one in front of it. Each step toward you should be clearly darker."),
            listOf(band(back + 1).let { NoteMark(tr("Darker here"), MarkShape.BOX, it[0], it[1], it[2], it[3]) }),
        )
    }
    val mean = steps.average()
    val uneven = steps.maxOf { abs(it - mean) } / mean
    val text = when {
        range < 0.35f -> tr("The order is right. Stretch the range: paler in the distance, deeper up close.")
        uneven > 0.6 -> tr("The order is right, but one step is much bigger than the rest. Even them out.")
        else -> tr("That's air. Each ridge steps back evenly, so the distance feels real.")
    }
    return StudyResult((points(uneven, 0.15, 1.6) * 0.6 + points(-range.toDouble(), -0.55, -0.1) * 0.4).toInt(), text)
}

/** How far apart two colors look: under 0.02 most eyes see them as the same. */
internal fun colorDistance(a: Int, b: Int): Float {
    val first = toOklch(a)
    val second = toOklch(b)
    return hypot(first[0] - second[0], hypot(first[1] * cos(first[2]) - second[1] * cos(second[2]), first[1] * sin(first[2]) - second[1] * sin(second[2])))
}

private fun meanColor(work: WarmupWork, area: FloatArray): Int {
    var red = 0L
    var green = 0L
    var blue = 0L
    var count = 0
    for (y in (area[1] * work.height).toInt()..(area[3] * work.height).toInt().coerceAtMost(work.height - 1)) {
        for (x in (area[0] * work.width).toInt()..(area[2] * work.width).toInt().coerceAtMost(work.width - 1)) {
            val color = work.pixels[y * work.width + x]
            red += (color shr 16) and 0xFF
            green += (color shr 8) and 0xFF
            blue += color and 0xFF
            count++
        }
    }
    if (count == 0) return -1
    return (0xFF shl 24) or ((red / count).toInt() shl 16) or ((green / count).toInt() shl 8) or (blue / count).toInt()
}

private fun colorResult(work: WarmupWork): StudyResult? {
    val study = work.layout.study
    class Answer(val index: Int, val color: Int, val distance: Float)
    val answers = study.swatches.indices.mapNotNull { index ->
        val box = study.answerBox(index)
        val wide = (box[2] - box[0]) * 0.25f
        val tall = (box[3] - box[1]) * 0.25f
        val color = meanColor(work, floatArrayOf(box[0] + wide, box[1] + tall, box[2] - wide, box[3] - tall))
        if (colorDistance(color, -1) < 0.02f) null else Answer(index, color, colorDistance(color, study.swatches[index]))
    }
    if (answers.isEmpty()) return null
    val worst = answers.maxBy { it.distance }
    val score = answers.sumOf { points(it.distance.toDouble(), 0.02, 0.22) } / study.swatches.size
    val box = study.answerBox(worst.index)
    if (worst.distance < 0.035f) {
        val text = if (answers.size == study.swatches.size) tr("Wonderful eye. Those are nearly the same colors.") else tr("Very close. Now match the others.")
        return StudyResult(score.toInt(), text)
    }
    val target = toOklch(study.swatches[worst.index])
    val yours = toOklch(worst.color)
    val light = target[0] - yours[0]
    val strong = target[1] - yours[1]
    val hue = abs(((target[2] - yours[2]) % (2 * PI) + 3 * PI) % (2 * PI) - PI).toFloat() * min(target[1], yours[1])
    val (label, text) = when {
        abs(light) >= abs(strong) && abs(light) >= hue ->
            if (light > 0) tr("Lighter") to tr("The marked one is too dark. Squint: value is the first thing to match.")
            else tr("Darker") to tr("The marked one is too light. Squint: value is the first thing to match.")
        abs(strong) >= hue ->
            if (strong > 0) tr("Stronger") to tr("The marked one is too gray. The value is close, so push its saturation.")
            else tr("Quieter") to tr("The marked one is too vivid. Most colors in life are grayer than we think.")
        else -> tr("Shift the hue here") to tr("Value and strength are close on the marked one. Turn its hue a little.")
    }
    return StudyResult(score.toInt(), text, listOf(NoteMark(label, MarkShape.BOX, box[0], box[1], box[2], box[3])))
}
