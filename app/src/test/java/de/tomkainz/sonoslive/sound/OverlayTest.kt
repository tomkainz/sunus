package de.tomkainz.sonoslive.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTest {

    private fun steady(frames: Int, value: Int) = ByteArray(frames * 4) { i -> (if (i % 2 == 0) value else value shr 8).toByte() }
    private fun sample(pcm: ByteArray, frame: Int) = ((pcm[frame * 4 + 1].toInt() shl 8) or (pcm[frame * 4].toInt() and 0xFF)).toShort().toInt()

    @Test
    fun `the music steps back and comes forward again`() {
        val over = Overlay(FloatArray(1000), duckDb = -20.0, fadeFrames = 500)
        val out = over.mix(steady(2000, 10_000))
        assertEquals(10_000, sample(out, 0))
        assertEquals(1000, sample(out, 700))
        assertTrue(sample(out, 1999) > 9900)
        assertTrue(over.finished)
        // Through: what comes in goes out, the very same array.
        val more = steady(10, 5)
        assertTrue(more === over.mix(more))
    }

    @Test
    fun `the message plays on both sides and the input stays untouched`() {
        val over = Overlay(FloatArray(100) { 0.5f }, fadeFrames = 10)
        val silence = ByteArray(200 * 4)
        val out = over.mix(silence)
        assertArrayEquals(ByteArray(200 * 4), silence)
        assertEquals(0, sample(out, 9))
        assertEquals(16384, sample(out, 10))
        assertEquals(16384, ((out[10 * 4 + 3].toInt() shl 8) or (out[10 * 4 + 2].toInt() and 0xFF)).toShort().toInt())
        assertEquals(0, sample(out, 110))
    }

    @Test
    fun `loud on loud stays within bounds`() {
        val over = Overlay(FloatArray(100) { 1f }, duckDb = 0.0, fadeFrames = 1)
        assertEquals(32767, sample(over.mix(steady(50, 30_000)), 20))
    }

    @Test
    fun `it goes on over several pieces`() {
        val over = Overlay(FloatArray(1000) { it / 1000f }, fadeFrames = 100)
        var last = -1
        repeat(12) { n ->
            assertFalse("finished before piece $n", over.finished)
            val out = over.mix(ByteArray(400))
            if (n in 1..10) sample(out, 99).let { assertTrue("$it after $last", it > last); last = it }
        }
        assertTrue(over.finished)
    }

    @Test
    fun `quiet words come out loud and without the silence around them`() {
        val rate = Overlay.RATE
        val heard = ShortArray(rate * 4) { i -> if (i in rate until 2 * rate) (600 * sin(2 * PI * 300 * i / rate)).toInt().toShort() else 0 }
        val voice = Overlay.voice(heard)!!
        assertTrue("${voice.size}", voice.size in rate..rate * 15 / 10)
        val peak = voice.maxOf { abs(it) }
        assertTrue("$peak", peak in 0.2f..0.95f)
    }

    @Test
    fun `nothing said is nothing to play`() {
        assertNull(Overlay.voice(ShortArray(48_000)))
        assertNull(Overlay.voice(ShortArray(10)))
        assertNotNull(Overlay.voice(ShortArray(48_000) { if (it % 100 < 50) 3000 else -3000 }))
    }

    @Test
    fun `the gong neither clips nor clicks`() {
        val gong = Overlay.gong()
        assertTrue(gong.maxOf { abs(it) } in 0.2f..0.9f)
        assertTrue(abs(gong.first()) < 0.01f && abs(gong.last()) < 0.01f)
        assertTrue(gong.toList().zipWithNext().maxOf { (a, b) -> abs(a - b) } < 0.12f)
    }
}
