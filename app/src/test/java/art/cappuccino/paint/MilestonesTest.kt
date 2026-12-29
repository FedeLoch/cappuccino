package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class MilestonesTest {
    @Test
    fun milestonesAreNeverClearedAway() {
        val kept = (1L..20L).map { it to (it == 1L || it == 5L) }
        assertEquals((2L..8L).filter { it != 5L }.reversed(), versionsToDrop(kept, 12))
        assertEquals(emptyList<Long>(), versionsToDrop(kept.take(6), 12))
    }

    @Test
    fun theSmallViewAveragesEachBlock() {
        // One black pixel in a white 2 by 2 block leaves three quarters of the light.
        val pixels = ByteBuffer.wrap(ByteArray(2 * 2 * 2 * 4) { if (it < 4) 0 else -1 })
        val small = averagedDown(pixels, 2, 1, 2)
        assertEquals(191, small.get(0).toInt() and 0xFF)
        assertEquals(255, small.get(4).toInt() and 0xFF)
    }
}
