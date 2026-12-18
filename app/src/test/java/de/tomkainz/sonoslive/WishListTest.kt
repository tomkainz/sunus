package de.tomkainz.sonoslive

import de.tomkainz.sonoslive.WishList.Answer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WishListTest {

    private val list = WishList()
    private val ids get() = list.list.map { it.id }

    @Test
    fun `first come first served`() {
        list.add(1, "a", 3); list.add(2, "b", 3); list.add(3, "a", 3)
        assertEquals(listOf(1L, 2L, 3L), ids)
        assertEquals(1L, list.next()?.id)
        assertEquals(listOf(2L, 3L), ids)
    }

    @Test
    fun `the same title again is a vote and moves it up`() {
        list.add(1, "a", 3); list.add(2, "b", 3)
        assertEquals(Answer.VOTED, list.add(2, "c", 3))
        assertEquals(listOf(2L, 1L), ids)
        assertEquals(Answer.ALREADY, list.add(2, "c", 3))
        assertEquals(2, list.list.first().votes.size)
    }

    @Test
    fun `one guest cannot fill the list`() {
        assertEquals(Answer.ADDED, list.add(1, "a", 2))
        assertEquals(Answer.ADDED, list.add(2, "a", 2))
        assertEquals(Answer.TOO_MANY, list.add(3, "a", 2))
        assertEquals(Answer.ADDED, list.add(3, "b", 2))
        // One has been played: room for another.
        list.next()
        assertEquals(Answer.ADDED, list.add(4, "a", 2))
        // 0 is no limit, and nobody gets beyond the list's own.
        for (i in 10L until 10L + WishList.MOST) list.add(i, "c", 0)
        assertEquals(WishList.MOST, ids.size)
        assertEquals(Answer.FULL, list.add(999, "d", 0))
    }

    @Test
    fun `a vote can be taken back`() {
        list.add(1, "a", 3); list.add(2, "b", 3)
        list.vote(2, "a")
        assertEquals(listOf(2L, 1L), ids)
        list.vote(2, "a"); list.vote(2, "b")
        assertEquals(listOf(1L, 2L), ids)
        list.vote(77, "a")
    }

    @Test
    fun `the host has the last word`() {
        for (i in 1L..3L) list.add(i, "g$i", 3)
        list.vote(1, "x")
        list.front(3)
        assertEquals(listOf(3L, 1L, 2L), ids)
        list.front(2)
        assertEquals(listOf(2L, 1L, 3L), ids)
        list.remove(1)
        list.next(); list.next()
        assertNull(list.next())
    }
}
