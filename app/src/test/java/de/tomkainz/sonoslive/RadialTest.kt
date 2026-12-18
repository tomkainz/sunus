package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class RadialTest {

    // The arc is higher than wide.
    private val wide = 400f
    private val high = 600f

    /** A finger exactly on item [i]. */
    private fun on(i: Int, count: Int, at: Float = 1f): Int {
        val a = Math.toRadians(Radial.angle(i, count).toDouble())
        return Radial.pick((wide * at * cos(a)).toFloat(), (-high * at * sin(a)).toFloat(), wide, high, count)
    }

    @Test
    fun theFirstItemIsOnTheLeftAndTheLastOnTheRight() {
        assertEquals(180f, Radial.angle(0, 8), 0.001f)
        assertEquals(0f, Radial.angle(7, 8), 0.001f)
        assertEquals(90f, Radial.angle(0, 1), 0.001f)
    }

    @Test
    fun aFingerOnAnItemPicksIt() {
        for (count in 1..9) for (i in 0 until count) assertEquals("item $i of $count", i, on(i, count))
    }

    @Test
    fun aFingerShortOfAnItemOrPastItStillPicksIt() {
        for (i in 0 until 8) {
            assertEquals(i, on(i, 8, at = 0.6f))
            assertEquals(i, on(i, 8, at = 1.5f))
        }
    }

    @Test
    fun onTheButtonNothingIsPicked() {
        assertEquals(-1, Radial.pick(0f, 0f, wide, high, 8))
        assertEquals(-1, Radial.pick(60f, -80f, wide, high, 8))
    }

    @Test
    fun farAwayOrUnderTheButtonNothingIsPicked() {
        assertEquals(-1, Radial.pick(0f, -high * 2f, wide, high, 8))
        assertEquals(-1, Radial.pick(0f, high, wide, high, 8))
        assertEquals(-1, Radial.pick(-wide * 0.5f, high * 0.8f, wide, high, 8))
    }

    @Test
    fun aLittleUnderTheLevelOfTheButtonMeansTheOutermostItems() {
        assertEquals(0, Radial.pick(-wide, high * 0.2f, wide, high, 8))
        assertEquals(7, Radial.pick(wide, high * 0.2f, wide, high, 8))
    }

    @Test
    fun withoutItemsNothingIsPicked() {
        assertEquals(-1, Radial.pick(0f, -high, wide, high, 0))
    }
}
