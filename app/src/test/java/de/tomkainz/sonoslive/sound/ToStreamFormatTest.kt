package de.tomkainz.sonoslive.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ToStreamFormatTest {

    private fun sample(bytes: ByteArray, index: Int): Int =
        (bytes[index * 2].toInt() and 0xFF) or (bytes[index * 2 + 1].toInt() shl 8)

    /** Converts in pieces of [piece] frames, as a decoder delivers them. */
    private fun run(rate: Int, channels: Int, input: FloatArray, piece: Int = 1152): ByteArray {
        val convert = ToStreamFormat(rate, channels)
        val out = java.io.ByteArrayOutputStream()
        val frames = input.size / channels
        var at = 0
        while (at < frames) {
            val n = minOf(piece, frames - at)
            val part = input.copyOfRange(at * channels, (at + n) * channels)
            val bytes = ByteArray(convert.room(n))
            out.write(bytes, 0, convert.convert(part, n, bytes))
            at += n
        }
        return out.toByteArray()
    }

    private fun tone(rate: Int, hz: Double, seconds: Double, channels: Int): FloatArray {
        val frames = (rate * seconds).toInt()
        return FloatArray(frames * channels) { i -> (0.5 * sin(2 * PI * hz * (i / channels) / rate)).toFloat() }
    }

    /** The tone's pitch, from where the left channel crosses zero upwards. */
    private fun pitch(bytes: ByteArray): Double {
        val frames = bytes.size / 4
        var first = -1
        var last = -1
        var count = 0
        for (f in 1 until frames) {
            if (sample(bytes, (f - 1) * 2) < 0 && sample(bytes, f * 2) >= 0) {
                if (first < 0) first = f
                last = f
                count++
            }
        }
        return (count - 1) * 48000.0 / (last - first)
    }

    @Test
    fun atTheStreamsRateTheSamplesPassAsTheyAre() {
        val input = FloatArray(2000) { ((it * 37 % 2001) - 1000) / 32768f }
        val out = run(48000, 2, input, piece = 333)
        // Two frames are held back for the curve.
        val frames = out.size / 4
        assertEquals(1000, frames)
        for (f in 3 until frames) {
            assertEquals(((f - 2) * 2 * 37 % 2001) - 1000, sample(out, f * 2))
            assertEquals((((f - 2) * 2 + 1) * 37 % 2001) - 1000, sample(out, f * 2 + 1))
        }
    }

    @Test
    fun aCdsRateBecomesTheStreamsWithoutChangingThePitchOrTheLength() {
        val out = run(44100, 2, tone(44100, 1000.0, 2.0, 2))
        assertEquals(96000.0, out.size / 4.0, 4.0)
        assertEquals(1000.0, pitch(out), 0.5)
    }

    @Test
    fun aHighRateBecomesTheStreams() {
        val out = run(96000, 2, tone(96000, 440.0, 1.0, 2), piece = 4096)
        assertEquals(48000.0, out.size / 4.0, 4.0)
        assertEquals(440.0, pitch(out), 0.5)
    }

    @Test
    fun oneChannelPlaysOnBothSides() {
        val out = run(22050, 1, tone(22050, 300.0, 1.0, 1))
        assertEquals(48000.0, out.size / 4.0, 4.0)
        for (f in 0 until out.size / 4) assertEquals(sample(out, f * 2), sample(out, f * 2 + 1))
        assertEquals(300.0, pitch(out), 0.5)
    }

    @Test
    fun ofSixChannelsTheFirstTwoAreTaken() {
        val frames = 4800
        val input = FloatArray(frames * 6) { i -> if (i % 6 == 0) 0.25f else if (i % 6 == 1) -0.25f else 0.9f }
        val out = run(48000, 6, input)
        for (f in 3 until out.size / 4) {
            assertEquals(8192, sample(out, f * 2))
            assertEquals(-8192, sample(out, f * 2 + 1))
        }
    }

    @Test
    fun theLevelStaysAndNothingClips() {
        val out = run(44100, 2, tone(44100, 1000.0, 1.0, 2).map { it * 2f }.toFloatArray())
        var peak = 0
        for (i in 0 until out.size / 2) peak = maxOf(peak, abs(sample(out, i)))
        assertTrue("peak $peak", peak in 32000..32767)
    }
}
