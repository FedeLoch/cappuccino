package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.hypot

/** Every lesson's demo is also the proof that its exercise can be passed. */
class WarmupDemoTest {
    private val size = 240

    /** Paints a demo's marks on white paper, the way the lesson does. */
    private fun paint(marks: List<DemoMark>): IntArray {
        val pixels = IntArray(size * size) { -1 }
        fun span(low: Float, high: Float) = (low * size).toInt().coerceIn(0, size - 1)..ceil(high * size).toInt().coerceIn(0, size - 1)
        marks.forEach { mark ->
            if (mark.width > 0f) {
                mark.points.zipWithNext { a, b ->
                    val reach = mark.width / 2f
                    val steps = (hypot(b.x - a.x, b.y - a.y) * size * 2).toInt() + 1
                    for (step in 0..steps) {
                        val x = a.x + (b.x - a.x) * step / steps
                        val y = a.y + (b.y - a.y) * step / steps
                        for (py in span(y - reach, y + reach)) for (px in span(x - reach, x + reach)) {
                            if (hypot((px + 0.5f) / size - x, (py + 0.5f) / size - y) <= reach) pixels[py * size + px] = mark.color
                        }
                    }
                }
            } else {
                val points = mark.points
                for (py in span(points.minOf { it.y }, points.maxOf { it.y })) for (px in span(points.minOf { it.x }, points.maxOf { it.x })) {
                    val x = (px + 0.5f) / size
                    val y = (py + 0.5f) / size
                    var inside = false
                    for (index in points.indices) {
                        val a = points[index]
                        val b = points[(index + 1) % points.size]
                        if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside
                    }
                    if (inside) pixels[py * size + px] = mark.color
                }
            }
        }
        return pixels
    }

    private fun solved(kind: WarmupKind, layout: WarmupLayout): WarmupWork {
        val marks = warmupDemo(kind, layout)
        val strokes = marks.filter { it.width > 0f }.map { mark -> FloatArray(mark.points.size * 2) { if (it % 2 == 0) mark.points[it / 2].x else mark.points[it / 2].y } }
        return WarmupWork(strokes, paint(marks), size, size, layout)
    }

    @Test
    fun everyDemoPassesItsOwnExerciseAtEveryLevel() {
        val failed = ArrayList<String>()
        WarmupKind.entries.forEach { kind ->
            for (level in 1..3) for (seed in listOf(7, 21, 58, 101)) {
                val work = solved(kind, WarmupLayout(seed, level))
                val score = warmupScore(kind, work)
                if (score == null || score < PASSING_SCORE) failed += "$kind level $level seed $seed: $score, ${warmupFeedback(kind, work)}"
            }
        }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    @Test
    fun blankPaperHasNoScore() {
        WarmupKind.entries.forEach { kind ->
            val blank = if (kind in listOf(WarmupKind.SPHERE_LIGHT, WarmupKind.CUBE_SHADOW, WarmupKind.WARM_COOL, WarmupKind.HUE_SHIFT)) 0xFFC6C5C3.toInt() else -1
            assertNull("$kind", warmupScore(kind, WarmupWork(emptyList(), IntArray(size * size) { blank }, size, size, WarmupLayout(7))))
        }
    }

    @Test
    fun oneGoodLineIsNotAFinishedPage() {
        val layout = WarmupLayout(7)
        val whole = solved(WarmupKind.STRAIGHT_LINES, layout)
        val one = WarmupWork(whole.strokes.take(1), whole.pixels, size, size, layout)
        assertTrue(warmupScore(WarmupKind.STRAIGHT_LINES, one)!! < 60)
    }

    @Test
    fun flatWrapsScoreLowAndAskForMoreCurve() {
        val layout = WarmupLayout(7)
        val flat = warmupDemo(WarmupKind.WRAP, layout).map { mark -> mark.points.first().let { a -> mark.points.last().let { b -> FloatArray(24) { if (it % 2 == 0) a.x + (b.x - a.x) * (it / 2) / 11f else a.y + (b.y - a.y) * (it / 2) / 11f } } } }
        val review = warmupReview(WarmupKind.WRAP, WarmupWork(flat, IntArray(size * size) { -1 }, size, size, layout))
        assertTrue(review.text, review.score!! < PASSING_SCORE && review.text.contains("too flat"))
        assertEquals("Curve this more", review.marks.first().label)
    }

    @Test
    fun aPaleMatchAsksForADarkerColor() {
        val layout = WarmupLayout(7)
        val pale = warmupDemo(WarmupKind.COLOR_MATCH, layout).map { DemoMark(it.points, 0xFFFFE9E9.toInt()) }
        val review = warmupReview(WarmupKind.COLOR_MATCH, WarmupWork(emptyList(), paint(pale), size, size, layout))
        assertTrue(review.text, review.score!! < 50 && review.text.contains("too light"))
    }

    @Test
    fun passedExercisesGiveWayToOpenOnes() {
        val values = WARMUPS.filter { it.topic == "Values" }
        val left = values.last().kind
        for (day in 0..5) assertEquals(left, warmupFor("Values", day) { it != left }.kind)
        assertEquals("Values", warmupFor("Values", 2) { true }.topic)
    }
}
