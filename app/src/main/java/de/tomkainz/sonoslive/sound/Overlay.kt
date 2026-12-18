package de.tomkainz.sonoslive.sound

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A spoken message laid over what the stream carries: the music steps back, the message
 * plays, the music comes forward again. Works on the stream's own format, 48 kHz stereo
 * 16 bit. Used by the stream's thread only, except for [finished].
 */
class Overlay(
    /** One channel at the stream's rate, from -1 to 1. */
    private val message: FloatArray,
    private val duckDb: Double = -22.0,
    private val fadeFrames: Int = RATE / 3
) {
    private var at = 0

    /** The message is through and the music is back where it was. */
    @Volatile
    var finished = message.isEmpty()
        private set

    private val low = 10.0.pow(duckDb / 20).toFloat()

    /** How loud the music is [frame] frames into the overlay: down, held, up again. */
    private fun music(frame: Int): Float {
        val end = fadeFrames + message.size
        val share = when {
            frame < fadeFrames -> frame.toFloat() / fadeFrames
            frame < end -> 1f
            else -> 1f - min(1f, (frame - end).toFloat() / fadeFrames)
        }
        return 1f + (low - 1f) * share
    }

    /** [pcm] with the message over it, as a new array: the stream's silence is shared and must stay silent. */
    fun mix(pcm: ByteArray): ByteArray {
        if (finished) return pcm
        val out = ByteArray(pcm.size)
        for (f in 0 until pcm.size / 4) {
            val gain = music(at)
            val voice = message.getOrElse(at - fadeFrames) { 0f } * 32767f
            for (side in 0..1) {
                val i = f * 4 + side * 2
                val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort()
                val v = (sample * gain + voice).roundToInt().coerceIn(-32768, 32767)
                out[i] = v.toByte()
                out[i + 1] = (v shr 8).toByte()
            }
            at++
        }
        if (at >= message.size + 2 * fadeFrames) finished = true
        return out
    }

    companion object {
        const val RATE = 48000

        /**
         * What the microphone heard, made ready: the silence before and after the words cut
         * away, the rumble below the voice too, and brought to a good loudness. Null if
         * there is nothing but silence in it.
         */
        fun voice(samples: ShortArray, length: Int = samples.size): FloatArray? {
            // A high-pass at 90 Hz: hands on the phone and the hum of the room.
            val x = FloatArray(length)
            val k = (1.0 / (1.0 + 2 * Math.PI * 90 / RATE)).toFloat()
            var before = 0f
            var y = 0f
            for (i in 0 until length) {
                val now = samples[i] / 32768f
                y = k * (y + now - before)
                before = now
                x[i] = y
            }
            // The loudness of each 20 ms; what is far below the loudest of them is not speech.
            val block = RATE / 50
            val blocks = length / block
            if (blocks == 0) return null
            val level = FloatArray(blocks) { b ->
                var sum = 0.0
                for (i in b * block until (b + 1) * block) sum += x[i] * x[i]
                kotlin.math.sqrt(sum / block).toFloat()
            }
            val loudest = level.max()
            if (loudest < SILENT) return null
            val speech = level.indices.filter { level[it] > loudest * 0.06f }
            val from = ((speech.first() - 8).coerceAtLeast(0)) * block
            val to = ((speech.last() + 12).coerceAtMost(blocks)) * block
            // Loudness goes by the words, not by a single knock on the table: the louder half of the speech.
            val loud = speech.map { level[it] }.sorted().let { it[it.size * 3 / 4] }
            val gain = min(TARGET / loud, MOST_GAIN)
            val out = FloatArray(to - from)
            for (i in out.indices) out[i] = soft(x[from + i] * gain)
            val edge = min(block / 2, out.size / 2)
            for (i in 0 until edge) {
                out[i] *= i.toFloat() / edge
                out[out.size - 1 - i] *= i.toFloat() / edge
            }
            return out
        }

        /** Peaks bend instead of breaking. */
        private fun soft(v: Float): Float {
            val a = abs(v)
            if (a <= 0.6f) return v
            val bent = 0.6f + 0.35f * (1f - 1f / (1f + (a - 0.6f) / 0.35f))
            return if (v < 0) -bent else bent
        }

        /** Three soft tones upwards, so that everybody listens before the first word. */
        fun gong(): FloatArray {
            val tones = doubleArrayOf(523.25, 659.26, 783.99)
            val step = RATE * 28 / 100
            val out = FloatArray(step * tones.size + RATE * 9 / 10)
            tones.forEachIndexed { n, hz ->
                val start = n * step
                for (i in 0 until out.size - start) {
                    val t = i.toDouble() / RATE
                    val swell = min(1.0, t / 0.008)
                    val fade = Math.exp(-t * 3.6)
                    val tone = sin(2 * Math.PI * hz * t) + 0.25 * sin(2 * Math.PI * hz * 2 * t) * Math.exp(-t * 6)
                    out[start + i] += (0.26 * swell * fade * tone).toFloat()
                }
            }
            // To nothing at the end.
            val tail = RATE / 10
            for (i in 0 until tail) out[out.size - 1 - i] *= i.toFloat() / tail
            return out
        }

        private const val SILENT = 0.0015f
        private const val TARGET = 0.22f
        private const val MOST_GAIN = 24f
    }
}
