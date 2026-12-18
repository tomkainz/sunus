package de.tomkainz.sonoslive.sound

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * How loud a title is, and what brings it to the loudness of the others. Measured much as
 * broadcasters do it (EBU R 128), only simpler: the rumble below the music does not count,
 * and neither do the quiet stretches, so a title with a long soft opening is not taken for a
 * quiet one.
 */
object Loudness {

    /** Where every title is brought to, as the level of its loud parts in dB below full scale. */
    const val TARGET_DB = -18.0

    /** A quiet title is raised no more than this: beyond it the noise in it comes up, too. */
    const val MAX_UP_DB = 6.0
    const val MAX_DOWN_DB = -12.0

    /** What a title was measured at. */
    class Level(val db: Double, val peak: Float)

    /**
     * The change in dB that brings a title measured at [level] to [TARGET_DB]. Never so far
     * up that its loudest moment would clip.
     */
    fun gainDb(level: Level): Double {
        val headroom = if (level.peak > 0f) -20 * log10(level.peak.toDouble()) else MAX_UP_DB
        return (TARGET_DB - level.db).coerceIn(MAX_DOWN_DB, MAX_UP_DB).coerceAtMost(max(headroom, 0.0))
    }

    /** Listens to a title, in pieces of any size. */
    class Meter(private val rate: Int) {
        private val block = rate * 4 / 10
        private val blocks = ArrayList<Double>()
        private var sum = 0.0
        private var count = 0
        private var peak = 0f

        // A high-pass at 100 Hz, one for the mix of all channels: bass that a small speaker
        // does not even play must not decide how loud a title counts.
        private val k = (1.0 / (1.0 + 2 * Math.PI * 100 / rate)).toFloat()
        private var before = 0f
        private var passed = 0f

        /** [frames] frames from [samples], interleaved, [channels] to a frame, from -1 to 1. */
        fun feed(samples: FloatArray, frames: Int, channels: Int) {
            for (f in 0 until frames) {
                var mix = 0f
                for (ch in 0 until channels) {
                    val v = samples[f * channels + ch]
                    mix += v
                    if (abs(v) > peak) peak = abs(v)
                }
                mix /= channels
                passed = k * (passed + mix - before)
                before = mix
                sum += passed * passed
                if (++count == block) {
                    blocks += sum / block
                    sum = 0.0
                    count = 0
                }
            }
        }

        /** Null if there was nothing but silence, or less than one block of it. */
        fun level(): Level? {
            // What is all but silent does not count at all; of the rest, only what is not far below its average.
            val audible = blocks.filter { it > SILENT }
            if (audible.isEmpty()) return null
            val gate = audible.average() * RELATIVE
            val loud = audible.filter { it >= gate }
            return Level(10 * log10(loud.average()), peak)
        }

        private companion object {
            /** -60 dB as a mean square. */
            const val SILENT = 1e-6

            /** 10 dB below the average. */
            const val RELATIVE = 0.1
        }
    }
}

/** Two titles into one, on the stream's own format: 16 bit, little-endian, left and right. */
object Blend {

    /**
     * How loud the title that goes and the one that comes are, [progress] of the way through
     * the change (0 to 1). Their powers add up to one all the way, so the music does not sag
     * in the middle as it would if one simply went down as the other came up.
     */
    fun gains(progress: Float): Pair<Float, Float> {
        val angle = progress.coerceIn(0f, 1f) * (Math.PI / 2)
        return Math.cos(angle).toFloat() to Math.sin(angle).toFloat()
    }

    /**
     * [frames] frames of [a] and, if there is one, of [b] into [out], each at its own
     * loudness, which moves evenly from its first value to its second over these frames.
     * Peaks beyond full scale bend ([soft]) instead of breaking.
     */
    fun mix(a: ByteArray, a0: Float, a1: Float, b: ByteArray?, b0: Float, b1: Float, out: ByteArray, frames: Int) {
        for (f in 0 until frames) {
            val t = if (frames > 1) f.toFloat() / (frames - 1) else 1f
            val ga = a0 + (a1 - a0) * t
            val gb = b0 + (b1 - b0) * t
            for (side in 0..1) {
                val i = f * 4 + side * 2
                var v = sample(a, i) * ga
                if (b != null) v += sample(b, i) * gb
                val s = (soft(v / 32768f) * 32767f).toInt()
                out[i] = s.toByte()
                out[i + 1] = (s shr 8).toByte()
            }
        }
    }

    private fun sample(data: ByteArray, i: Int) = ((data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xFF)).toShort().toFloat()

    /** Up to -1 dB as it is; above that it bends towards full scale and never reaches beyond it. */
    fun soft(v: Float): Float {
        val a = abs(v)
        if (a <= KNEE) return v
        val over = a - KNEE
        val bent = KNEE + (1f - KNEE) * (over / (over + (1f - KNEE)))
        return if (v < 0) -bent else bent
    }

    private const val KNEE = 0.89f
}
