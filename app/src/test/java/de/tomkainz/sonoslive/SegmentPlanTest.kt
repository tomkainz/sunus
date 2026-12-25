package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a row of choices shares its width. */
class SegmentPlanTest {

    private fun plan(vararg need: Float, room: Float = 300f) = SegmentPlan.of(need.toList(), room, air = 12f, least = 0.5f)

    @Test
    fun equallyWideIfEveryNameFits() {
        val plan = plan(60f, 40f, 80f)
        assertEquals(listOf(100f, 100f, 100f), plan.widths)
        assertEquals(1f, plan.scale)
    }

    @Test
    fun aLongNameTakesFromTheShortOnes() {
        val plan = plan(110f, 40f, 40f)
        assertEquals(1f, plan.scale)
        assertTrue(plan.widths[0] >= 122f)
        assertEquals(300f, plan.widths.sum(), 0.01f)
    }

    @Test
    fun tooMuchForAllIsWrittenSmallerInOneSize() {
        val plan = plan(200f, 100f, 100f)
        assertEquals(264f / 400f, plan.scale, 0.001f)
        assertEquals(300f, plan.widths.sum(), 0.01f)
        assertEquals(200f * plan.scale + 12f, plan.widths[0], 0.01f)
    }

    @Test
    fun neverSmallerThanCanBeRead() {
        assertEquals(0.5f, plan(2000f, 2000f).scale)
        assertEquals(0, plan().widths.size)
    }
}
