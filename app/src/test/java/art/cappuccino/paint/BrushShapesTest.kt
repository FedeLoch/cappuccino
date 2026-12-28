package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushShapesTest {
    private fun at(tip: ByteArray, x: Int, y: Int) = tip[y * BRUSH_TIP_SIZE + x].toInt() and 0xFF

    @Test
    fun everyShapeFillsItsMiddleAndLeavesTheCornersClear() {
        BRUSH_SHAPES.drop(1).filter { it != "Bristles" }.forEach { shape ->
            val tip = shapeTip(shape, 0f)
            assertEquals(shape, 255, at(tip, 64, 64))
            assertEquals(shape, 0, at(tip, 2, 2))
        }
    }

    @Test
    fun shapesDifferWhereTheyShould() {
        // A square reaches its corners' direction; a circle doesn't.
        assertTrue(at(shapeTip("Square", 0f), 64 + 40, 64 + 40) > 200)
        assertEquals(0, at(shapeTip("Round", 0f), 64 + 40, 64 + 40))
        // A flat tip is wide but thin.
        assertTrue(at(shapeTip("Flat", 0f), 64 + 45, 64) > 200)
        assertEquals(0, at(shapeTip("Flat", 0f), 64, 64 + 30))
        // Softness blurs the edge.
        assertTrue(at(shapeTip("Round", 1f), 64 + 50, 64) in 1..254)
    }
}
