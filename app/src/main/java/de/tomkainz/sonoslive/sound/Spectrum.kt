package de.tomkainz.sonoslive.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** In-place FFT for sizes that are a power of two. */
object Fft {
    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n > 0 && n and (n - 1) == 0) { "size must be a power of two" }
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2 * PI / len
            val wr = cos(angle)
            val wi = sin(angle)
            var start = 0
            while (start < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = start + k
                    val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                start += len
            }
            len = len shl 1
        }
    }
}

/**
 * Sound level in bands of a sixth of an octave: fine enough to show a single room
 * resonance in the bass, which a third of an octave smears over its neighbours.
 * Averaged over many overlapping windows (Welch), so noise settles into a curve.
 */
object Bands {
    /** Centres from 31 Hz to 16 kHz, six to the octave. */
    val CENTRES: DoubleArray = DoubleArray(55) { 1000.0 * 2.0.pow((it - 30) / 6.0) }

    /** 1.5 Hz per bin at 48 kHz: the lowest band is still two bins wide. */
    const val WINDOW = 32768
    private val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }

    /** Power in each band of [CENTRES] in dB, for [samples] from [from] until [to]. Null if that is too short. */
    fun levels(samples: ShortArray, rate: Int, from: Int = 0, to: Int = samples.size): DoubleArray? {
        val power = spectrum(samples, from, to) ?: return null
        return banded(power, rate.toDouble() / WINDOW)
    }

    /**
     * Like [levels], for one period of a signal that repeats every [TestSignal.PERIOD]
     * samples, starting at [from]: without a window, so each line of the repeating
     * signal falls into exactly one bin and nothing smears, the echo included. Scaled
     * so that noise reads the same as in [levels], which lets the two be compared.
     */
    fun periodic(samples: ShortArray, rate: Int, from: Int): DoubleArray {
        val size = TestSignal.PERIOD
        val re = DoubleArray(size) { samples[from + it] / 32768.0 }
        val im = DoubleArray(size)
        Fft.transform(re, im)
        // Two neighbouring bins at a time. A speaker that plays left and right as one hears a ping every half
        // period, so only every other bin has sound; a stereo pair hears it in all of them. In pairs both read alike.
        // Scaled by Hann's power (3/8) and the length: what Welch in levels() gives for the same noise.
        val scale = 0.375 * WINDOW / size * WINDOW / size
        val power = DoubleArray(size / 4) {
            (re[2 * it] * re[2 * it] + im[2 * it] * im[2 * it] + re[2 * it + 1] * re[2 * it + 1] + im[2 * it + 1] * im[2 * it + 1]) * scale
        }
        return banded(power, 2.0 * rate / size)
    }

    private fun banded(power: DoubleArray, hzPerBin: Double): DoubleArray =
        DoubleArray(CENTRES.size) { band ->
            val low = CENTRES[band] / 2.0.pow(1 / 12.0) / hzPerBin
            val high = CENTRES[band] * 2.0.pow(1 / 12.0) / hzPerBin
            // Bins cut by the edge of a band count by the share that lies inside: low bands are only a few bins wide.
            var sum = 0.0
            var bin = low.toInt()
            while (bin <= high.toInt() && bin < power.size) {
                val share = minOf(high, bin + 1.0) - maxOf(low, bin.toDouble())
                if (share > 0) sum += power[bin] * share
                bin++
            }
            10 * log10(sum.coerceAtLeast(1e-20))
        }

    /** Mean power per bin up to half the rate. */
    private fun spectrum(samples: ShortArray, from: Int, to: Int): DoubleArray? {
        if (to - from < WINDOW) return null
        val power = DoubleArray(WINDOW / 2)
        val re = DoubleArray(WINDOW)
        val im = DoubleArray(WINDOW)
        var windows = 0
        var start = from
        while (start + WINDOW <= to) {
            for (i in 0 until WINDOW) {
                re[i] = samples[start + i] / 32768.0 * hann[i]
                im[i] = 0.0
            }
            Fft.transform(re, im)
            for (i in power.indices) power[i] += re[i] * re[i] + im[i] * im[i]
            windows++
            start += WINDOW / 2
        }
        for (i in power.indices) power[i] /= windows
        return power
    }

    /**
     * Level between 200 Hz and 4 kHz in steps of [STEP] samples, in dB: where a speaker
     * is loud and a room is quiet. For finding the test signal in a recording.
     */
    fun envelope(samples: ShortArray, rate: Int, length: Int = samples.size): DoubleArray {
        val size = 2048
        val steps = if (length < size) 0 else (length - size) / STEP + 1
        val re = DoubleArray(size)
        val im = DoubleArray(size)
        val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / size) }
        val lowBin = (ENVELOPE_LOW_HZ * size / rate).toInt()
        val highBin = (ENVELOPE_HIGH_HZ * size / rate).toInt()
        return DoubleArray(steps) { step ->
            val start = step * STEP
            for (i in 0 until size) {
                re[i] = samples[start + i] / 32768.0 * window[i]
                im[i] = 0.0
            }
            Fft.transform(re, im)
            var sum = 0.0
            for (bin in lowBin..highBin) sum += re[bin] * re[bin] + im[bin] * im[bin]
            10 * log10(sum.coerceAtLeast(1e-20))
        }
    }

    const val STEP = 2048
    const val ENVELOPE_LOW_HZ = 200.0
    const val ENVELOPE_HIGH_HZ = 4000.0
}

/**
 * Pink noise: the same power in every octave, which is how music is spread and what a
 * measurement in bands of equal width on the scale of pitch wants. Left and right are independent, so two speakers do
 * not cancel each other at the microphone. Always the same noise for the same [seed].
 */
class PinkNoise(seed: Long, levelDb: Double = -20.0) {
    private val random = java.util.Random(seed)
    private val left = DoubleArray(7)
    private val right = DoubleArray(7)

    private val scale = 10.0.pow(levelDb / 20) / KELLET_RMS

    /** [frames] of 16-bit stereo. */
    fun render(frames: Int): ByteArray {
        val out = ByteArray(frames * 4)
        for (i in 0 until frames) {
            put(out, i * 4, pink(left) * scale)
            put(out, i * 4 + 2, pink(right) * scale)
        }
        return out
    }

    private fun pink(b: DoubleArray): Double {
        val white = random.nextDouble() * 2 - 1
        b[0] = 0.99886 * b[0] + white * 0.0555179
        b[1] = 0.99332 * b[1] + white * 0.0750759
        b[2] = 0.96900 * b[2] + white * 0.1538520
        b[3] = 0.86650 * b[3] + white * 0.3104856
        b[4] = 0.55000 * b[4] + white * 0.5329522
        b[5] = -0.7616 * b[5] - white * 0.0168980
        val out = b[0] + b[1] + b[2] + b[3] + b[4] + b[5] + b[6] + white * 0.5362
        b[6] = white * 0.115926
        return out
    }

    private fun put(out: ByteArray, at: Int, value: Double) {
        val v = (value * 32768.0).toInt().coerceIn(-32768, 32767)
        out[at] = v.toByte()
        out[at + 1] = (v shr 8).toByte()
    }

    companion object {
        /** What Paul Kellet's filter makes of white noise between -1 and 1 (measured over 2 million samples). */
        private const val KELLET_RMS = 1.745
    }
}
