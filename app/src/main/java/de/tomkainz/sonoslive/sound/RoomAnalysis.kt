package de.tomkainz.sonoslive.sound

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the stream plays during a measurement instead of the music: silence, so the
 * microphone hears the room alone, then a train of pings, then a little silence that
 * marks the end. How late the speaker plays it does not matter; [RoomAnalysis] finds it.
 *
 * Each ping is a sweep that glides from deep bass to the top in half a second, like a
 * chirp sonar: left and right take turns, so two speakers never play at once and
 * cannot cancel each other at the microphone. The pings repeat exactly every
 * [PERIOD] samples, which lets [RoomAnalysis] measure each period without any
 * smearing, echo and all. A sweep spends the same time in every octave, so it has the
 * spread of pink noise, but at a much lower peak for the same power.
 */
class TestSignal(
    /** Roughly how long the pings last; rounded to whole periods, see [pingSeconds]. */
    seconds: Double,
    /** Play it through the equalizer and the correction: to check what they achieve. */
    val throughEq: Boolean = false,
    private val rate: Int = 48000
) {
    val periods = periodsFor(seconds)
    private val quiet = (QUIET_S * rate).toLong()
    private val loud = periods.toLong() * PERIOD
    private val tail = (TAIL_S * rate).toLong()
    private var at = 0L

    val finished get() = at >= quiet + loud + tail

    /** How long the pings really last. */
    val pingSeconds get() = loud.toDouble() / rate

    /** The whole signal in seconds. */
    val seconds get() = QUIET_S + pingSeconds + TAIL_S

    /** The next [bytes] of 16-bit stereo. */
    fun render(bytes: Int): ByteArray {
        val frames = bytes / 4
        val out = ByteArray(bytes)
        for (i in 0 until frames) {
            val position = at + i - quiet
            if (position < 0 || position >= loud) continue
            val inPeriod = (position % PERIOD).toInt()
            val half = PERIOD / 2
            val value = (CHIRP[inPeriod % half] * 32767).toInt()
            // Left in the first half of each period, right in the second.
            val offset = i * 4 + if (inPeriod < half) 0 else 2
            out[offset] = value.toByte()
            out[offset + 1] = (value shr 8).toByte()
        }
        at += frames
        return out
    }

    companion object {
        const val QUIET_S = 3.0
        const val TAIL_S = 1.0

        /** 65536 samples, 1.37 s at 48 kHz: one ping on the left, one on the right. */
        const val PERIOD = 65536

        /** Peak of a ping in dBFS. A sweep's power is 3 dB under its peak. */
        const val LEVEL_DB = -14.0

        const val LOW_HZ = 20.0
        const val HIGH_HZ = 19000.0

        /** How long a ping sweeps; the rest of its half period is quiet, for the echo. */
        const val SWEEP_S = 0.5

        /** Close to the speaker nothing moves and the sound is loud: a few seconds are enough. */
        val SPEAKER_S = 6 * PERIOD / 48000.0

        /** At the listening place the phone is moved about, and the bass needs time to average out. */
        val ROOM_S = 22 * PERIOD / 48000.0

        /** When a ping reaches [hz], from its start. */
        fun reaches(hz: Double) = SWEEP_S * ln(hz / LOW_HZ) / ln(HIGH_HZ / LOW_HZ)

        fun periodsFor(seconds: Double) = maxOf(2, Math.round(seconds * 48000 / PERIOD).toInt())

        /** One ping and its quiet, half a period at 48 kHz. Exponential sweep after Farina. */
        internal val CHIRP: DoubleArray by lazy {
            val rate = 48000.0
            val half = PERIOD / 2
            val length = (SWEEP_S * rate).toInt()
            val k = ln(HIGH_HZ / LOW_HZ)
            val amplitude = 10.0.pow(LEVEL_DB / 20)
            val fadeIn = (0.02 * rate).toInt()
            val fadeOut = (0.008 * rate).toInt()
            DoubleArray(half) { n ->
                if (n >= length) return@DoubleArray 0.0
                val t = n / rate
                val phase = 2 * PI * LOW_HZ * SWEEP_S / k * (exp(t * k / SWEEP_S) - 1)
                val edge = when {
                    n < fadeIn -> 0.5 - 0.5 * cos(PI * n / fadeIn)
                    n >= length - fadeOut -> 0.5 - 0.5 * cos(PI * (length - n) / fadeOut)
                    else -> 1.0
                }
                amplitude * edge * sin(phase)
            }
        }

        /** The pings' power in each band, to compare a recording against: left plus right. */
        val reference: DoubleArray by lazy {
            val left = ShortArray(PERIOD)
            val right = ShortArray(PERIOD)
            val half = PERIOD / 2
            for (n in 0 until half) {
                left[n] = (CHIRP[n] * 32767).toInt().toShort()
                right[n + half] = left[n]
            }
            val l = Bands.periodic(left, 48000, 0)
            val r = Bands.periodic(right, 48000, 0)
            DoubleArray(l.size) { 10 * log10(10.0.pow(l[it] / 10) + 10.0.pow(r[it] / 10)) }
        }
    }
}

enum class TuningError { NOT_LIVE, NO_MICROPHONE, TOO_QUIET, TOO_LOUD, CANCELLED }

/** What the microphone heard of the speaker, band by band. */
class Measurement(
    /** Response in dB at [Bands.CENTRES], with the middle (300 Hz to 3 kHz) at zero. */
    val db: DoubleArray,
    /** How far the pings stood above the room's own noise in each band. */
    val snr: DoubleArray,
    /** How far the pings stood above the silence before them, overall. */
    val aboveRoomDb: Double = 99.0,
    /** When the microphone heard the pings begin, from the start of the recording. */
    val startMs: Long = 0,
    /**
     * How much each band's level changed while the phone was moved, as a standard
     * deviation in dB. What changes from place to place cannot be put right for all of them.
     */
    val spread: DoubleArray? = null
)

object RoomAnalysis {

    /** The pings have to stand this far above the room to count as found. */
    const val MIN_ABOVE_ROOM_DB = 10.0
    private const val CLIPPED = 32700

    class Location(val start: Int, val aboveRoomDb: Double)

    /**
     * Where [seconds] of test pings start in the first [length] samples of a
     * recording, or null if they are not in there (yet) or too quiet. It is the stretch
     * whose power stands highest above the second and a half before it. Power, not dB:
     * a ping is in the middle range ([Bands.envelope]) only for part of its sweep. The
     * stretch runs from where the first ping reaches that range to where the last one
     * leaves it, so both of its edges are sharp.
     */
    fun locate(samples: ShortArray, rate: Int, seconds: Double, length: Int = samples.size): Location? {
        val env = Bands.envelope(samples, rate, length)
        val perSecond = rate.toDouble() / Bands.STEP
        val lead = TestSignal.reaches(Bands.ENVELOPE_LOW_HZ)
        val trail = TestSignal.PERIOD / 2.0 / rate - TestSignal.reaches(Bands.ENVELOPE_HIGH_HZ)
        val inside = ((seconds - lead - trail) * perSecond).toInt()
        val before = (1.5 * perSecond).toInt()
        // One step of slack only: more would let the start slide without the score noticing.
        val gap = 1
        val margin = 1
        if (env.size < inside + before) return null
        val sums = DoubleArray(env.size + 1)
        for (i in env.indices) sums[i + 1] = sums[i] + 10.0.pow(env[i] / 10)
        fun mean(from: Int, to: Int) = 10 * log10(((sums[to] - sums[from]) / (to - from)).coerceAtLeast(1e-20))
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (start in before until env.size - inside) {
            val score = mean(start + margin, start + inside - margin) - mean(start - before, start - gap)
            if (score > bestScore) {
                bestScore = score
                best = start
            }
        }
        if (best < 0 || bestScore < MIN_ABOVE_ROOM_DB) return null
        val rough = best * Bands.STEP - (lead * rate).toInt()
        return Location(echo(samples, rate, rough, length), bestScore)
    }

    /**
     * Where exactly the first ping arrives, near [rough]: what a sonar does with its
     * echo. The recording is divided by the ping (by FFT), which leaves a click where
     * each ping arrived, the sound straight from the speaker ahead of its echo. To the sample, where [locate] alone is only right
     * to a step or three.
     */
    private fun echo(samples: ShortArray, rate: Int, rough: Int, length: Int): Int {
        // The rough place is only good to some tenths of a second: over a long stretch, a little more or
        // less at its edges hardly changes the average.
        val search = rate
        val size = 2 * TestSignal.PERIOD
        val from = rough - search
        val chirp = TestSignal.CHIRP
        val sweep = (TestSignal.SWEEP_S * rate).toInt()
        if (size < 2 * search + sweep) return maxOf(0, rough)
        val re = DoubleArray(size) { val i = from + it; if (i in 0 until length) samples[i] / 32768.0 else 0.0 }
        val im = DoubleArray(size)
        Fft.transform(re, im)
        val kr = DoubleArray(size) { if (it < sweep) chirp[it] else 0.0 }
        val ki = DoubleArray(size)
        Fft.transform(kr, ki)
        // Divided by the ping, not only laid against it: that turns each ping into a click (the room's
        // impulse response), where the bare matched filter would ring along with a resonance in the bass.
        // Then back: the inverse transform by conjugating before and after.
        var top = 0.0
        for (k in 0 until size) top = maxOf(top, kr[k] * kr[k] + ki[k] * ki[k])
        val floor = top * 1e-3
        for (k in 0 until size) {
            val power = kr[k] * kr[k] + ki[k] * ki[k]
            val r = (re[k] * kr[k] + im[k] * ki[k]) / (power + floor)
            val i = (im[k] * kr[k] - re[k] * ki[k]) / (power + floor)
            re[k] = r
            im[k] = -i
        }
        Fft.transform(re, im)
        // Pings follow every half period. Before the first there is only silence, so the
        // first click that is nearly as strong as the strongest is the first ping.
        val lags = (0..2 * search).filter { from + it >= 0 }
        val strongest = lags.maxOfOrNull { abs(re[it]) } ?: return maxOf(0, rough)
        val first = lags.first { abs(re[it]) >= strongest / 2 }
        return maxOf(0, from + first)
    }

    /**
     * The pings found at [where], measured period by period (see [TestSignal.PERIOD]).
     * The first period is left out: the room's echo has to build up first. Each later
     * period holds the echo of the one before, exactly as it would hold its own, so a
     * period measured whole is the room's full answer. With more than one of [parts]
     * the periods are also compared with each other: how much they differ while the
     * phone is moved becomes the [Measurement.spread]. Null means too loud: the
     * microphone clipped.
     */
    fun measure(samples: ShortArray, rate: Int, where: Location, seconds: Double, parts: Int = 1): Measurement? {
        val period = TestSignal.PERIOD
        val from = where.start + period
        // A little short of the end: the start may have been found a step late.
        val end = minOf(samples.size, where.start + (seconds * rate).toInt() - rate * 3 / 10)
        val count = (end - from) / period
        if (count < 1) return null
        val to = from + count * period
        var clipped = 0
        for (i in from until to) if (abs(samples[i].toInt()) >= CLIPPED) clipped++
        if (clipped > (to - from) / 2000) return null

        val each = (0 until count).map { Bands.periodic(samples, rate, from + it * period) }
        val bands = each[0].size
        // The average of the power, not of the dB: that is what the ear and a room's energy add up.
        val heard = DoubleArray(bands) { band -> 10 * log10(each.sumOf { 10.0.pow(it[band] / 10) } / count) }
        // Each period is a place of its own: a ping and its echo, measured whole.
        val spread = if (parts < 2 || count < 3) null else DoubleArray(bands) { band ->
            val mean = each.sumOf { it[band] } / count
            sqrt(each.sumOf { (it[band] - mean).let { d -> d * d } } / (count - 1))
        }
        // The room alone: the silence right before the pings.
        val roomFrom = maxOf(0, where.start - (TestSignal.QUIET_S * rate).toInt() + rate * 7 / 10)
        val roomTo = where.start - rate * 3 / 10
        val room = Bands.levels(samples, rate, roomFrom, roomTo)
        val reference = TestSignal.reference
        val db = DoubleArray(bands) { heard[it] - reference[it] }
        val snr = DoubleArray(bands) { if (room == null) 99.0 else heard[it] - room[it] }
        centre(db)
        return Measurement(db, snr, where.aboveRoomDb, where.start * 1000L / rate, spread)
    }

    /** Moves [db] so that its middle, the median from 300 Hz to 3 kHz, is zero. */
    fun centre(db: DoubleArray) {
        val middle = Bands.CENTRES.indices.filter { Bands.CENTRES[it] in 300.0..3000.0 }.map { db[it] }.sorted()
        val zero = middle[middle.size / 2]
        for (i in db.indices) db[i] -= zero
    }
}

/** The filters that even out a room, and what they are expected to leave. */
class Correction(
    val filters: List<FilterSpec>,
    /** How far from even the sound was, see [RoomCorrection.deviation]. */
    val before: DoubleArray,
    val after: DoubleArray
)

/**
 * Turns measurements into a handful of filters. Careful on purpose: a phone's
 * microphone is not a measuring microphone, and a speaker cannot be made to play what
 * it is too small for.
 * - Two measurements: one right in front of the speaker, one at the listening place.
 *   Above the bass only their difference counts ([deviation]), so what the microphone
 *   colours and how the speaker is voiced drop out, and only the room is put right.
 * - Peaks are cut by up to [MAX_CUT_DB], dips are only filled by up to [MAX_BOOST_DB]:
 *   a dip is often the room cancelling a tone, and more power does not fill that.
 * - What changed while the phone was moved is corrected less, or not at all: it is
 *   different at every seat, so no filter suits them all.
 * - Below the point where the speaker itself fades out, nothing is raised.
 * - Above 8 kHz nothing is raised, above 10 kHz nothing is touched.
 * - How bright the speaker is overall is not changed, see [trend].
 */
object RoomCorrection {

    const val MAX_BOOST_DB = 5.0
    const val MAX_CUT_DB = 10.0
    const val MAX_FILTERS = 10
    private const val MIN_SNR_DB = 8.0
    private const val FADED_OUT_DB = -3.0

    /** Less than this is not worth a filter: nobody hears it, and the measurement is not that exact. */
    private const val SMALLEST_DB = 1.5

    /** A steeper line than this per octave is no longer taken for the speaker's own tone. */
    private const val MAX_TILT_DB = 3.0

    /** Up to here the room itself is measured; from [DIFFERENCE_FROM_HZ] on, the difference to the speaker. */
    private const val ABSOLUTE_TO_HZ = 200.0
    private const val DIFFERENCE_FROM_HZ = 400.0
    private const val RATE = 48000
    private val QS = doubleArrayOf(0.5, 0.7, 1.0, 1.4, 2.0, 2.9, 4.3, 6.0, 8.0)

    /**
     * [speaker]: measured close to the speaker, or null if there is no such measurement.
     * [target]: the tone the sound at the listening place is to have.
     */
    fun of(room: Measurement, speaker: Measurement?, target: TargetCurve = TargetCurve.NEUTRAL): Correction {
        val uneven = deviation(room, speaker)
        // First the room is made even, with narrow filters where it needs them; then the tone
        // is laid over all of it with the target's two broad ones. Narrow filters would be the
        // wrong tool for a tone: they ring, and they would follow the target only in places.
        val filters = fit(wanted(room, speaker)) + target.filters
        val after = DoubleArray(Bands.CENTRES.size) { uneven.db[it] + Response.at(filters, Bands.CENTRES[it], RATE) }
        return Correction(filters, uneven.db, after)
    }

    /**
     * How far the sound at the listening place is from even, band by band: zero is as
     * it should be.
     *
     * There are two ways to see it. What was measured at the listening place, against
     * its own [trend], shows everything, but with the microphone's colour in it. The
     * listening place minus the speaker up close, again against its trend, is free of
     * the microphone and of the speaker's own voice, but in the bass the phone at the
     * speaker does not hear all the speaker does: a port at the back, or the wall
     * behind it. So from [DIFFERENCE_FROM_HZ] on the difference counts, and in the
     * bass only what both ways agree on, the smaller of the two.
     */
    fun deviation(room: Measurement, speaker: Measurement?): Measurement {
        val hz = Bands.CENTRES
        val line = trend(room)
        val absolute = DoubleArray(hz.size) { room.db[it] - line[it] }
        if (speaker == null) return Measurement(absolute, room.snr, room.aboveRoomDb, room.startMs, room.spread)
        val both = DoubleArray(hz.size) { minOf(room.snr[it], speaker.snr[it]) }
        val difference = Measurement(DoubleArray(hz.size) { room.db[it] - speaker.db[it] }, both)
        val differenceLine = trend(difference)
        val share = DoubleArray(hz.size) {
            (ln(hz[it] / ABSOLUTE_TO_HZ) / ln(DIFFERENCE_FROM_HZ / ABSOLUTE_TO_HZ)).coerceIn(0.0, 1.0)
        }
        return Measurement(
            db = DoubleArray(hz.size) {
                val onlyRoom = difference.db[it] - differenceLine[it]
                share[it] * onlyRoom + (1 - share[it]) * agreed(absolute[it], onlyRoom)
            },
            snr = DoubleArray(hz.size) { if (share[it] > 0) both[it] else room.snr[it] },
            aboveRoomDb = room.aboveRoomDb, startMs = room.startMs, spread = room.spread
        )
    }

    /** What two estimates of the same thing both say: nothing if they point opposite ways, else the smaller. */
    private fun agreed(a: Double, b: Double): Double = when {
        a * b <= 0 -> 0.0
        abs(a) < abs(b) -> a
        else -> b
    }

    /**
     * The change asked for in each band of [Bands.CENTRES], in dB. [speaker], if there
     * is one, also shows better than the room where the speaker fades out.
     */
    fun wanted(room: Measurement, speaker: Measurement? = null): DoubleArray {
        val hz = Bands.CENTRES
        val uneven = deviation(room, speaker)
        val valid = BooleanArray(hz.size) { uneven.snr[it] >= MIN_SNR_DB && hz[it] in 38.0..10500.0 }
        // Above 500 Hz only the broad tone counts: an octave's average.
        val error = DoubleArray(hz.size) { i ->
            if (hz[i] < 500) uneven.db[i]
            else (i - 3..i + 3).filter { it in hz.indices && valid[it] }.map { uneven.db[it] }.average()
        }
        val change = DoubleArray(hz.size) { i ->
            if (!valid[i] || error[i].isNaN()) return@DoubleArray 0.0
            val full = (-error[i]).coerceIn(-MAX_CUT_DB, if (hz[i] < 80) 3.0 else MAX_BOOST_DB)
            val spread = room.spread?.get(i) ?: 0.0
            // A dip that comes and goes with the place is left alone; a peak that does is cut less.
            full * if (full > 0) ((6 - spread) / 3).coerceIn(0.0, 1.0) else ((11 - spread) / 6).coerceIn(0.4, 1.0)
        }
        // From the bottom up: as long as the speaker is still fading in, raise nothing.
        val bass = speaker ?: uneven
        var faded = 0
        while (faded < hz.size && hz[faded] <= 200 && (bass.snr[faded] < MIN_SNR_DB || bass.db[faded] < FADED_OUT_DB)) faded++
        for (j in 0 until faded) change[j] = minOf(change[j], 0.0)
        for (j in hz.indices) if (hz[j] > 8000) change[j] = minOf(change[j], 0.0)
        return change
    }

    /**
     * What the measurement is evened out towards, for each of [Bands.CENTRES]: the
     * straight line through its own middle and top (300 Hz to 8 kHz), and below that
     * the level the line has at 300 Hz. So bumps and dips go, and the bass is set
     * against the middle, but how bright the speaker is stays as it is. That is its
     * maker's choice, and a tilt is also what a room's furnishing does to every sound in it.
     */
    fun trend(m: Measurement): DoubleArray {
        val hz = Bands.CENTRES
        fun x(f: Double) = ln(f / 1000) / ln(2.0)
        val used = hz.indices.filter { m.snr[it] >= MIN_SNR_DB && hz[it] in 300.0..8000.0 }
        var slope = 0.0
        var level = 0.0
        if (used.size >= 4) {
            // Several times, each time giving less say to the bands that stand off the last line:
            // the line is to follow the even part of the curve, not to split the difference with a dip.
            val weight = DoubleArray(hz.size) { 1.0 }
            repeat(6) {
                val total = used.sumOf { weight[it] }
                val meanX = used.sumOf { weight[it] * x(hz[it]) } / total
                val meanY = used.sumOf { weight[it] * m.db[it] } / total
                val spread = used.sumOf { weight[it] * (x(hz[it]) - meanX).let { d -> d * d } }
                slope = (used.sumOf { weight[it] * (x(hz[it]) - meanX) * (m.db[it] - meanY) } / spread)
                    .coerceIn(-MAX_TILT_DB, MAX_TILT_DB)
                level = meanY - slope * meanX
                for (i in used) {
                    val off = abs(m.db[i] - (level + slope * x(hz[i])))
                    weight[i] = if (off <= 1.0) 1.0 else 1.0 / (off * off)
                }
            }
        }
        return DoubleArray(hz.size) { level + slope * x(maxOf(hz[it], 300.0)) }
    }

    /**
     * Filters whose sum follows [wanted] (one value for each of [Bands.CENTRES]). One
     * after the other: each takes the largest thing still left, at the width that
     * leaves least behind.
     */
    fun fit(wanted: DoubleArray): List<FilterSpec> {
        val centres = Bands.CENTRES
        // Twelve points to the octave, one between each two bands, so a filter's width shows.
        val grid = DoubleArray((centres.size - 1) * 2 + 1) { centres[0] * 2.0.pow(it / 12.0) }
        val left = DoubleArray(grid.size) { i ->
            val band = i / 2
            if (band >= centres.size - 1) wanted[centres.size - 1]
            else wanted[band] + (wanted[band + 1] - wanted[band]) * (i % 2) / 2.0
        }
        // Above this nothing is asked for, and nothing is to be put right there either.
        val points = grid.indices.filter { grid[it] <= 10500.0 }
        val filters = ArrayList<FilterSpec>()
        while (filters.size < MAX_FILTERS) {
            val at = points.maxByOrNull { abs(left[it]) } ?: break
            if (abs(left[at]) < SMALLEST_DB) break
            val gain = left[at].coerceIn(-MAX_CUT_DB, MAX_BOOST_DB)
            val best = QS.map { FilterSpec(FilterKind.PEAK, grid[at], gain, it) }
                .minByOrNull { spec -> points.sumOf { sq(left[it] - spec.responseDb(grid[it], RATE)) } }!!
            filters += best
            for (k in grid.indices) left[k] -= best.responseDb(grid[k], RATE)
        }
        // Each filter once more against what the others leave: neighbours overlap.
        repeat(2) {
            for (n in filters.indices) {
                val shape = DoubleArray(grid.size) { filters[n].responseDb(grid[it], RATE) }
                val power = points.sumOf { shape[it] * shape[it] }
                if (power < 1e-9) continue
                val factor = 1 + points.sumOf { left[it] * shape[it] } / power
                val gain = (filters[n].gainDb * factor).coerceIn(-MAX_CUT_DB, MAX_BOOST_DB)
                val better = filters[n].copy(gainDb = gain)
                for (k in grid.indices) left[k] += shape[k] - better.responseDb(grid[k], RATE)
                filters[n] = better
            }
        }
        return filters.filter { abs(it.gainDb) >= SMALLEST_DB }.sortedBy { it.hz }
            .map { it.copy(hz = round(it.hz, 1.0), gainDb = round(it.gainDb, 10.0)) }
    }

    private fun sq(x: Double) = x * x
    private fun round(x: Double, per: Double) = Math.round(x * per) / per
}

/**
 * A speaker in a room, heard by a phone, for where there is none: the emulator has no
 * microphone that hears the speaker, and the tests need a room they know. Takes the
 * stream as the speaker gets it and gives back what the microphone would record.
 *
 * [spec] like "delay=1800;hp=70;mic=6000:5:2;peak=120:8:3;wander=800:6:2;noise=-60;gain=-8":
 * - delay: milliseconds until the speaker plays
 * - hp: where the speaker fades out. speaker=Hz:dB:Q: a bump or dip of the speaker itself
 * - mic=Hz:dB:Q: what the phone's microphone adds of its own
 * - peak=Hz:dB:Q: what the room does at the listening place
 * - wander=Hz:dB:Q: something that swings between plus and minus that much as the phone moves
 * - noise: the room's own noise. gain: the level at the microphone, both in dB
 * Close to the speaker ([near]) the room's part is left out and it is louder.
 */
class SimulatedRoom(spec: String, private val rate: Int = 48000) {
    private val parts = spec.split(';').mapNotNull { part ->
        part.trim().takeIf { '=' in it }?.let { it.substringBefore('=') to it.substringAfter('=') }
    }
    private val delayMs = parts.firstOrNull { it.first == "delay" }?.second?.toLongOrNull() ?: 1500L
    private val noiseDb = parts.firstOrNull { it.first == "noise" }?.second?.toDoubleOrNull() ?: -60.0
    private val gain = dbToGain(parts.firstOrNull { it.first == "gain" }?.second?.toDoubleOrNull() ?: -8.0)

    private fun peaks(key: String, sign: Double = 1.0) = parts.filter { it.first == key }.mapNotNull { (_, value) ->
        val n = value.split(':').mapNotNull { it.toDoubleOrNull() }
        if (n.size == 3) FilterSpec(FilterKind.PEAK, n[0], n[1] * sign, n[2]) else null
    }

    val speakerFilters: List<FilterSpec> = parts.filter { it.first == "hp" }.mapNotNull { (_, value) ->
        value.toDoubleOrNull()?.let { FilterSpec(FilterKind.HIGH_PASS, it, 0.0, 0.707) }
    } + peaks("speaker")
    val micFilters: List<FilterSpec> = peaks("mic")
    val roomFilters: List<FilterSpec> = peaks("peak")

    /** The phone is held right in front of the speaker. */
    @Volatile
    var near = false

    private val always = FilterChain(speakerFilters + micFilters, rate)
    private val room = FilterChain(roomFilters, rate)
    private val swings = listOf(FilterChain(peaks("wander"), rate), FilterChain(peaks("wander", -1.0), rate))
    private val swingFrames = 5L * rate
    private var frame = 0L
    private val random = java.util.Random(7)
    private val noise = dbToGain(noiseDb)
    private val queue = java.util.concurrent.LinkedBlockingQueue<ShortArray>()
    private var delayed = false

    /** The stream as it goes to the speaker, 16-bit stereo. */
    fun feed(pcm: ByteArray) {
        if (!delayed) {
            delayed = true
            queue += ShortArray((delayMs * rate / 1000).toInt()) { hiss() }
        }
        queue += hear(pcm)
    }

    /** What the microphone records while the speaker plays [pcm]. */
    fun hear(pcm: ByteArray): ShortArray = ShortArray(pcm.size / 4) { i ->
        val l = ((pcm[i * 4 + 1].toInt() shl 8) or (pcm[i * 4].toInt() and 0xFF)).toShort() / 32768.0
        val r = ((pcm[i * 4 + 3].toInt() shl 8) or (pcm[i * 4 + 2].toInt() and 0xFF)).toShort() / 32768.0
        var heard = always.step((l + r) / 2)
        if (near) {
            heard *= NEARER
        } else {
            heard = room.step(heard)
            heard = swings[((frame / swingFrames) % 2).toInt()].step(heard)
        }
        frame++
        (((heard * gain + random.nextGaussian() * noise)) * 32768).toInt().coerceIn(-32768, 32767).toShort()
    }

    private fun hiss(): Short = (random.nextGaussian() * noise * 32768).toInt().coerceIn(-32768, 32767).toShort()

    /** Like a microphone: waits for sound, at most [timeoutMs]. */
    fun read(timeoutMs: Long): ShortArray? = queue.poll(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)

    private companion object {
        /** A hand's width from the speaker instead of across the room: about 12 dB more. */
        const val NEARER = 4.0
    }
}

/**
 * The tone the room correction aims for. Even is what a studio wants; at home many find
 * a little more bass and a slightly softer treble more pleasant, and some the opposite.
 * Each tone is two broad filters, one for the bass and one for the treble, laid over the
 * sound once the room has been made even.
 */
enum class TargetCurve {
    NEUTRAL, WARM, BRIGHT;

    val filters: List<FilterSpec>
        get() = when (this) {
            NEUTRAL -> emptyList()
            WARM -> listOf(FilterSpec(FilterKind.LOW_SHELF, BASS_HZ, 3.0, WIDE), FilterSpec(FilterKind.HIGH_SHELF, TREBLE_HZ, -2.0, WIDE))
            BRIGHT -> listOf(FilterSpec(FilterKind.LOW_SHELF, BASS_HZ, -1.5, WIDE), FilterSpec(FilterKind.HIGH_SHELF, TREBLE_HZ, 2.5, WIDE))
        }

    /** What the sound at the listening place is to be at [hz], in dB against even. */
    fun db(hz: Double): Double = filters.sumOf { it.responseDb(hz, RATE) }

    private companion object {
        const val RATE = 48000
        const val BASS_HZ = 140.0
        const val TREBLE_HZ = 4000.0
        /** Wide enough that neither of them has a hump of its own. */
        const val WIDE = 0.6
    }
}

/** What the microphone heard, kept so that another [TargetCurve] can be worked out without measuring again. */
class RawRoom(val room: Measurement, val speaker: Measurement?)
