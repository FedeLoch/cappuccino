package art.cappuccino.paint

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

// A score from 0 to 100 for each exercise, read from the same measurements the companion talks
// about. The web version mirrors this file.

/** The score that passes a level. */
const val PASSING_SCORE = 80

/** Blends how well the drawn part went with how much of the page is done, so one perfect line isn't a perfect page. */
private fun graded(quality: Double, done: Double) = Grade((quality.coerceIn(0.0, 100.0) * (0.3 + 0.7 * done.coerceIn(0.0, 1.0))).toInt(), done)

private fun whole(score: Int) = Grade(score, 1.0)

/** A score, and how much of the page it covers. */
internal class Grade(val score: Int, val done: Double)

private fun share(count: Int, total: Int) = if (total == 0) 0.0 else count / total.toDouble()

private fun pointsOf(strokes: List<FloatArray>) = strokes.flatMap { stroke -> (stroke.indices step 2).map { Spot(stroke[it], stroke[it + 1]) } }

private fun gap(from: Spot, to: List<Spot>) = to.minOf { hypot(it.x - from.x, it.y - from.y) }

/** How the exercise went from 0 to 100, or null while there's nothing to judge. */
fun warmupScore(kind: WarmupKind, work: WarmupWork): Int? = warmupGrade(kind, work)?.score

internal fun warmupGrade(kind: WarmupKind, work: WarmupWork): Grade? = when (kind) {
    WarmupKind.STRAIGHT_LINES -> lineScore(work)
    WarmupKind.HATCHING -> measureHatching(work.strokes, work.layout.hatchBoxes)?.let {
        graded(points(it.spread, 2.0, 18.0) * 0.5 + points(it.gapSpread, 0.2, 1.1) * 0.5, share(it.filled, work.layout.hatchBoxes.size))
    }
    WarmupKind.ELLIPSES -> ellipseScore(work)
    WarmupKind.TRACING -> followScore(work.layout.tracePaths.flatten(), pointsOf(longStrokes(work.strokes, 0.02f)), 0.008f)
    WarmupKind.MIRROR -> followScore(work.layout.mirrorHalf.map { Spot(1f - it.x, it.y) }, pointsOf(work.strokes).filter { it.x > 0.5f }, 0.018f)
    WarmupKind.SILHOUETTES -> silhouetteScore(work)
    WarmupKind.SPHERE_LIGHT, WarmupKind.CUBE_SHADOW -> formScore(kind, work)
    WarmupKind.FACE_EYE, WarmupKind.FACE_NOSE, WarmupKind.FACE_LIPS -> featureScore(kind, work)?.let(::whole)
    WarmupKind.THREE_VALUES -> when (valueBands(work)) {
        0, 1 -> null
        2 -> whole(55)
        3 -> whole(100)
        4 -> whole(70)
        5 -> whole(50)
        else -> whole(30)
    }
    WarmupKind.VALUE_SCALE -> scaleScore(work)?.let(::whole)
    WarmupKind.ONE_HUE -> hueLead(work)?.let { points(-it.toDouble(), -0.6, -0.15).toInt() }?.let(::whole)
    WarmupKind.WARM_COOL -> warmCoolScore(work)?.let(::whole)
    WarmupKind.HUE_SHIFT -> measureHueShift(work).let { measured ->
        val shift = measured.shift
        when {
            !measured.painted -> null
            shift == null -> whole(15)
            else -> whole(((if (shift < 15) points(-shift, -15.0, 0.0) else points(shift, 60.0, 150.0)) * points(measured.grayShare.toDouble(), 0.25, 1.0) / 100).toInt())
        }
    }
    WarmupKind.PERSPECTIVE -> edgeErrors(work)?.let { graded(points(it.average(), 1.0, 11.0), it.size / (work.layout.corners.size * 6.0)) }
    WarmupKind.GRADIENT -> blendScore(work)?.let(::whole)
    WarmupKind.LETTERING -> letterErrors(work)?.let { placed ->
        val rows = placed.map { it.row }.distinct().size
        graded(points(placed.map { it.error.toDouble() }.average(), 0.05, 0.4), share(rows, work.layout.letterRows.size))
    }
    WarmupKind.ANGLES, WarmupKind.WRAP, WarmupKind.FACE_THIRDS, WarmupKind.AIR, WarmupKind.COLOR_MATCH -> studyResult(kind, work)?.let { whole(it.score) }
}

private fun lineScore(work: WarmupWork): Grade? {
    val lines = longStrokes(work.strokes)
    if (lines.isEmpty()) return null
    val dots = work.layout.dots.flatMap { listOf(it.first, it.second) }
    val ends = lines.map { Spot(it[0], it[1]) to Spot(it[it.size - 2], it[it.size - 1]) }
    val landing = ends.map { (from, to) -> (gap(from, dots) + gap(to, dots)) / 2.0 }.average()
    val joined = work.layout.dots.count { (a, b) ->
        ends.any { (from, to) ->
            fun close(p: Spot, q: Spot) = hypot(p.x - q.x, p.y - q.y) < 0.05f
            (close(from, a) && close(to, b)) || (close(from, b) && close(to, a))
        }
    }
    return graded(points(lines.map(::wobble).average(), 0.008, 0.06) * 0.5 + points(landing, 0.008, 0.05) * 0.5, share(joined, work.layout.dots.size))
}

private fun ellipseScore(work: WarmupWork): Grade? {
    val boxes = work.layout.ellipseBoxes
    val placed = loopsInBoxes(work.strokes, boxes)
    val found = placed.indices.filter { placed[it] != null }
    if (found.isEmpty()) return null
    val uneven = found.map { ellipseUnevenness(placed[it]!!) }.average()
    val miss = found.map { boxMiss(placed[it]!!, boxes[it]) }.average()
    return graded(points(uneven, 0.05, 0.25) * 0.5 + points(miss, 0.05, 0.3) * 0.5, share(found.size, boxes.size))
}

/** How closely [drawn] follows a guide, and how much of the guide it covers. */
private fun followScore(guide: List<Spot>, drawn: List<Spot>, near: Float): Grade? {
    if (drawn.isEmpty()) return null
    val close = drawn.count { gap(it, guide) < near }
    val covered = guide.count { gap(it, drawn) < near * 1.6f }
    return graded(points(-share(close, drawn.size), -0.92, -0.2), share(covered, guide.size) / 0.95)
}

private fun silhouetteScore(work: WarmupWork): Grade? {
    val fill = figureFill(work)
    if (fill.all { it < 0.06f }) return null
    // Figures that run into each other read as one shape, and so do figures filled as plain blocks.
    val apart = share(darkShapes(work).size, fill.size).coerceAtMost(1.0)
    val clear = fill.filter { it > 0.06f }.map { points(it.toDouble(), 0.7, 1.0) }.average()
    return graded(apart * 60 + clear * 0.4, share(fill.count { it > 0.22f }, fill.size))
}

private fun formScore(kind: WarmupKind, work: WarmupWork): Grade? {
    val checks = lightForms(kind, work.layout).map { check(work, it) }
    val painted = checks.filter { it.painted }
    if (painted.isEmpty()) return null
    val form = painted.map { if (it.brighter != null) 20.0 else points(-it.spread.toDouble(), -0.28, 0.0) }.average()
    val cast = if (kind != WarmupKind.SPHERE_LIGHT) {
        form
    } else {
        100 * share(painted.count { (meanOver(work, castArea(it.form), { _, _ -> true }, work::luminance) ?: 1f) <= 0.8f }, painted.size)
    }
    return graded(form * 0.8 + cast * 0.2, share(painted.size, checks.size))
}

private fun featureScore(kind: WarmupKind, work: WarmupWork): Int? {
    val feature = feature(kind, work.layout) ?: return null
    val lit = meanOver(work, feature.lit.bounds, feature.lit.contains, work::luminance) ?: 1f
    val shade = meanOver(work, feature.shade.bounds, feature.shade.contains, work::luminance) ?: 1f
    val drawn = pointsOf(work.strokes)
    if (drawn.isEmpty() && min(lit, shade) >= 0.9f) return null
    val guide = feature.contours.flatten()
    val covered = if (drawn.isEmpty()) 0.0 else share(guide.count { gap(it, drawn) < 0.02f }, guide.size)
    // Shading strokes cross the inside of the form, so only the coverage counts, not every stroke.
    return (covered.coerceAtMost(0.95) / 0.95 * 60 + points(-(lit - shade).toDouble(), -0.14, 0.0) * 0.4).toInt()
}

private fun scaleScore(work: WarmupWork): Int? {
    val values = boxValues(work)
    if (values.all { it > 0.95f }) return null
    val steps = values.zipWithNext { a, b -> (a - b).toDouble() }
    val rising = steps.count { it >= 0.02 }
    if (rising < steps.size) return (40 * share(rising, steps.size)).toInt()
    val mean = steps.average()
    return (points(steps.maxOf { abs(it - mean) } / mean, 0.2, 1.8) * 0.6 + points(-(values.first() - values.last()).toDouble(), -0.6, -0.1) * 0.4).toInt()
}

private fun warmCoolScore(work: WarmupWork): Int? {
    val lit = meanIn(work, sphereSide(work, true), warmth(work)) ?: return null
    val shadow = meanIn(work, sphereSide(work, false), warmth(work)) ?: return null
    val value = meanIn(work, sphereSide(work, true), work::luminance) ?: 1f
    if (abs(lit - shadow) < 0.01f && abs(value - GUIDE_LUMINANCE) < 0.02f) return null
    return (points(-(lit - shadow).toDouble(), -0.25, 0.0) * 0.6 + points(-lit.toDouble(), -0.12, 0.0) * 0.4).toInt()
}

private fun blendScore(work: WarmupWork): Int? {
    val levels = blendStrips(work).map { it.second }
    if (levels.all { it > 0.95f }) return null
    val range = (levels.last() - levels.first()).toDouble()
    if (range <= 0.05) return 10
    val steps = levels.zipWithNext { a, b -> (b - a) / range }
    val even = 1.0 / steps.size
    return (points(steps.maxOf { abs(it - even) }, 0.05, 0.5) * 0.6 + points(-range, -0.65, -0.1) * 0.4).toInt()
}
