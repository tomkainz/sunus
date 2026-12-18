package de.tomkainz.sonoslive.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PingEarTest {
    /** What the phone records of [seconds] of pings in a room like [spec], with music until the speaker gets to the silence. */
    private fun heard(spec: String, seconds: Double, near: Boolean = false, musicMs: Int = 0): Int {
        val signal = TestSignal(seconds)
        val room = SimulatedRoom(spec).also { it.near = near }
        val ear = PingEar()
        var pings = 0
        val random = java.util.Random(3)
        val music = ShortArray(48 * musicMs) { (random.nextGaussian() * 3000 * (1 + kotlin.math.sin(it / 9000.0))).toInt().coerceIn(-32768, 32767).toShort() }
        pings += ear.feed(music, music.size)
        while (!signal.finished) {
            val block = room.hear(signal.render(3840))
            pings += ear.feed(block, block.size)
        }
        return pings
    }

    @Test
    fun everyPingIsNoticedOnce() {
        assertEquals(12, heard("noise=-60;gain=-8;hp=70", TestSignal.SPEAKER_S, near = true))
        assertEquals(44, heard("noise=-60;gain=-8;hp=70;peak=120:8:3;peak=900:-9:2;wander=800:6:2", TestSignal.ROOM_S))
    }

    @Test
    fun aSpeakerThatPlaysLateChangesNothing() {
        assertEquals(12, heard("noise=-60;gain=-8;hp=70", TestSignal.SPEAKER_S, near = true, musicMs = 2800))
    }

    @Test
    fun aRoomWithoutPingsShowsNone() {
        // Far too quiet to be measured: the pings drown in the noise of the room.
        assertTrue(heard("noise=-40;gain=-45;hp=70", TestSignal.ROOM_S) <= 1)
    }
}
