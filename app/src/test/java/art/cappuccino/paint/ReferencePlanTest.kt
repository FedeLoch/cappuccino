package art.cappuccino.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class ReferencePlanTest {
    @Test
    fun theDiceLeavesWhatYouKeep() {
        val plan = ScenePlan(kind = 5, fantasy = 0.4f)
        val rolled = plan.rolled(listOf(true, false, true, false), Random(3))
        assertEquals(plan.seeds[0], rolled.seeds[0])
        assertEquals(plan.seeds[2], rolled.seeds[2])
        assertNotEquals(plan.seeds[1], rolled.seeds[1])
        assertNotEquals(plan.seeds[3], rolled.seeds[3])
        assertEquals(plan.copy(seeds = rolled.seeds), rolled)
    }

    @Test
    fun savedPlansReadBackAndBadOnesStartOver() {
        val plan = ScenePlan(7, listOf(999_999, 1, 20, 300), 0.25f, 1f, 0.6f)
        assertEquals(plan, ScenePlan.from(plan.text()))
        val typed = ScenePlan(9, type = 4)
        assertEquals(typed, ScenePlan.from(typed.text()))
        // Saved before kinds had types.
        assertEquals(plan, ScenePlan.from(plan.text().substringBeforeLast(" ")))
        for (bad in listOf(null, "", "1 2 3", "99 1 1 1 1 0 0 0", "0 a 1 1 1 0 0 0", "0 1 1 1 1 NaN 0 0")) {
            assertEquals(ScenePlan(), ScenePlan.from(bad))
        }
    }
}
