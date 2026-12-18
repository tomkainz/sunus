package de.tomkainz.sonoslive.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

private const val RATE = 48000

/** A stereo tone of [hz], [seconds] long, at [level] of full scale. */
private fun tone(hz: Double, seconds: Double, level: Double): ByteArray {
    val frames = (seconds * RATE).toInt()
    val out = ByteArray(frames * 4)
    for (i in 0 until frames) {
        val v = (sin(2 * PI * hz * i / RATE) * level * 32767).toInt()
        for (offset in intArrayOf(0, 2)) {
            out[i * 4 + offset] = v.toByte()
            out[i * 4 + offset + 1] = (v shr 8).toByte()
        }
    }
    return out
}

private fun left(pcm: ByteArray) =
    ShortArray(pcm.size / 4) { ((pcm[it * 4 + 1].toInt() shl 8) or (pcm[it * 4].toInt() and 0xFF)).toShort() }

private fun rmsDb(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
    var sum = 0.0
    for (i in from until to) sum += (samples[i] / 32768.0).let { it * it }
    return 10 * log10(sum / (to - from))
}

/** Runs [pcm] through [processor] in pieces of 20 ms, as the stream does. */
private fun inChunks(processor: SoundProcessor, pcm: ByteArray): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    var at = 0
    while (at < pcm.size) {
        val n = minOf(3840, pcm.size - at)
        out.write(processor.process(pcm.copyOfRange(at, at + n)))
        at += n
    }
    return out.toByteArray()
}

class BiquadTest {
    @Test
    fun peakGivesItsGainAtTheCentreAndNothingFarAway() {
        val spec = FilterSpec(FilterKind.PEAK, 1000.0, 6.0, 1.41)
        assertEquals(6.0, spec.responseDb(1000.0, RATE), 0.01)
        assertEquals(0.0, spec.responseDb(50.0, RATE), 0.1)
        assertEquals(0.0, spec.responseDb(18000.0, RATE), 0.2)
    }

    @Test
    fun shelvesReachTheirGainAtTheEnds() {
        assertEquals(-4.0, FilterSpec(FilterKind.LOW_SHELF, 200.0, -4.0, 0.7).responseDb(20.0, RATE), 0.2)
        assertEquals(5.0, FilterSpec(FilterKind.HIGH_SHELF, 4000.0, 5.0, 0.7).responseDb(20000.0, RATE), 0.2)
    }

    @Test
    fun whatTheFilterDoesToAToneIsWhatItSays() {
        val spec = FilterSpec(FilterKind.PEAK, 250.0, -8.0, 2.0)
        for (hz in listOf(125.0, 250.0, 400.0)) {
            val chain = FilterChain(listOf(spec), RATE)
            val input = left(tone(hz, 1.0, 0.25))
            val output = ShortArray(input.size) { (chain.step(input[it] / 32768.0) * 32768).toInt().toShort() }
            val measured = rmsDb(output, RATE / 2) - rmsDb(input, RATE / 2)
            assertEquals("at $hz Hz", spec.responseDb(hz, RATE), measured, 0.05)
        }
    }
}

class SoundProcessorTest {
    @Test
    fun withNothingSetTheStreamIsNotTouched() {
        val pcm = tone(440.0, 0.1, 0.5)
        val processor = SoundProcessor()
        assertSame(pcm, processor.process(pcm))
        // On, but every band at zero: still nothing to do.
        processor.set(SoundSettings(on = true))
        assertSame(pcm, processor.process(pcm))
        // A correction that is switched off does not count either.
        processor.set(SoundSettings(roomOn = false, room = listOf(FilterSpec(FilterKind.PEAK, 100.0, -6.0, 2.0))))
        assertSame(pcm, processor.process(pcm))
    }

    @Test
    fun neverChangesWhatItIsGiven() {
        val pcm = tone(440.0, 0.1, 0.5)
        val copy = pcm.copyOf()
        val processor = SoundProcessor()
        processor.set(SoundSettings(on = true, bands = EqPreset.BASS.bands))
        assertNotSame(pcm, processor.process(pcm))
        assertTrue(pcm.contentEquals(copy))
    }

    @Test
    fun aLoweredBandLowersItsTone() {
        val bands = MutableList(10) { 0.0 }.also { it[5] = -6.0 }
        val processor = SoundProcessor()
        processor.set(SoundSettings(on = true, bands = bands))
        val input = tone(1000.0, 1.0, 0.5)
        val output = left(inChunks(processor, input))
        assertEquals(-6.0, rmsDb(output, RATE / 2) - rmsDb(left(input), RATE / 2), 0.1)
    }

    @Test
    fun aRaisedBandStandsOutByItsGainAndTheRestMakesRoom() {
        val bands = MutableList(10) { 0.0 }.also { it[5] = 6.0 }
        val settings = SoundSettings(on = true, bands = bands)
        val at1k = SoundProcessor().also { it.set(settings) }
        val at100 = SoundProcessor().also { it.set(settings) }
        val loud = rmsDb(left(inChunks(at1k, tone(1000.0, 1.0, 0.25))), RATE / 2)
        val rest = rmsDb(left(inChunks(at100, tone(100.0, 1.0, 0.25))), RATE / 2)
        assertEquals(6.0, loud - rest, 0.2)
        // The level came down by what the curve goes up, so full scale stays full scale.
        assertEquals(rmsDb(left(tone(1000.0, 1.0, 0.25))), loud, 0.2)
    }

    @Test
    fun fullScaleWithEverythingRaisedDoesNotClip() {
        val processor = SoundProcessor()
        processor.set(SoundSettings(on = true, bands = List(10) { 12.0 }))
        val output = left(inChunks(processor, tone(1000.0, 1.0, 1.0)))
        // A clipped or wrapped tone has harmonics; this one must still be a clean sine.
        val settled = output.copyOfRange(RATE / 2, RATE)
        val peak = settled.maxOf { abs(it.toInt()) }
        assertTrue("peak $peak", peak <= 32767 && peak > 20000)
        val rms = sqrt(settled.sumOf { (it / 32768.0).let { v -> v * v } } / settled.size)
        assertEquals("crest factor of a sine", sqrt(2.0), peak / 32768.0 / rms, 0.03)
        assertTrue(processor.limitedFrames > 0)
    }

    @Test
    fun turningItOffLeavesTheStreamAloneAgain() {
        val processor = SoundProcessor()
        processor.set(SoundSettings(on = true, bands = EqPreset.WARM.bands))
        val pcm = tone(440.0, 0.1, 0.5)
        assertNotSame(pcm, processor.process(pcm))
        processor.set(null)
        assertSame(pcm, processor.process(pcm))
    }

    @Test
    fun presetsAreRecognised() {
        assertEquals(EqPreset.FLAT, EqPreset.of(List(10) { 0.0 }))
        assertEquals(EqPreset.VOCAL, EqPreset.of(EqPreset.VOCAL.bands))
        assertNull(EqPreset.of(List(10) { 1.0 }))
    }
}

class SpectrumTest {
    @Test
    fun fftFindsATone() {
        val n = 1024
        val re = DoubleArray(n) { sin(2 * PI * 32 * it / n) }
        val im = DoubleArray(n)
        Fft.transform(re, im)
        val power = DoubleArray(n / 2) { re[it] * re[it] + im[it] * im[it] }
        assertEquals(32, power.indices.maxByOrNull { power[it] })
        assertEquals((n / 2.0) * (n / 2.0), power[32], 1e-6)
    }

    @Test
    fun aToneLandsInItsBand() {
        val levels = Bands.levels(left(tone(1000.0, 2.0, 0.5)), RATE)!!
        val loudest = levels.indices.maxByOrNull { levels[it] }!!
        assertEquals(1000.0, Bands.CENTRES[loudest], 1.0)
    }

    @Test
    fun pinkNoiseHasTheLevelItSaysAndTheSamePowerInEveryBand() {
        val noise = left(PinkNoise(1, -20.0).render(RATE * 20))
        assertEquals(-20.0, rmsDb(noise), 0.7)
        val levels = Bands.levels(noise, RATE)!!
        val from = Bands.CENTRES.indexOfFirst { it >= 60 }
        val part = levels.copyOfRange(from, levels.size)
        assertTrue("bands differ by ${part.max() - part.min()} dB", part.max() - part.min() < 2.5)
    }
}

class RoomTest {

    /**
     * What a microphone records of a test signal with [seconds] of noise in the room
     * [spec], the speaker [delayMs] late. [near]: held in front of the speaker.
     * [through]: the stream goes through this on its way out, as with a correction on.
     */
    private fun record(
        spec: String, delayMs: Int, seconds: Double, near: Boolean = false, through: SoundProcessor? = null
    ): ShortArray {
        val room = SimulatedRoom(spec).also { it.near = near }
        val signal = TestSignal(seconds)
        val parts = ArrayList<ShortArray>()
        parts += room.hear(ByteArray(delayMs * RATE / 1000 * 4))
        while (!signal.finished) {
            val pcm = signal.render(3840)
            parts += room.hear(through?.process(pcm) ?: pcm)
        }
        parts += room.hear(ByteArray(RATE * 4))
        val all = ShortArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(all, at)
            at += p.size
        }
        return all
    }

    /** The first step: close to the speaker. */
    private fun atSpeaker(spec: String): Measurement {
        val recording = record(spec, 1200, TestSignal.SPEAKER_S, near = true)
        val where = RoomAnalysis.locate(recording, RATE, TestSignal.SPEAKER_S)!!
        return RoomAnalysis.measure(recording, RATE, where, TestSignal.SPEAKER_S)!!
    }

    /** The second step: at the listening place, in six stretches. */
    private fun atSeat(spec: String, through: SoundProcessor? = null): Measurement {
        val recording = record(spec, 1800, TestSignal.ROOM_S, through = through)
        val where = RoomAnalysis.locate(recording, RATE, TestSignal.ROOM_S)!!
        return RoomAnalysis.measure(recording, RATE, where, TestSignal.ROOM_S, parts = 6)!!
    }

    private fun centred(filters: List<FilterSpec>): DoubleArray =
        DoubleArray(Bands.CENTRES.size) { Response.at(filters, Bands.CENTRES[it]) }.also { RoomAnalysis.centre(it) }

    /** How far [db] is from even between 100 Hz and 8 kHz. */
    private fun unevenness(db: DoubleArray): Double {
        val bands = Bands.CENTRES.indices.filter { Bands.CENTRES[it] in 100.0..8000.0 }
        return sqrt(bands.sumOf { db[it] * db[it] } / bands.size)
    }

    private val room = "hp=70;peak=120:8:3;peak=2500:-5:1.5;noise=-66;gain=-8"

    @Test
    fun theSignalIsSilenceThenPingsThenSilence() {
        val signal = TestSignal(8.0)
        // Whole periods only: six of 65536 samples.
        assertEquals(6, signal.periods)
        assertEquals(3.0 + 6 * 65536 / 48000.0 + 1.0, signal.seconds, 1e-9)
        val all = java.io.ByteArrayOutputStream()
        while (!signal.finished) all.write(signal.render(3840))
        val pcm = all.toByteArray()
        val l = left(pcm)
        val r = ShortArray(pcm.size / 4) { ((pcm[it * 4 + 3].toInt() shl 8) or (pcm[it * 4 + 2].toInt() and 0xFF)).toShort() }
        val start = RATE * 3
        val period = TestSignal.PERIOD
        assertTrue(l.take(start).all { it.toInt() == 0 } && r.take(start).all { it.toInt() == 0 })
        assertTrue(l.drop(start + 6 * period).all { it.toInt() == 0 } && r.drop(start + 6 * period).all { it.toInt() == 0 })
        // Left pings in the first half of each period, right in the second, never both at once.
        for (n in start until start + 6 * period) assertTrue(l[n].toInt() == 0 || r[n].toInt() == 0)
        assertTrue(rmsDb(l, start, start + period / 2) > -25)
        assertTrue(r.copyOfRange(start, start + period / 2).all { it.toInt() == 0 })
        assertTrue(rmsDb(r, start + period / 2, start + period) > -25)
        // Every period the same.
        for (n in 0 until period) assertEquals(l[start + n], l[start + 3 * period + n])
        // Never above the peak it is made for.
        val peak = 20 * log10(l.maxOf { abs(it.toInt()) } / 32768.0)
        assertEquals(TestSignal.LEVEL_DB, peak, 0.2)
    }

    @Test
    fun aPingSweepsFromBassToTop() {
        val signal = TestSignal(4.0)
        val all = java.io.ByteArrayOutputStream()
        while (!signal.finished) all.write(signal.render(3840))
        val l = left(all.toByteArray())
        val start = RATE * 3
        // Zero crossings early in the sweep are far apart, late ones close together.
        fun crossings(from: Int, to: Int) = (from + 1 until to).count { (l[it - 1] < 0) != (l[it] < 0) }
        val early = crossings(start + RATE / 20, start + RATE / 10)
        val late = crossings(start + RATE * 4 / 10, start + RATE * 45 / 100)
        assertTrue("early $early, late $late", late > early * 20)
        // The pings cover the bands the analysis reads, no hole anywhere.
        val ref = TestSignal.reference
        val used = Bands.CENTRES.indices.filter { Bands.CENTRES[it] in 31.0..16000.0 }
        val middle = ref[Bands.CENTRES.indices.minByOrNull { abs(Bands.CENTRES[it] - 1000) }!!]
        for (i in used) assertTrue("${Bands.CENTRES[i]} Hz: ${ref[i] - middle}", abs(ref[i] - middle) < 4.0)
    }

    @Test
    fun findsThePingsHoweverLateTheSpeakerPlaysThem() {
        for (seconds in listOf(TestSignal.SPEAKER_S, TestSignal.ROOM_S)) {
            for (delay in listOf(300, 1800, 6000)) {
                val where = RoomAnalysis.locate(record(room, delay, seconds), RATE, seconds)
                assertNotNull("delay $delay, $seconds s", where)
                // Like a sonar: to the millisecond.
                assertEquals("delay $delay, $seconds s", delay + 3000.0, where!!.start * 1000.0 / RATE, 2.0)
            }
        }
    }

    @Test
    fun aSpeakerTooQuietForTheRoomIsNotMeasured() {
        assertNull(RoomAnalysis.locate(record("noise=-40;gain=-45", 1000, TestSignal.SPEAKER_S), RATE, TestSignal.SPEAKER_S))
    }

    @Test
    fun aClippingMicrophoneIsNotMeasured() {
        val recording = record("noise=-70;gain=24", 1000, TestSignal.SPEAKER_S)
        val where = RoomAnalysis.locate(recording, RATE, TestSignal.SPEAKER_S)!!
        assertNull(RoomAnalysis.measure(recording, RATE, where, TestSignal.SPEAKER_S))
    }

    @Test
    fun measuresWhatSpeakerAndRoomDo() {
        val m = atSeat(room)
        val simulated = SimulatedRoom(room)
        val real = centred(simulated.speakerFilters + simulated.roomFilters)
        for (i in Bands.CENTRES.indices) {
            val hz = Bands.CENTRES[i]
            if (hz < 50 || hz > 12000) continue
            assertEquals("at ${hz.toInt()} Hz", real[i], m.db[i], 1.5)
        }
        assertTrue(m.aboveRoomDb > 20)
        // Nothing moved in this room, so nothing changed from stretch to stretch.
        assertTrue(Bands.CENTRES.indices.filter { Bands.CENTRES[it] in 50.0..12000.0 }.all { m.spread!![it] < 2.0 })
    }

    @Test
    fun aNarrowResonanceShowsAtItsRealHeight() {
        // A single room mode, a few Hz wide. A third of an octave would show little more than half of it.
        val m = atSeat("peak=60:10:8;noise=-66;gain=-12")
        val top = Bands.CENTRES.indices.filter { Bands.CENTRES[it] in 50.0..70.0 }.maxOf { m.db[it] }
        assertTrue("reads $top dB", top > 7.5)
    }

    @Test
    fun whatTheMicrophoneAddsIsNotTakenForTheRoom() {
        // A phone's microphone with a hump of its own and a dip, and a room with one resonance.
        val spec = "hp=60;mic=5000:6:1.5;mic=900:-4:2;peak=120:8:3;noise=-66;gain=-10"
        val speaker = atSpeaker(spec)
        val seat = atSeat(spec)

        val fooled = RoomCorrection.of(seat, null).filters
        assertTrue("without the first step the microphone is corrected: $fooled", fooled.any { it.hz > 600 })

        val filters = RoomCorrection.of(seat, speaker).filters
        assertTrue("only the room is corrected: $filters", filters.none { it.hz > 400 })
        assertTrue("$filters", filters.any { it.hz in 100.0..145.0 && it.gainDb < -5 })
    }

    @Test
    fun everyFilterBelongsToSomethingTheRoomDoes() {
        // A coloured microphone, a resonance and a broad dip of the room: the room as the emulator tests have it.
        val spec = "hp=70;mic=6000:5:2;mic=900:-4:2;peak=120:8:3;peak=2500:-5:1.5;noise=-66;gain=-10"
        val filters = RoomCorrection.of(atSeat(spec), atSpeaker(spec)).filters
        assertTrue("$filters", filters.size in 2..3)
        for (f in filters) {
            assertTrue("$f", (f.hz in 105.0..140.0 && f.gainDb < -5) || (f.hz in 1800.0..3400.0 && f.gainDb > 1.5))
        }
    }

    @Test
    fun bassThePhoneCannotHearAtTheSpeakerIsNotCutAway() {
        // A port at the back: up close the phone hears little of the deep bass, at the seat it is all there.
        val speaker = measurement({ if (it < 100) -6.0 else 0.0 })
        val seat = measurement({ 0.0 })
        assertTrue(RoomCorrection.wanted(seat, speaker).all { abs(it) < 0.5 })
        // A resonance on top of it is still cut, by what both measurements agree on.
        val boomy = measurement({ if (it in 55.0..70.0) 9.0 else 0.0 })
        val wanted = RoomCorrection.wanted(boomy, speaker)
        val at62 = Bands.CENTRES.indices.minByOrNull { abs(Bands.CENTRES[it] - 62) }!!
        assertEquals(-9.0, wanted[at62], 0.5)
        val at88 = Bands.CENTRES.indices.minByOrNull { abs(Bands.CENTRES[it] - 88) }!!
        assertEquals(0.0, wanted[at88], 0.5)
    }

    @Test
    fun theSpeakersOwnVoiceIsNotTakenForTheRoom() {
        val spec = "hp=60;speaker=3000:5:1.2;peak=120:8:3;noise=-66;gain=-10"
        val filters = RoomCorrection.of(atSeat(spec), atSpeaker(spec)).filters
        assertTrue("$filters", filters.none { it.hz > 400 })
    }

    @Test
    fun theCorrectionEvensTheRoomOut() {
        val spec = "hp=70;mic=6000:5:2;peak=120:8:3;peak=2500:-5:1.5;noise=-66;gain=-10"
        val speaker = atSpeaker(spec)
        val seat = atSeat(spec)
        val correction = RoomCorrection.of(seat, speaker)
        assertTrue(correction.filters.isNotEmpty() && correction.filters.size <= RoomCorrection.MAX_FILTERS)
        val boom = correction.filters.minByOrNull { abs(it.hz - 120) }!!
        assertTrue("cut at the room's peak: $boom", boom.hz in 105.0..135.0 && boom.gainDb < -5)

        // The proof: the same room again, the noise now going through the correction.
        val processor = SoundProcessor().also { it.set(SoundSettings(roomOn = true, room = correction.filters)) }
        val after = RoomCorrection.deviation(atSeat(spec, processor), speaker)
        val before = unevenness(correction.before)
        val now = unevenness(after.db)
        assertTrue("uneven by $before dB before, $now dB after", now < before / 2 && now < 1.2)
        // And what was promised is what was measured.
        for (i in Bands.CENTRES.indices) {
            if (Bands.CENTRES[i] in 100.0..8000.0) {
                assertEquals("at ${Bands.CENTRES[i].toInt()} Hz", correction.after[i], after.db[i], 1.5)
            }
        }
    }

    @Test
    fun whatChangesWithThePlaceIsCorrectedLess() {
        // A peak that is there at one place and a dip at the next: on average a hump, at no seat the truth.
        val spec = "wander=300:9:2;noise=-66;gain=-10"
        val seat = atSeat(spec)
        val at300 = Bands.CENTRES.indices.minByOrNull { abs(Bands.CENTRES[it] - 300) }!!
        assertTrue("spread ${seat.spread!![at300]} dB", seat.spread!![at300] > 6)
        val careful = RoomCorrection.wanted(seat)[at300]
        val blind = RoomCorrection.wanted(Measurement(seat.db, seat.snr))[at300]
        assertTrue("with the spread $careful dB, without $blind dB", blind < -4 && careful > blind / 2)
    }

    private fun measurement(db: (Double) -> Double, snr: Double = 30.0, spread: ((Double) -> Double)? = null) = Measurement(
        DoubleArray(Bands.CENTRES.size) { db(Bands.CENTRES[it]) }, DoubleArray(Bands.CENTRES.size) { snr },
        spread = spread?.let { s -> DoubleArray(Bands.CENTRES.size) { s(Bands.CENTRES[it]) } }
    )

    @Test
    fun aDipThatComesAndGoesIsNotFilled() {
        val dip = { hz: Double -> if (hz in 140.0..160.0) -6.0 else 0.0 }
        val steady = RoomCorrection.wanted(measurement(dip, spread = { 1.0 }))
        val wandering = RoomCorrection.wanted(measurement(dip, spread = { if (it in 140.0..160.0) 7.0 else 1.0 }))
        assertEquals(RoomCorrection.MAX_BOOST_DB, steady.max(), 0.01)
        assertEquals(0.0, wandering.max(), 0.01)
    }

    @Test
    fun aSmallSpeakerIsNotAskedForBassItDoesNotHave() {
        // Fades out below 100 Hz, as a small speaker does.
        val wanted = RoomCorrection.wanted(measurement({ if (it < 100) -6 * (100 / it) else 0.0 }))
        for (i in Bands.CENTRES.indices) {
            if (Bands.CENTRES[i] < 90) assertTrue("raised at ${Bands.CENTRES[i]} Hz", wanted[i] <= 0.0)
        }
        assertTrue(RoomCorrection.fit(wanted).all { it.gainDb <= 3.0 })
    }

    @Test
    fun whereTheSpeakerFadesOutIsReadFromTheSpeakerItself() {
        // Up close the speaker reaches down to 60 Hz. At the seat the room takes 80 to 110 Hz away.
        val speaker = measurement({ if (it < 60) -12.0 else 0.0 })
        val seat = measurement({ if (it < 60) -12.0 else if (it in 80.0..110.0) -6.0 else 0.0 })
        val wanted = RoomCorrection.wanted(seat, speaker)
        for (i in Bands.CENTRES.indices) {
            val hz = Bands.CENTRES[i]
            if (hz < 58) assertTrue("raised at $hz Hz", wanted[i] <= 0.0)
            if (hz in 85.0..105.0) assertTrue("the room's dip at $hz Hz is filled", wanted[i] > 3.0)
        }
    }

    @Test
    fun peaksAreCutMoreThanDipsAreFilled() {
        val wanted = RoomCorrection.wanted(measurement({
            when (it) {
                in 110.0..140.0 -> 14.0
                in 200.0..260.0 -> -12.0
                else -> 0.0
            }
        }))
        assertEquals(-RoomCorrection.MAX_CUT_DB, wanted.min(), 0.01)
        assertEquals(RoomCorrection.MAX_BOOST_DB, wanted.max(), 0.01)
    }

    @Test
    fun theTopIsLeftToTheSpeaker() {
        val wanted = RoomCorrection.wanted(measurement({ if (it > 6000) -8.0 else 0.0 }))
        for (i in Bands.CENTRES.indices) {
            if (Bands.CENTRES[i] > 8000) assertTrue(wanted[i] <= 0.0)
            if (Bands.CENTRES[i] > 10500) assertEquals(0.0, wanted[i], 0.0)
        }
    }

    @Test
    fun bandsDrownedInTheRoomsNoiseAreLeftAlone() {
        val wanted = RoomCorrection.wanted(measurement({ if (it < 200) 6.0 else 0.0 }, snr = 3.0))
        assertTrue(wanted.all { it == 0.0 })
        assertTrue(RoomCorrection.fit(wanted).isEmpty())
    }

    @Test
    fun aFlatRoomNeedsNoFilters() {
        assertTrue(RoomCorrection.of(measurement({ 0.0 }), null).filters.isEmpty())
        assertTrue(RoomCorrection.of(measurement({ 0.0 }), measurement({ 0.0 })).filters.isEmpty())
    }

    @Test
    fun howBrightTheSpeakerIsStaysItsOwn() {
        // Darker by 2 dB per octave above 300 Hz, as a speaker may be, or as a room with thick carpets makes it.
        val tilt = { hz: Double -> if (hz > 300) -2 * kotlin.math.ln(hz / 300) / kotlin.math.ln(2.0) else 0.0 }
        val dark = measurement(tilt)
        assertTrue("wanted", RoomCorrection.wanted(dark).all { abs(it) < 0.5 })
        assertTrue("alone", RoomCorrection.of(dark, null).filters.isEmpty())
        // The same when it is the room that darkens the sound and the speaker up close is flat,
        assertTrue("the room's tilt", RoomCorrection.of(dark, measurement({ 0.0 })).filters.isEmpty())
        // and when the speaker itself is that dark in a room that adds nothing.
        assertTrue("the speaker's tilt", RoomCorrection.of(dark, dark).filters.isEmpty())
        // A hump on top of that tilt is still found.
        val filters = RoomCorrection.of(measurement({ tilt(it) + if (it in 110.0..140.0) 8.0 else 0.0 }), null).filters
        assertTrue("$filters", filters.any { it.hz in 100.0..150.0 && it.gainDb < -5 })
        assertTrue("$filters", filters.none { it.hz > 300 })
    }

    @Test
    fun theFiltersFollowWhatIsAskedFor() {
        val asked = FilterSpec(FilterKind.PEAK, 160.0, -7.0, 2.0)
        val wanted = DoubleArray(Bands.CENTRES.size) { asked.responseDb(Bands.CENTRES[it], RATE) }
        val filters = RoomCorrection.fit(wanted)
        for (i in Bands.CENTRES.indices) {
            assertEquals("at ${Bands.CENTRES[i]} Hz", wanted[i], Response.at(filters, Bands.CENTRES[i]), 1.0)
        }
    }
}
