package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrushSlidersTest {
    @Test
    fun marksGoOnAndComeOff() {
        val one = toggleMark(emptyList(), 400)
        assertEquals(listOf(400), one)
        assertEquals(listOf(200, 400), toggleMark(one, 200))
        assertEquals("a value beside a mark takes it off", emptyList<Int>(), toggleMark(one, 404))
        val full = listOf(100, 300, 500, 700)
        assertEquals("a bar holds four marks", full, toggleMark(full, 900))
    }

    @Test
    fun theNearestMarkWithinReachIsFound() {
        assertEquals(500, markNear(listOf(460, 500), 490f, 25))
        assertNull(markNear(listOf(460, 500), 560f, 25))
        assertNull(markNear(emptyList(), 0f, 25))
    }

    @Test
    fun savedMarksSurviveBadText() {
        assertEquals(emptyList<Int>(), readMarks(null))
        assertEquals(listOf(0, 250, 1000), readMarks("250,oops,4000,-3,250"))
    }
}
