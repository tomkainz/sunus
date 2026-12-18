package de.tomkainz.sonoslive.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Several AirPlay speakers in one stream: each must send the same sample for the same moment. */
class AirPlayInStepTest {

    private val rate = AirPlayStreamer.RATE

    /** The moment a speaker is told to play the stream's frame [frame], given when and where it anchored. */
    private fun playsAt(frame: Long, anchorNanos: Long, anchorTimestamp: Long, epochNanos: Long): Long {
        val due = AirPlayStreamer.dueAt(anchorNanos, epochNanos)
        val timestamp = (anchorTimestamp + (frame - due)) and 0xFFFFFFFFL
        return AirPlayStreamer.ntpAt(NtpClock.at(anchorNanos), anchorTimestamp, timestamp)
    }

    @Test
    fun twoSpeakersThatJoinedAtDifferentTimesPlayAFrameAtTheSameMoment() {
        val epoch = 1_000_000_000_000L
        // One joined 2 s into the stream, the other 37.123456789 s in, each with a random timestamp.
        val first = Triple(epoch + 2_000_000_000L, 0x12345678L, epoch)
        val second = Triple(epoch + 37_123_456_789L, 0xFFFFF000L, epoch)
        val oneFrame = (1L shl 32) / rate
        for (frame in listOf(40L * rate, 41L * rate + 17, 3600L * rate + 351)) {
            val a = playsAt(frame, first.first, first.second, epoch)
            val b = playsAt(frame, second.first, second.second, epoch)
            assertTrue("frame $frame: ${abs(a - b)} apart", abs(a - b) <= oneFrame)
        }
    }

    @Test
    fun aFrameIsSentTheLeadAfterItWentOut() {
        val epoch = 5_000_000_000L
        // Ten seconds in, the frame that is due is the one from 0.45 s before.
        val due = AirPlayStreamer.dueAt(epoch + 10_000_000_000L, epoch)
        assertEquals((10.0 - 0.45) * rate, due.toDouble(), 1.0)
        // Right at the start nothing is due yet.
        assertTrue(AirPlayStreamer.dueAt(epoch, epoch) < 0)
    }

    @Test
    fun streamFramesAreCountedAtTheSpeakersRate() {
        assertEquals(0L, AirPlayStreamer.resampledIndex(0))
        assertEquals(44100L, AirPlayStreamer.resampledIndex(48000))
        assertEquals(441L * 3600, AirPlayStreamer.resampledIndex(480L * 3600))
    }

    @Test
    fun aDelayIsTheSameSpanOnTheSpeakersClock() {
        assertEquals(0L, AirPlayStreamer.ntpSpan(0))
        assertEquals(1L shl 31, AirPlayStreamer.ntpSpan(500))
        assertEquals((1L shl 32) + (1L shl 30), AirPlayStreamer.ntpSpan(1250))
    }
}
