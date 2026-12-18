package de.tomkainz.sonoslive

import de.tomkainz.sonoslive.HomeBlock.APPS
import de.tomkainz.sonoslive.HomeBlock.NOW
import de.tomkainz.sonoslive.HomeBlock.OUTPUTS
import de.tomkainz.sonoslive.HomeBlock.SLEEP
import de.tomkainz.sonoslive.HomeBlock.SOUND
import de.tomkainz.sonoslive.HomeBlock.SOURCES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {

    @Test
    fun `never saved is the page as it comes`() {
        assertEquals(HomeLayout.DEFAULT, HomeLayout.parse(null))
    }

    @Test
    fun `empty stays empty`() {
        assertTrue(HomeLayout.parse("").isEmpty())
    }

    @Test
    fun `what was written is read back`() {
        val shown = listOf(SOUND, NOW, SLEEP)
        assertEquals(shown, HomeLayout.parse(HomeLayout.write(shown)))
    }

    @Test
    fun `unknown names and doubles are left out`() {
        assertEquals(listOf(SOUND, NOW), HomeLayout.parse("SOUND,WIDGET_FROM_LATER, NOW,SOUND,"))
    }

    @Test
    fun `hidden is the rest`() {
        val hidden = HomeLayout.hidden(HomeLayout.DEFAULT)
        assertTrue(SLEEP in hidden)
        assertTrue(hidden.none { it in HomeLayout.DEFAULT })
        assertEquals(HomeBlock.entries.size, hidden.size + HomeLayout.DEFAULT.size)
    }

    @Test
    fun `move down and up`() {
        val list = listOf(NOW, APPS, SOURCES, OUTPUTS)
        assertEquals(listOf(APPS, SOURCES, NOW, OUTPUTS), HomeLayout.move(list, 0, 2))
        assertEquals(listOf(OUTPUTS, NOW, APPS, SOURCES), HomeLayout.move(list, 3, 0))
        assertEquals(list, HomeLayout.move(list, 1, 1))
        assertEquals(list, HomeLayout.move(list, 1, 7))
        assertEquals(list, HomeLayout.move(list, -1, 2))
    }

    @Test
    fun `a dragged row lands on the nearest place and not outside`() {
        assertEquals(1, HomeLayout.target(1, 30f, 100f, 5))
        assertEquals(2, HomeLayout.target(1, 60f, 100f, 5))
        assertEquals(0, HomeLayout.target(1, -70f, 100f, 5))
        assertEquals(4, HomeLayout.target(1, 900f, 100f, 5))
        assertEquals(0, HomeLayout.target(1, -900f, 100f, 5))
        assertEquals(1, HomeLayout.target(1, 60f, 0f, 5))
    }

    @Test
    fun `the rows between make room`() {
        // Row 1 hovers over place 3: rows 2 and 3 step up.
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { HomeLayout.shift(it, 1, 3) })
        // Row 3 hovers over place 0: rows 0 to 2 step down.
        assertEquals(listOf(1, 1, 1, 0, 0), (0..4).map { HomeLayout.shift(it, 3, 0) })
        assertEquals(listOf(0, 0, 0, 0, 0), (0..4).map { HomeLayout.shift(it, 2, 2) })
    }
}
