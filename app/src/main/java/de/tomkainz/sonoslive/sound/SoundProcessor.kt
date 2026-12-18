package de.tomkainz.sonoslive.sound

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * What the app does to the sound before it leaves the phone: an equalizer of ten
 * bands, and the correction the room tuning worked out. Kept per speaker.
 */
data class SoundSettings(
    val on: Boolean = false,
    /** One gain in dB for each of [BANDS]. */
    val bands: List<Double> = List(BANDS.size) { 0.0 },
    val roomOn: Boolean = false,
    val room: List<FilterSpec> = emptyList()
) {
    /** Everything the stream goes through, in order. Empty: the stream stays as it is, bit for bit. */
    fun filters(): List<FilterSpec> {
        val list = ArrayList<FilterSpec>()
        if (on) {
            bands.forEachIndexed { i, gain ->
                if (abs(gain) >= 0.05) list += FilterSpec(FilterKind.PEAK, BANDS[i], gain, BAND_Q)
            }
        }
        if (roomOn) list += room
        return list
    }

    companion object {
        /** Octave bands, as on every graphic equalizer. */
        val BANDS = listOf(31.5, 63.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        const val BAND_Q = 1.41
        const val MAX_GAIN = 12.0
    }
}

/** The response of a row of filters in dB, and how much room it needs above full scale. */
object Response {
    /** From 20 Hz to 20 kHz, twelve points to the octave. */
    val GRID: DoubleArray = DoubleArray(121) { 20.0 * 2.0.pow(it / 12.0) }

    fun at(filters: List<FilterSpec>, hz: Double, rate: Int = 48000): Double =
        filters.sumOf { it.responseDb(hz, rate) }

    fun curve(filters: List<FilterSpec>, grid: DoubleArray = GRID, rate: Int = 48000): DoubleArray {
        val biquads = filters.map { Biquad.of(it, rate) }
        return DoubleArray(grid.size) { i -> biquads.sumOf { it.gainDbAt(grid[i], rate) } }
    }

    /** The highest point of the curve, never below zero. */
    fun peakDb(filters: List<FilterSpec>, rate: Int = 48000): Double =
        max(0.0, curve(filters, GRID, rate).maxOrNull() ?: 0.0)
}

/**
 * Runs 16-bit stereo PCM through the filters. Raised bands would clip, so the level
 * comes down first by as much as the curve goes up ([MAX_HEADROOM_DB] at most), and a
 * limiter catches what is still too loud.
 *
 * [process] belongs to one thread, the stream's clock. [set] may come from any.
 */
class SoundProcessor(private val rate: Int = 48000) {

    companion object {
        const val MAX_HEADROOM_DB = 9.0
        private const val CEILING = 0.985
        private const val LOOKAHEAD_MS = 2.0
        private const val RELEASE_MS = 180.0
    }

    private class Chain(val specs: List<FilterSpec>, rate: Int) {
        val left = FilterChain(specs, rate)
        val right = FilterChain(specs, rate)
        val gain = 10.0.pow(-minOf(Response.peakDb(specs, rate), MAX_HEADROOM_DB) / 20)
    }

    @Volatile
    private var wanted: List<FilterSpec> = emptyList()
    private var chain: Chain? = null

    // Limiter: the audio waits [ahead] frames, so the gain is down before a peak arrives.
    private val ahead = (rate * LOOKAHEAD_MS / 1000).toInt()
    private val delayL = DoubleArray(ahead)
    private val delayR = DoubleArray(ahead)
    private var delayAt = 0
    private var gain = 1.0
    private var held = 1.0
    private var holdLeft = 0
    private val attack = 1 - exp(-1.0 / (ahead / 5.0))
    private val release = 1 - exp(-1.0 / (rate * RELEASE_MS / 1000))

    /** How often the limiter had to step in, in frames; for the log. */
    @Volatile
    var limitedFrames = 0L
        private set

    val active get() = wanted.isNotEmpty()

    fun set(settings: SoundSettings?) {
        wanted = settings?.filters() ?: emptyList()
    }

    /** Returns [pcm] itself when there is nothing to do, a new array otherwise. Never changes [pcm]. */
    fun process(pcm: ByteArray): ByteArray {
        val specs = wanted
        var current = chain
        if (specs.isEmpty()) {
            if (current != null) {
                // Turned off: the 2 ms in the delay line are dropped, the stream is left alone again.
                chain = null
                delayL.fill(0.0)
                delayR.fill(0.0)
                gain = 1.0
                held = 1.0
            }
            return pcm
        } else if (current == null || current.specs != specs) {
            val next = Chain(specs, rate)
            current?.let {
                next.left.continueFrom(it.left)
                next.right.continueFrom(it.right)
            }
            current = next
            chain = next
        }
        return run(current, pcm)
    }

    private fun run(c: Chain, pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size)
        var i = 0
        while (i + 3 < pcm.size) {
            val inL = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort() / 32768.0
            val inR = ((pcm[i + 3].toInt() shl 8) or (pcm[i + 2].toInt() and 0xFF)).toShort() / 32768.0
            val l = c.left.step(inL * c.gain)
            val r = c.right.step(inR * c.gain)

            // What gain this frame will need once it comes out of the delay line.
            val peak = max(abs(l), abs(r))
            val target = if (peak > CEILING) CEILING / peak else 1.0
            if (target <= held) {
                held = target
                holdLeft = ahead + 1
            } else if (--holdLeft <= 0) {
                held = target
            }
            gain += (held - gain) * if (held < gain) attack else release
            if (gain < 0.999) limitedFrames++

            val outL = delayL[delayAt] * gain
            val outR = delayR[delayAt] * gain
            delayL[delayAt] = l
            delayR[delayAt] = r
            delayAt = if (delayAt + 1 == ahead) 0 else delayAt + 1

            put(out, i, outL)
            put(out, i + 2, outR)
            i += 4
        }
        return out
    }

    private fun put(out: ByteArray, at: Int, value: Double) {
        val v = (value * 32768.0).roundToInt().coerceIn(-32768, 32767)
        out[at] = v.toByte()
        out[at + 1] = (v shr 8).toByte()
    }
}

/** Ready-made curves for the ten bands. */
enum class EqPreset(val bands: List<Double>) {
    FLAT(listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)),
    BASS(listOf(5.0, 5.0, 3.5, 1.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)),
    WARM(listOf(2.0, 3.0, 3.0, 1.5, 0.0, 0.0, -1.0, -2.0, -2.5, -3.0)),
    VOCAL(listOf(-3.0, -2.0, -1.0, 0.0, 1.5, 3.0, 3.5, 2.0, 0.0, -1.0)),
    BRIGHT(listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 1.5, 3.0, 4.0, 4.5)),

    /** For low volume, where the ear loses bass and treble first. */
    QUIET(listOf(6.0, 5.0, 3.0, 1.0, 0.0, 0.0, 0.5, 1.5, 3.0, 4.0));

    companion object {
        fun of(bands: List<Double>): EqPreset? = entries.firstOrNull { p ->
            p.bands.indices.all { abs(p.bands[it] - bands.getOrElse(it) { 0.0 }) < 0.05 }
        }
    }
}

internal fun dbToGain(db: Double) = 10.0.pow(db / 20)
internal fun gainToDb(gain: Double) = 20 * ln(gain.coerceAtLeast(1e-9)) / ln(10.0)
