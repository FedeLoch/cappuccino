package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CurvesTest {
    @Test
    fun aStraightCurveChangesNothing() {
        val table = curveTable(straightCurve())
        for (step in 0..255) assertEquals(step, table[step])
    }

    @Test
    fun aRaisedMiddleBrightensWithoutOvershooting() {
        val table = curveTable(listOf(floatArrayOf(0f, 0f), floatArrayOf(0.5f, 0.7f), floatArrayOf(1f, 1f)))
        assertEquals(179f, table[128].toFloat(), 2f)
        assertTrue((1..255).all { table[it] >= table[it - 1] })
        assertEquals(0, table[0])
        assertEquals(255, table[255])
    }

    @Test
    fun theEngineTableHoldsEachChannel() {
        val darkRed = listOf(floatArrayOf(0f, 0f), floatArrayOf(1f, 0.5f))
        val bytes = curvesBytes(listOf(straightCurve(), darkRed, straightCurve(), straightCurve()))
        assertEquals(128, bytes[255 * 4].toInt() and 0xFF)
        assertEquals(255, bytes[255 * 4 + 3].toInt() and 0xFF)
    }
}
