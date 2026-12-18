package de.tomkainz.sonoslive

import de.tomkainz.sonoslive.sound.Blend
import de.tomkainz.sonoslive.sound.Loudness
import de.tomkainz.sonoslive.sound.RawRoom
import de.tomkainz.sonoslive.sound.TargetCurve
import de.tomkainz.sonoslive.sound.Wav
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** What came with 2.0-alpha23 and does not need a phone to be checked. */
class NewPartsTest {

    // ---- Loudness ---------------------------------------------------------

    private fun tone(seconds: Double, amplitude: Float, rate: Int = 48000, hz: Double = 1000.0) =
        FloatArray((seconds * rate).toInt()) { (amplitude * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun level(samples: FloatArray, rate: Int = 48000): Loudness.Level? {
        val meter = Loudness.Meter(rate)
        // In pieces of an odd size, as a decoder delivers them.
        var at = 0
        while (at < samples.size) {
            val n = minOf(1777, samples.size - at)
            meter.feed(samples.copyOfRange(at, at + n), n, 1)
            at += n
        }
        return meter.level()
    }

    @Test
    fun `a tone is measured at its level`() {
        // A sine at 0.5 has a mean square of 0.125: -9 dB.
        val found = level(tone(3.0, 0.5f))!!
        assertEquals(-9.03, found.db, 0.2)
        assertEquals(0.5f, found.peak, 0.01f)
    }

    @Test
    fun `silence has no level`() {
        assertNull(level(FloatArray(48000 * 2)))
        assertNull(level(FloatArray(100)))
    }

    @Test
    fun `a long quiet opening does not make a title count as quiet`() {
        val loud = tone(4.0, 0.5f)
        val withOpening = tone(8.0, 0.004f) + loud
        assertEquals(level(loud)!!.db, level(withOpening)!!.db, 0.5)
    }

    @Test
    fun `deep rumble counts for less than music`() {
        assertTrue(level(tone(3.0, 0.5f, hz = 25.0))!!.db < level(tone(3.0, 0.5f))!!.db - 9)
    }

    @Test
    fun `a quiet title comes up and a loud one goes down`() {
        assertEquals(-9.0, Loudness.gainDb(Loudness.Level(-9.0, 0.5f)), 0.01)
        assertEquals(4.0, Loudness.gainDb(Loudness.Level(-22.0, 0.3f)), 0.01)
        // No further than the limits.
        assertEquals(Loudness.MAX_DOWN_DB, Loudness.gainDb(Loudness.Level(-2.0, 1f)), 0.01)
        assertEquals(Loudness.MAX_UP_DB, Loudness.gainDb(Loudness.Level(-40.0, 0.05f)), 0.01)
    }

    @Test
    fun `a title is never raised into clipping`() {
        // Quiet on average, but with a peak at -2 dB: no more than 2 dB up.
        val gain = Loudness.gainDb(Loudness.Level(-26.0, 0.794f))
        assertEquals(2.0, gain, 0.05)
        assertEquals(0.0, Loudness.gainDb(Loudness.Level(-26.0, 1f)), 0.001)
    }

    // ---- One title into the next -----------------------------------------

    private fun pcm(frames: Int, value: Int): ByteArray {
        val out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames * 2) { out.putShort(value.toShort()) }
        return out.array()
    }

    private fun near(expected: Int, actual: Int, by: Int) = assertTrue("$actual is not within $by of $expected", abs(actual - expected) <= by)

    private fun sample(data: ByteArray, at: Int) = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getShort(at * 2).toInt()

    @Test
    fun `the powers of both titles add up to one all the way`() {
        for (step in 0..10) {
            val (out, into) = Blend.gains(step / 10f)
            assertEquals(1f, out * out + into * into, 0.0001f)
        }
        assertEquals(1f to 0f, Blend.gains(0f).let { it.first to abs(it.second) })
        assertEquals(0f, Blend.gains(1f).first, 0.0001f)
        // Beyond the ends nothing more happens.
        assertEquals(Blend.gains(1f), Blend.gains(3f))
    }

    @Test
    fun `mixing moves evenly from the first loudness to the last`() {
        val a = pcm(101, 10000)
        val out = ByteArray(a.size)
        Blend.mix(a, 1f, 0f, null, 0f, 0f, out, 101)
        near(10000, sample(out, 0), 2)
        near(5000, sample(out, 100), 2)
        near(0, sample(out, 200), 2)
        // Left and right alike.
        assertEquals(sample(out, 100), sample(out, 101))
    }

    @Test
    fun `two titles are added and loud sums bend instead of breaking`() {
        val out = ByteArray(40)
        Blend.mix(pcm(10, 8000), 1f, 1f, pcm(10, 4000), 1f, 1f, out, 10)
        near(12000, sample(out, 6), 2)
        Blend.mix(pcm(10, 30000), 1f, 1f, pcm(10, 30000), 1f, 1f, out, 10)
        val loud = sample(out, 6)
        assertTrue("$loud", loud in 30000..32767)
        Blend.mix(pcm(10, -30000), 1f, 1f, pcm(10, -30000), 1f, 1f, out, 10)
        assertTrue(sample(out, 6) in -32768..-30000)
    }

    @Test
    fun `mixing in place works`() {
        val a = pcm(8, 12000)
        Blend.mix(a, 0.5f, 0.5f, null, 0f, 0f, a, 8)
        near(6000, sample(a, 3), 2)
    }

    @Test
    fun `what is not too loud passes the bend as it is`() {
        assertEquals(0.5f, Blend.soft(0.5f), 0f)
        assertEquals(-0.8f, Blend.soft(-0.8f), 0f)
        assertTrue(Blend.soft(5f) < 1f)
        assertTrue(Blend.soft(1.2f) > Blend.soft(1.0f))
    }

    // ---- The file the speech output writes -------------------------------

    private fun wav(rate: Int, channels: Int, samples: ShortArray, extraChunk: Boolean = false, bits: Int = 16): ByteArray {
        val data = samples.size * 2
        val extra = if (extraChunk) 8 + 5 + 1 else 0
        val b = ByteBuffer.allocate(44 + extra + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + extra + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(bits.toShort())
        // An odd chunk in between, padded to an even length.
        if (extraChunk) b.put("LIST".toByteArray()).putInt(5).put(ByteArray(6))
        b.put("data".toByteArray()).putInt(data)
        samples.forEach { b.putShort(it) }
        return b.array()
    }

    @Test
    fun `a wav file is read`() {
        val sound = Wav.read(wav(22050, 1, shortArrayOf(1, -2, 3, 4)))!!
        assertEquals(22050, sound.rate)
        assertEquals(listOf<Short>(1, -2, 3, 4), sound.samples.toList())
    }

    @Test
    fun `of two channels the first is taken, and other chunks are stepped over`() {
        val sound = Wav.read(wav(24000, 2, shortArrayOf(10, 99, 20, 99, 30, 99), extraChunk = true))!!
        assertEquals(listOf<Short>(10, 20, 30), sound.samples.toList())
    }

    @Test
    fun `what is no 16 bit wav file is not read`() {
        assertNull(Wav.read(ByteArray(10)))
        assertNull(Wav.read("this is surely not a sound file at all, is it".toByteArray()))
        assertNull(Wav.read(wav(22050, 1, shortArrayOf(1, 2), bits = 8)))
    }

    @Test
    fun `a file whose header claims more than it holds is read to its end`() {
        val bytes = wav(22050, 1, shortArrayOf(5, 6, 7, 8))
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 1_000_000)
        assertEquals(4, Wav.read(bytes)!!.samples.size)
    }

    @Test
    fun `a voice is brought to the stream's rate`() {
        val slow = Wav.Sound(24000, ShortArray(2400) { (it % 100).toShort() })
        val fast = Wav.resample(slow, 48000)
        assertEquals(4800, fast.size)
        assertEquals(slow.samples[10], fast[20])
        // Between two samples: the middle.
        near(10, fast[21].toInt(), 1)
        // The same rate: nothing to do.
        assertTrue(Wav.resample(slow, 24000) === slow.samples)
    }

    // ---- Lyrics -----------------------------------------------------------

    @Test
    fun `timed lines are read`() {
        val lines = LyricsText.parseTimed("[ti:Name]\n[00:01.03] First\n[00:04.98]Second\n\n[01:02.5] Third\n[02:00] Fourth\n[03:10.123] Fifth")
        assertEquals(listOf(1030L, 4980L, 62500L, 120000L, 190123L), lines.map { it.ms })
        assertEquals(listOf("First", "Second", "Third", "Fourth", "Fifth"), lines.map { it.text })
    }

    @Test
    fun `a line with several times is sung several times`() {
        val lines = LyricsText.parseTimed("[00:10.00][00:50.00] Refrain\n[00:30.00] Verse [not a time]")
        assertEquals(listOf(10000L to "Refrain", 30000L to "Verse [not a time]", 50000L to "Refrain"), lines.map { it.ms to it.text })
    }

    @Test
    fun `the line that is sung is found`() {
        val text = LyricsText(LyricsText.parseTimed("[00:05.00] a\n[00:10.00] b\n[00:20.00] c"), "")
        assertEquals(-1, text.lineAt(0))
        assertEquals(-1, text.lineAt(4999))
        assertEquals(0, text.lineAt(5000))
        assertEquals(0, text.lineAt(9999))
        assertEquals(1, text.lineAt(10000))
        assertEquals(2, text.lineAt(999999))
        assertEquals(-1, LyricsText(emptyList(), "plain").lineAt(100))
    }

    @Test
    fun `the answer of the site is read`() {
        val timed = LyricsText.fromAnswer("""{"id":1,"trackName":"T","instrumental":false,"plainLyrics":"one\ntwo","syncedLyrics":"[00:01.00] one\n[00:02.00] two"}""")!!
        assertTrue(timed.timed)
        assertEquals(2, timed.lines.size)
        assertEquals("one\ntwo", timed.plain)
        val plain = LyricsText.fromAnswer("""{"plainLyrics":"only words","syncedLyrics":null}""")!!
        assertFalse(plain.timed)
        assertEquals("only words", plain.plain)
        assertNull(LyricsText.fromAnswer("""{"instrumental":true,"plainLyrics":null,"syncedLyrics":null}"""))
        assertNull(LyricsText.fromAnswer("not json"))
        assertNull(LyricsText.fromAnswer("[1,2]"))
    }

    @Test
    fun `the site is asked with title, artist, album and length`() {
        assertEquals(
            "https://lrclib.net/api/get?track_name=Caf%C3%A9+%26+Bar&artist_name=A%2FB&album_name=X+Y&duration=201",
            Lyrics.address("Café & Bar", "A/B", "X Y", 200_600)
        )
        assertEquals("https://lrclib.net/api/get?track_name=T&artist_name=", Lyrics.address("T", "", "", 0))
        assertEquals("https://lrclib.net/api/search?track_name=T", Lyrics.searchAddress("T", ""))
    }

    @Test
    fun `of a search the first hit with words counts`() {
        val hit = Lyrics.firstOf("""[{"id":1,"plainLyrics":null,"syncedLyrics":""},{"id":2,"plainLyrics":"words","syncedLyrics":null}]""")
        assertNotNull(hit)
        assertEquals("words", LyricsText.fromAnswer(hit!!)!!.plain)
        assertNull(Lyrics.firstOf("[]"))
        assertNull(Lyrics.firstOf("""{"statusCode":500}"""))
    }

    @Test
    fun `the same title is kept under the same name however it is written`() {
        assertEquals(Lyrics.key("Song", "Artist"), Lyrics.key("song", " ARTIST "))
        assertFalse(Lyrics.key("Song", "Artist") == Lyrics.key("Song", "Other"))
        assertTrue(Lyrics.key("a/b?c", "..").matches(Regex("[0-9a-f]{20}")))
    }

    // ---- Silence ----------------------------------------------------------

    @Test
    fun `silence is counted from the last sound`() {
        val watch = QuietWatch(1000)
        assertEquals(0, watch.quietMs(1000))
        assertEquals(500, watch.quietMs(1500))
        watch.heard(0, 2000)
        watch.heard(QuietWatch.AUDIBLE - 1, 2500)
        assertEquals(2000, watch.quietMs(3000))
        watch.heard(QuietWatch.AUDIBLE, 3000)
        assertEquals(0, watch.quietMs(3000))
        assertEquals(60_000, watch.quietMs(63_000))
        // A clock that steps back does not make it negative.
        assertEquals(0, watch.quietMs(10))
    }

    // ---- System check -----------------------------------------------------

    @Test
    fun `the band is named by its frequency`() {
        assertEquals("2,4", SystemCheck.band(2437))
        assertEquals("5", SystemCheck.band(5180))
        assertEquals("5", SystemCheck.band(5885))
        assertEquals("6", SystemCheck.band(5955))
    }

    @Test
    fun `a weak signal counts before the band`() {
        assertEquals(SystemCheck.Signal.FINE, SystemCheck.rate(5180, -55))
        assertEquals(SystemCheck.Signal.SLOW_BAND, SystemCheck.rate(2412, -55))
        assertEquals(SystemCheck.Signal.WEAK, SystemCheck.rate(2412, -80))
        assertEquals(SystemCheck.Signal.WEAK, SystemCheck.rate(5180, -80))
    }

    @Test
    fun `phone and speaker are in one network if the first three parts agree`() {
        assertTrue(SystemCheck.sameNet("192.168.1.74", "192.168.1.32"))
        assertFalse(SystemCheck.sameNet("192.168.2.5", "192.168.1.32"))
        // What cannot be compared is not complained about.
        assertTrue(SystemCheck.sameNet("fe80::1", "192.168.1.32"))
    }

    // ---- The tone the room correction aims for -----------------------------

    private val bands = de.tomkainz.sonoslive.sound.Bands.CENTRES
    private fun at(hz: Double) = bands.indices.minByOrNull { abs(bands[it] - hz) }!!
    private fun evenRoom() = de.tomkainz.sonoslive.sound.Measurement(DoubleArray(bands.size), DoubleArray(bands.size) { 30.0 })

    @Test
    fun `neutral asks for nothing, warm for more bass and softer treble, bright for the opposite`() {
        for (hz in listOf(40.0, 300.0, 1000.0, 9000.0)) assertEquals(0.0, TargetCurve.NEUTRAL.db(hz), 0.0)
        assertEquals(3.0, TargetCurve.WARM.db(30.0), 0.25)
        assertEquals(0.0, TargetCurve.WARM.db(700.0), 0.25)
        assertEquals(-2.0, TargetCurve.WARM.db(16000.0), 0.25)
        assertTrue(TargetCurve.WARM.db(140.0) in 1.0..2.0)
        assertEquals(-1.5, TargetCurve.BRIGHT.db(30.0), 0.2)
        assertEquals(2.5, TargetCurve.BRIGHT.db(16000.0), 0.25)
        // Broad and without a hump: from the bass to the middle it only ever falls, and never goes past what it is heading for.
        val steps = (0..60).map { TargetCurve.WARM.db(20.0 * Math.pow(700.0 / 20.0, it / 60.0)) }
        assertTrue(steps.zipWithNext().all { (low, high) -> high <= low + 1e-9 })
        assertTrue(steps.all { it in -0.3..3.01 })
    }

    @Test
    fun `an even room is left alone for neutral and only given the tone for the others`() {
        val room = evenRoom()
        assertTrue(de.tomkainz.sonoslive.sound.RoomCorrection.wanted(room, null).all { it == 0.0 })
        assertTrue(de.tomkainz.sonoslive.sound.RoomCorrection.of(room, null).filters.isEmpty())
        val warm = de.tomkainz.sonoslive.sound.RoomCorrection.of(room, null, TargetCurve.WARM)
        assertEquals(TargetCurve.WARM.filters, warm.filters)
        // What it leaves is the tone asked for, at every band.
        for (i in bands.indices) assertEquals(TargetCurve.WARM.db(bands[i]), warm.after[i], 1e-6)
        assertTrue("${warm.after[at(63.0)]}", warm.after[at(63.0)] > 2.0)
        assertTrue("${warm.after[at(8000.0)]}", warm.after[at(8000.0)] < -1.0)
    }

    @Test
    fun `a room with a boom gets the same narrow filter for every tone, and the tone on top`() {
        val room = de.tomkainz.sonoslive.sound.Measurement(
            DoubleArray(bands.size) { if (bands[it] in 100.0..140.0) 8.0 else 0.0 }, DoubleArray(bands.size) { 30.0 }
        )
        val even = de.tomkainz.sonoslive.sound.RoomCorrection.of(room, null)
        val bright = de.tomkainz.sonoslive.sound.RoomCorrection.of(room, null, TargetCurve.BRIGHT)
        assertTrue(even.filters.isNotEmpty())
        assertTrue(even.filters.all { it.kind == de.tomkainz.sonoslive.sound.FilterKind.PEAK })
        assertEquals(even.filters + TargetCurve.BRIGHT.filters, bright.filters)
    }

    @Test
    fun `a correction keeps the kind of each of its filters`() {
        val peak = de.tomkainz.sonoslive.sound.FilterSpec(de.tomkainz.sonoslive.sound.FilterKind.PEAK, 125.0, -6.1, 2.9)
        val settings = de.tomkainz.sonoslive.sound.SoundSettings(roomOn = true, room = listOf(peak) + TargetCurve.WARM.filters)
        assertEquals(settings.room, Sound.decode(Sound.encode(settings, null)).first.room)
        // As versions before this one wrote it: three numbers, a peak.
        val old = """{"on":false,"roomOn":true,"room":[[125.0,-6.1,2.9]]}"""
        assertEquals(listOf(peak), Sound.decode(old).first.room)
        // A kind this version does not know is left out, the rest stays.
        val later = """{"on":false,"roomOn":true,"room":[[125.0,-6.1,2.9],[90.0,2.0,1.0,"NOTCH"]]}"""
        assertEquals(listOf(peak), Sound.decode(later).first.room)
    }

    // ---- Places to listen from ---------------------------------------------

    @Test
    fun `the places come back as they were written`() {
        val slots = listOf(
            RoomSlot("Sofa", TargetCurve.WARM, """{"on":true}""", null),
            RoomSlot("Desk \"left\"", TargetCurve.NEUTRAL, "", """{"room":1}""")
        )
        val (active, back) = Sound.decodeSlots(Sound.encodeSlots(1, slots))
        assertEquals(1, active)
        assertEquals(listOf("Sofa", "Desk \"left\""), back.map { it.name })
        assertEquals(listOf(TargetCurve.WARM, TargetCurve.NEUTRAL), back.map { it.target })
        assertEquals("""{"on":true}""", back[0].sound)
        assertNull(back[0].raw)
        assertEquals("""{"room":1}""", back[1].raw)
        // A target this version does not know is taken for neutral, and no more places than there may be.
        val odd = Sound.decodeSlots("""{"active":0,"list":[{"name":"a","target":"LOUD","sound":""},{"nameless":1}]}""")
        assertEquals(1, odd.second.size)
        assertEquals(TargetCurve.NEUTRAL, odd.second[0].target)
    }

    @Test
    fun `what the microphone heard comes back, and the same correction follows from it`() {
        val room = de.tomkainz.sonoslive.sound.Measurement(
            DoubleArray(bands.size) { if (bands[it] in 90.0..140.0) 7.0 else 0.0 }, DoubleArray(bands.size) { 25.0 }, 31.5, 0,
            DoubleArray(bands.size) { 1.0 }
        )
        val speaker = de.tomkainz.sonoslive.sound.Measurement(DoubleArray(bands.size), DoubleArray(bands.size) { 40.0 })
        val back = Sound.decodeRaw(Sound.encodeRaw(RawRoom(room, speaker)))
        assertEquals(room.db.toList(), back.room.db.toList())
        assertEquals(room.spread!!.toList(), back.room.spread!!.toList())
        assertEquals(31.5, back.room.aboveRoomDb, 0.0)
        assertNotNull(back.speaker)
        val first = de.tomkainz.sonoslive.sound.RoomCorrection.of(room, speaker, TargetCurve.WARM)
        val second = de.tomkainz.sonoslive.sound.RoomCorrection.of(back.room, back.speaker, TargetCurve.WARM)
        assertTrue(first.filters.isNotEmpty())
        assertEquals(first.filters, second.filters)
        // Without the speaker up close.
        assertNull(Sound.decodeRaw(Sound.encodeRaw(RawRoom(room, null))).speaker)
        assertTrue(runCatching { Sound.decodeRaw("""{"room":{"db":[1,2],"snr":[1,2]}}""") }.isFailure)
    }

    @Test
    fun `the target of a correction is kept with its curves`() {
        val curves = RoomCurves(List(bands.size) { 1.0 }, List(bands.size) { 0.0 }, target = TargetCurve.BRIGHT.name)
        val settings = de.tomkainz.sonoslive.sound.SoundSettings()
        assertEquals("BRIGHT", Sound.decode(Sound.encode(settings, curves)).second!!.target)
        // Written before there were targets.
        val old = Sound.encode(settings, curves).replace(""","target":"BRIGHT"""", "")
        assertFalse(old.contains("target"))
        assertEquals("NEUTRAL", Sound.decode(old).second!!.target)
    }

    // ---- All speakers as loud as the main one ------------------------------

    @Test
    fun `everyone is brought to the main speaker's volume`() {
        val members = listOf(VolumeMember("a", "A", 20), VolumeMember("b", "B", 35), VolumeMember("c", "C", null), VolumeMember("d", "D", 20))
        assertEquals(mapOf("b" to 20), GroupVolume.levelled(members, 20))
        assertEquals(mapOf("a" to 50, "b" to 50, "d" to 50), GroupVolume.levelled(members, 50))
        // The main speaker has not said how loud it is: the average of the others.
        assertEquals(mapOf("a" to 25, "b" to 25, "d" to 25), GroupVolume.levelled(members, null))
        assertTrue(GroupVolume.levelled(listOf(VolumeMember("c", "C", null)), null).isEmpty())
    }
}
