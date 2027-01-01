package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colors of sketchbook covers. The web version has the same tests in covers.test.mjs. */
class CoversTest {
    private fun rgb(color: Int) = 0xFF000000.toInt() or color

    @Test
    fun theColorsThatComeWithTheAppStayAsTheyWere() {
        for (color in 0 until 14) assertEquals(SKETCHBOOK_COLORS[color % SKETCHBOOK_COLORS.size], coverColors(color))
    }

    @Test
    fun aColorOfYourOwnComesBackWithASpineInItsShade() {
        assertEquals(rgb(0xC86432) to rgb(0x8C4623), coverColors(ownCover(rgb(0xC86432))))
        assertEquals(rgb(0x000000) to rgb(0x404040), coverColors(ownCover(rgb(0x000000))))
        assertEquals(rgb(0xFFFFFF) to rgb(0xB3B3B3), coverColors(ownCover(rgb(0xFFFFFF))))
    }

    @Test
    fun versionsFromBeforeOwnColorsCanStillReadThem() {
        for (color in listOf(0x000000, 0xFFFFFF, 0x123456)) assertTrue(ownCover(rgb(color)) > 0)
    }

    @Test
    fun onlyNearlyWhiteCoversNeedAnEdge() {
        assertTrue(isPaleCover(ownCover(rgb(0xF1EFE8))))
        assertFalse(isPaleCover(ownCover(rgb(0xF1EF20))))
        assertFalse(isPaleCover(0))
    }
}
