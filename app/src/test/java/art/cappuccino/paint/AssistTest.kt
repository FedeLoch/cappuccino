package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistTest {
    private val grid = floatArrayOf(0f, (Math.PI / 2).toFloat())

    @Test
    fun aStrokeFollowsTheNearestGuideLine() {
        assertEquals(0f, assistAngle(grid, 10f, 2f)!!, 1e-4f)
        // Heading left still follows the horizontal line.
        assertEquals(0f, assistAngle(grid, -10f, 1f)!!, 1e-4f)
        assertEquals((Math.PI / 2).toFloat(), assistAngle(grid, 1f, -9f)!!, 1e-4f)
    }

    @Test
    fun withNoGuidesItDrawsFreely() {
        assertNull(assistAngle(floatArrayOf(), 3f, 4f))
    }
}
