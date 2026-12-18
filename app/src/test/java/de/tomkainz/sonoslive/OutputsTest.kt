package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who gets the stream and who plays along with whom, when several speakers are chosen. */
class OutputsTest {

    private fun sonos(n: Int) = Speaker("Sonos $n", "10.0.0.$n", "RINCON_$n", "Sonos Play:1")
    private val homepod = Speaker("HomePod", "10.0.0.50", "airplay-50", "HomePod", SpeakerProtocol.AIRPLAY, "7000")
    private val cast = Speaker("Nest", "10.0.0.60", "cast-60", "Nest Mini", SpeakerProtocol.CAST, "8009")

    @Test
    fun theFirstSonosGetsTheStreamAndTheOthersJoinItsGroup() {
        val leader = ExtraOutputs.sonosLeader(sonos(1), listOf(homepod, sonos(2), sonos(3)))
        assertEquals("RINCON_1", leader?.udn)
        assertFalse(ExtraOutputs.follows(sonos(1), leader))
        assertTrue(ExtraOutputs.follows(sonos(2), leader))
        assertTrue(ExtraOutputs.follows(sonos(3), leader))
        assertFalse(ExtraOutputs.follows(homepod, leader))
    }

    @Test
    fun withAnotherMakeAsTheMainSpeakerTheFirstSonosThatPlaysAlongLeads() {
        val leader = ExtraOutputs.sonosLeader(homepod, listOf(cast, sonos(2), sonos(3)))
        assertEquals("RINCON_2", leader?.udn)
        assertFalse(ExtraOutputs.follows(sonos(2), leader))
        assertTrue(ExtraOutputs.follows(sonos(3), leader))
    }

    @Test
    fun twoAirPlayReceiversOnOneAddressAreTwoSpeakers() {
        val first = Speaker("Bad", "10.0.0.9", "airplay:1", "ShairportSync", SpeakerProtocol.AIRPLAY, "7000")
        val second = Speaker("Flur", "10.0.0.9", "airplay:2", "ShairportSync", SpeakerProtocol.AIRPLAY, "7001")
        assertEquals(listOf("Bad", "Flur"), Discovery.merge(listOf(first, second)).map { it.room })
        // The usual two ports of one device are still one speaker with two ways in.
        val classic = Speaker("Bad", "10.0.0.9", "airplay:1b", "ShairportSync", SpeakerProtocol.AIRPLAY, "5000")
        assertEquals(1, Discovery.merge(listOf(first, classic)).size)
    }

    @Test
    fun withoutASonosNobodyFollows() {
        assertNull(ExtraOutputs.sonosLeader(homepod, listOf(cast)))
        assertFalse(ExtraOutputs.follows(cast, null))
        assertFalse(ExtraOutputs.follows(sonos(1), null))
    }

    @Test
    fun aSpeakerIsStartedAnewWhenItsDelayOrItsLeaderChanges() {
        val leader = sonos(1)
        assertEquals(ExtraOutputs.plan(homepod, leader, 120), ExtraOutputs.plan(homepod, leader, 120))
        assertNotEquals(ExtraOutputs.plan(homepod, leader, 120), ExtraOutputs.plan(homepod, leader, 130))
        // A Sonos in the group is fed by its leader: a delay of its own changes nothing.
        assertEquals(ExtraOutputs.plan(sonos(2), leader, 0), ExtraOutputs.plan(sonos(2), leader, 500))
        assertNotEquals(ExtraOutputs.plan(sonos(2), leader, 0), ExtraOutputs.plan(sonos(2), sonos(3), 0))
        // Without its leader it gets a stream of its own.
        assertNotEquals(ExtraOutputs.plan(sonos(2), leader, 0), ExtraOutputs.plan(sonos(2), null, 0))
    }
}
