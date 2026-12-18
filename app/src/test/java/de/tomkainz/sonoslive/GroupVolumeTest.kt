package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupVolumeTest {

    private val living = Speaker("Living", "1.1.1.1", "A", "Play:1")
    private val kitchen = Speaker("Kitchen", "1.1.1.2", "B", "Play:1")
    private val cast = Speaker("Desk", "1.1.1.3", "C", "Nest", SpeakerProtocol.CAST)

    @Test
    fun `down to silence and up to full`() {
        val v = mapOf("A" to 20, "B" to 40)
        assertEquals(mapOf("A" to 0, "B" to 0), GroupVolume.spread(v, 0))
        assertEquals(mapOf("A" to 100, "B" to 100), GroupVolume.spread(v, 100))
        assertEquals(v, GroupVolume.spread(v, 30))
    }

    @Test
    fun `the balance stays on the way down`() {
        assertEquals(mapOf("A" to 10, "B" to 20), GroupVolume.spread(mapOf("A" to 20, "B" to 40), 15))
    }

    @Test
    fun `the average is what was asked for`() {
        val v = mapOf("A" to 3, "B" to 55, "C" to 90)
        for (to in 0..100) assertEquals(to.toDouble(), GroupVolume.spread(v, to).values.average(), 0.7)
    }

    @Test
    fun `all silent come up together`() {
        assertEquals(mapOf("A" to 25, "B" to 25), GroupVolume.spread(mapOf("A" to 0, "B" to 0), 25))
        assertEquals(mapOf("A" to 50), GroupVolume.spread(mapOf("A" to 100), 50))
    }

    @Test
    fun `one number for all`() {
        assertEquals(30, GroupVolume.level(listOf(20, 40)))
        assertNull(GroupVolume.level(emptyList()))
    }

    @Test
    fun `everyone who plays counts once`() {
        val rooms = listOf(
            SonosRoom("A", "Living", "1.1.1.1", "A"), SonosRoom("B", "Kitchen", "1.1.1.2", "A"),
            SonosRoom("D", "Bath", "1.1.1.4", "A"), SonosRoom("E", "Attic", "1.1.1.5", "E")
        )
        val members = GroupVolume.members(living, 20, listOf(kitchen, cast), mapOf("B" to 30), rooms, mapOf("B" to 31, "D" to 12))
        assertEquals(
            listOf(VolumeMember("A", "Living", 20), VolumeMember("B", "Kitchen", 30), VolumeMember("C", "Desk", null), VolumeMember("D", "Bath", 12)),
            members
        )
    }

    @Test
    fun `alone without rooms`() {
        assertEquals(listOf(VolumeMember("C", "Desk", 7)), GroupVolume.members(cast, 7, emptyList(), emptyMap(), emptyList(), emptyMap()))
    }
}
