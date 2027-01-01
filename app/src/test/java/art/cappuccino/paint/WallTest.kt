package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The home screen's wall. The web version has the same tests in wall.test.mjs. */
class WallTest {
    private val shapes = listOf(1.5f, 1f, 0.66f, 1.78f, 1.5f, 0.7f, 1f, 1.5f, 2.2f, 0.56f, 1.33f, 1f)

    private fun some(count: Int, from: Int = 0) = List(count) { shapes[(it + from) % shapes.size] }

    @Test
    fun artworksStayOnTheWallAndNeverOverlap() {
        for (width in listOf(312f, 552f, 720f, 1032f, 1600f)) for (count in 1 until 30) {
            val wall = wallLayout(some(count, count), width)
            assertEquals(count, wall.tiles.size)
            wall.tiles.forEachIndexed { i, a ->
                val which = "$i of $count at $width"
                assertTrue("$which is off the wall", a.x >= 0f && a.x + a.width <= width + 0.1f && a.y + a.height <= wall.height + 0.1f)
                assertTrue("$which is too small", a.width > 40f && a.height > 40f)
                wall.tiles.drop(i + 1).forEach { b ->
                    val apart = a.x + a.width + WALL_GAP <= b.x + 0.1f || b.x + b.width + WALL_GAP <= a.x + 0.1f ||
                        a.y + a.height + WALL_GAP <= b.y + 0.1f || b.y + b.height + WALL_GAP <= a.y + 0.1f
                    assertTrue("$which touches another", apart)
                }
            }
        }
    }

    @Test
    fun theLatestArtworkIsTheBiggestAndLittleIsCropped() {
        val wall = wallLayout(some(12), 1032f)
        val first = wall.tiles.first()
        assertTrue(wall.tiles.drop(1).all { it.width * it.height < first.width * first.height })
        wall.tiles.forEachIndexed { i, tile -> assertTrue(tile.width / tile.height / shapes[i] in 0.7f..1.43f) }
    }

    @Test
    fun anOnlyArtworkLeavesRoomBesideIt() {
        assertNotNull(wallLayout(listOf(1.5f), 1032f).spare)
        assertNull(wallLayout(listOf(1.5f), 400f).spare)
        assertNull(wallLayout(listOf(1f, 1f), 1032f).spare)
        assertEquals(0f, wallLayout(emptyList(), 1032f).height)
    }

    @Test
    fun aSurpriseIsAlwaysAPlanThatReadsBack() {
        val random = Random(3)
        val plans = List(200) { ScenePlan.surprise(random) }
        plans.forEach { assertEquals(it, ScenePlan.from(it.text())) }
        assertEquals(SCENE_KINDS.indices.toSet(), plans.map { it.kind }.toSet())
    }
}
