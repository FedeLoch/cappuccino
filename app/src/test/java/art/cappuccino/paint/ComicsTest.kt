package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicsTest {
    private fun xs(points: FloatArray) = points.filterIndexed { i, _ -> i % 2 == 0 }
    private fun ys(points: FloatArray) = points.filterIndexed { i, _ -> i % 2 == 1 }

    @Test
    fun everyBalloonHoldsItsText() {
        for (kind in 1..CAPTION_BALLOON) {
            val body = balloonOutlines(kind, 0, 400f, 120f, 50f).single()
            // Along the text's own edges, the body reaches past them.
            for (i in body.indices step 2) assertTrue("kind $kind", kotlin.math.abs(body[i]) > 199f || kotlin.math.abs(body[i + 1]) > 59f)
        }
    }

    @Test
    fun tailsPointWhereAsked() {
        for (kind in 1..SHOUT_BALLOON) {
            val still = balloonOutlines(kind, 0, 400f, 120f, 50f).single()
            val shifts = (1..4).map { balloonShift(balloonOutlines(kind, it, 400f, 120f, 50f)) }
            assertTrue(shifts[0][1] > 0f && shifts[1][1] > 0f && shifts[2][1] < 0f && shifts[3][1] < 0f)
            val down = balloonOutlines(kind, 1, 400f, 120f, 50f).drop(1)
            assertTrue(down.maxOf { ys(it).max() } > ys(still).max())
            assertTrue(down.all { part -> xs(part).average() < 0 })
        }
    }

    @Test
    fun panelsStayOnThePageWithoutTouching() {
        for (page in COMIC_PAGES) {
            val panels = comicPanels(page, 2000, 3000)
            assertEquals(page.sumOf { it.second.size }, panels.size)
            assertTrue(panels.all { it[0] > 0f && it[1] > 0f && it[2] < 2000f && it[3] < 3000f && it[2] > it[0] && it[3] > it[1] })
            for (a in panels) for (b in panels) {
                if (a !== b) assertTrue(a[2] < b[0] || b[2] < a[0] || a[3] < b[1] || b[3] < a[1])
            }
        }
    }
}
