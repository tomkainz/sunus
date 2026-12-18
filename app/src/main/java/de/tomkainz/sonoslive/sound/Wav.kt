package de.tomkainz.sonoslive.sound

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A sound file as Android's speech output writes it: 16 bit, uncompressed. */
object Wav {

    class Sound(val rate: Int, val samples: ShortArray)

    /**
     * The first channel of the file in [bytes]. Null if it is not a 16 bit WAV file: nothing
     * else is expected here, and nothing else is guessed at.
     */
    fun read(bytes: ByteArray): Sound? {
        if (bytes.size < 12 || tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "WAVE") return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12
        var rate = 0
        var channels = 0
        while (at + 8 <= bytes.size) {
            val name = tag(bytes, at)
            val declared = buffer.getInt(at + 4).toLong() and 0xFFFFFFFFL
            val from = at + 8
            // A file that was still being written, or a stream, has no true length in its header: to the end then.
            val length = minOf(declared, (bytes.size - from).toLong()).toInt()
            when (name) {
                "fmt " -> {
                    if (length < 16) return null
                    if (buffer.getShort(from).toInt() != PCM || buffer.getShort(from + 14).toInt() != 16) return null
                    channels = buffer.getShort(from + 2).toInt()
                    rate = buffer.getInt(from + 4)
                }
                "data" -> {
                    if (rate <= 0 || channels <= 0) return null
                    val frames = length / (2 * channels)
                    return Sound(rate, ShortArray(frames) { buffer.getShort(from + it * 2 * channels) })
                }
            }
            // Chunks are padded to an even length.
            at = from + length + (length and 1)
        }
        return null
    }

    /** [sound] at another rate, each new sample on the line between the two it lies between: good enough for a voice. */
    fun resample(sound: Sound, rate: Int): ShortArray {
        if (sound.rate == rate || sound.samples.isEmpty()) return sound.samples
        val step = sound.rate.toDouble() / rate
        val length = (sound.samples.size / step).toInt()
        return ShortArray(length) { i ->
            val at = i * step
            val first = at.toInt().coerceAtMost(sound.samples.size - 1)
            val second = (first + 1).coerceAtMost(sound.samples.size - 1)
            val share = at - first
            (sound.samples[first] * (1 - share) + sound.samples[second] * share).toInt().toShort()
        }
    }

    private fun tag(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)

    private const val PCM = 1
}
