package de.tomkainz.sonoslive.sound

import kotlin.math.roundToInt

/**
 * Turns decoded audio of any sample rate and number of channels into what the stream
 * carries: stereo, 16 bit, at [outRate]. Between two samples it draws a curve through
 * the four around them (a cubic), which keeps a tone a tone; at the same rate the
 * samples pass through as they are.
 */
class ToStreamFormat(rate: Int, private val channels: Int, outRate: Int = 48000) {

    init {
        require(rate > 0 && channels > 0 && outRate > 0)
    }

    /** How many frames of the input one frame of the output is. */
    private val step = rate.toDouble() / outRate

    // The last four frames, oldest first, left and right.
    private val left = FloatArray(4)
    private val right = FloatArray(4)
    private var primed = false

    /** Where the next output frame lies between the second and the third of the four. */
    private var at = 0.0

    /** The most bytes [convert] writes for [frames] frames of input. */
    fun room(frames: Int): Int = ((frames / step).toInt() + 2) * 4

    /**
     * [frames] frames from [input], interleaved, values from -1 to 1 at [scale] (32768 for
     * 16 bit samples). Writes little-endian stereo to [out] and returns the bytes written.
     */
    fun convert(input: FloatArray, frames: Int, out: ByteArray, scale: Float = 32768f): Int {
        var written = 0
        for (f in 0 until frames) {
            val l = input[f * channels]
            // One channel plays on both sides; of more than two, the first two are the front.
            val r = if (channels > 1) input[f * channels + 1] else l
            if (!primed) {
                left.fill(l)
                right.fill(r)
                primed = true
            } else {
                System.arraycopy(left, 1, left, 0, 3)
                System.arraycopy(right, 1, right, 0, 3)
                left[3] = l
                right[3] = r
            }
            while (at < 1.0) {
                val t = at.toFloat()
                written = put(out, written, curve(left, t) * scale / 32768f)
                written = put(out, written, curve(right, t) * scale / 32768f)
                at += step
            }
            at -= 1.0
        }
        return written
    }

    private fun put(out: ByteArray, index: Int, value: Float): Int {
        val sample = (value * 32768f).roundToInt().coerceIn(-32768, 32767)
        out[index] = sample.toByte()
        out[index + 1] = (sample shr 8).toByte()
        return index + 2
    }

    /** The curve through p[0]..p[3], [t] of the way from p[1] to p[2] (Catmull-Rom). */
    private fun curve(p: FloatArray, t: Float): Float {
        if (t == 0f) return p[1]
        val a = -0.5f * p[0] + 1.5f * p[1] - 1.5f * p[2] + 0.5f * p[3]
        val b = p[0] - 2.5f * p[1] + 2f * p[2] - 0.5f * p[3]
        val c = -0.5f * p[0] + 0.5f * p[2]
        return ((a * t + b) * t + c) * t + p[1]
    }
}
