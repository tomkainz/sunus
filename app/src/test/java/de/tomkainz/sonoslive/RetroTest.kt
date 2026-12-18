package de.tomkainz.sonoslive

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RetroTest {
    private fun at(degrees: Float) = Pair(cos(degrees * PI / 180).toFloat() * 80, sin(degrees * PI / 180).toFloat() * 80)

    /** All the steps of a way around the wheel, with [ms] for each degree. */
    private fun turn(from: Int, to: Int, ms: Int, count: Int = 0): Int {
        val wheel = WheelTurn()
        val (x, y) = at(from.toFloat())
        wheel.begin(x, y, 0)
        var steps = 0
        var time = 0L
        for (d in if (to > from) from..to else from downTo to) {
            time += ms
            val (a, b) = at(d.toFloat())
            steps += wheel.move(a, b, time, count)
        }
        return steps
    }

    @Test
    fun aWholeTurnIsTwentySteps() {
        assertTrue(turn(-90, 271, 5) in 19..20)
        assertTrue(turn(270, -91, 5) in -20..-19)
    }

    /** At the left side the angle jumps; the steps must not. */
    @Test
    fun theJumpAtTheLeftIsNotSeen() {
        assertEquals(2, turn(160, 198, 5))
        assertEquals(-2, turn(200, 162, 5))
    }

    @Test
    fun onlyLongListsRunFaster() {
        assertTrue(turn(0, 361, 1, 10) in 19..20)
        assertTrue(turn(0, 361, 1, 2000) > 200)
        assertTrue(turn(0, 361, 8, 2000) in 19..20)
    }

    @Test
    fun zonesOfTheWheel() {
        assertEquals(WheelZone.CENTRE, wheelZone(10f, -10f, 100f))
        assertEquals(WheelZone.TOP, wheelZone(5f, -80f, 100f))
        assertEquals(WheelZone.BOTTOM, wheelZone(5f, 80f, 100f))
        assertEquals(WheelZone.LEFT, wheelZone(-80f, 5f, 100f))
        assertEquals(WheelZone.RIGHT, wheelZone(80f, 5f, 100f))
        assertNull(wheelZone(90f, 90f, 100f))
    }

    @Test
    fun theListFollowsWhatIsChosen() {
        assertEquals(0, listTop(0, 5, 6, 20))
        assertEquals(1, listTop(0, 6, 6, 20))
        assertEquals(4, listTop(9, 4, 6, 20))
        assertEquals(14, listTop(0, 19, 6, 20))
        // Shorter than the display, or shorter than it was.
        assertEquals(0, listTop(3, 1, 6, 4))
        assertEquals(0, listTop(0, 0, 6, 0))
    }

    @Test
    fun placesAreKept() {
        val place = RetroPlace(RetroScreen.ARTIST, "A|B & C", 4, 2)
        assertEquals(place, RetroPlace.read(place.write()))
        assertNull(RetroPlace.read("NOTHING|0|0|"))
        assertNull(RetroPlace.read(""))
    }

    /** From afar the dots are as dark as the picture, and on a shining display the light is the ink. */
    @Test
    fun dotsKeepTheGreys() {
        val ramp = FloatArray(64 * 64) { (it % 64) / 63f }
        val ink = dots(ramp, 64, negative = false)
        fun share(columns: IntRange) = ink.indices.count { ink[it] && it % 64 in columns } / (64f * columns.count())
        assertTrue(share(0..7) > 0.9f)
        assertEquals(0.5f, share(28..35), 0.08f)
        assertTrue(share(56..63) < 0.1f)
        val light = dots(ramp, 64, negative = true)
        assertTrue(ink.indices.all { ink[it] != light[it] })
        // One even grey: no crash, whatever comes out.
        dots(FloatArray(64 * 64) { 0.4f }, 64, negative = false)
    }
}
