package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Test

class LayerDropTest {
    // Bottom first: 1 loose, 2 and 3 in group 7, 4 loose. Shown top first: 4, header 7, 3, 2, 1.
    private val order = listOf(1, 2, 3, 4)
    private val groups = mapOf(1 to 0, 2 to 7, 3 to 7, 4 to 0)

    private fun rowsWithout(id: Int, collapsed: Boolean = false) = listOfNotNull(
        ShownRow.Layer(4, 0).takeIf { id != 4 },
        ShownRow.Header(7, collapsed),
        ShownRow.Layer(3, 7).takeIf { id != 3 && !collapsed },
        ShownRow.Layer(2, 7).takeIf { id != 2 && !collapsed },
        ShownRow.Layer(1, 0).takeIf { id != 1 },
    )

    @Test
    fun aLayerDroppedUnderAHeaderJoinsTheGroupOnTop() {
        val (bottomFirst, group) = dropLayer(order, groups, 1, rowsWithout(1), 2)
        assertEquals(listOf(2, 3, 1, 4), bottomFirst)
        assertEquals(7, group)
    }

    @Test
    fun aLayerDroppedBetweenGroupLayersJoinsIt() {
        val (bottomFirst, group) = dropLayer(order, groups, 4, rowsWithout(4), 2)
        assertEquals(listOf(1, 2, 4, 3), bottomFirst)
        assertEquals(7, group)
    }

    @Test
    fun aGroupLayerDraggedOutLeavesTheGroup() {
        // Layer 3 dropped at the very top, above layer 4.
        val (top, topGroup) = dropLayer(order, groups, 3, rowsWithout(3), 0)
        assertEquals(listOf(1, 2, 4, 3), top)
        assertEquals(0, topGroup)
        // Layer 3 dropped under the group's last layer: below the group, on its own.
        val (under, underGroup) = dropLayer(order, groups, 3, rowsWithout(3), 3)
        assertEquals(listOf(1, 3, 2, 4), under)
        assertEquals(0, underGroup)
    }

    @Test
    fun aLayerDroppedUnderACollapsedGroupGoesBelowItWhole() {
        val (bottomFirst, group) = dropLayer(order, groups, 4, rowsWithout(4, collapsed = true), 1)
        assertEquals(listOf(1, 4, 2, 3), bottomFirst)
        assertEquals(0, group)
    }
}
