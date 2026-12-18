package de.tomkainz.sonoslive

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import de.tomkainz.sonoslive.sound.Blend
import de.tomkainz.sonoslive.sound.Loudness
import de.tomkainz.sonoslive.sound.ToStreamFormat
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.pow

/** Reads the sound out of a file, buffer by buffer, as the decoder gives it. */
private class Decoder(context: Context, track: Track) {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var idle = 0

    var rate: Int
        private set
    var channels: Int
        private set
    private var floats = false

    /** The decoder's format changed: who converts has to start anew. */
    var changed = false

    /** The last buffer, interleaved, from -1 to 1. */
    var samples = FloatArray(0)
        private set
    var frames = 0
        private set
    var atMs = 0L
        private set
    var ended = false
        private set
    val mime: String

    init {
        try {
            extractor.setDataSource(context, track.uri, null)
            val audio = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("no audio in the file")
            extractor.selectTrack(audio)
            val format = extractor.getTrackFormat(audio)
            mime = format.getString(MediaFormat.KEY_MIME)!!
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            runCatching { extractor.release() }
            throw e
        }
    }

    fun seek(ms: Long) {
        extractor.seekTo(ms * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        codec.flush()
        inputDone = false
        ended = false
        idle = 0
        frames = 0
    }

    /** One round: something in, something out. True if [samples] holds a new buffer. */
    fun step(): Boolean {
        frames = 0
        if (ended) return false
        if (!inputDone) {
            val slot = codec.dequeueInputBuffer(5_000)
            if (slot >= 0) {
                val size = extractor.readSampleData(codec.getInputBuffer(slot)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        val out = codec.dequeueOutputBuffer(info, 5_000)
        when {
            out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val now = codec.outputFormat
                rate = now.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = now.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                floats = now.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    now.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                changed = true
            }
            out >= 0 -> {
                idle = 0
                val buffer = codec.getOutputBuffer(out)!!
                buffer.position(info.offset).limit(info.offset + info.size)
                buffer.order(ByteOrder.nativeOrder())
                val count = info.size / (if (floats) 4 else 2)
                if (samples.size < count) samples = FloatArray(count)
                if (floats) buffer.asFloatBuffer().get(samples, 0, count)
                else {
                    val shorts = buffer.asShortBuffer()
                    for (i in 0 until count) samples[i] = shorts.get(i) / 32768f
                }
                codec.releaseOutputBuffer(out, false)
                frames = count / channels
                if (frames > 0) atMs = info.presentationTimeUs / 1000
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                return frames > 0
            }
            // Nothing more goes in and nothing comes out any more: some decoders never say that they are through.
            inputDone && ++idle > 200 -> ended = true
        }
        return false
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { extractor.release() }
    }
}

/**
 * One title as the stream wants it: 48 kHz, 16 bit, left and right, in pieces of any size,
 * and at the loudness [Levels] has found for it.
 */
internal class Deck(context: Context, val track: Track) {
    private val decoder = Decoder(context, track)
    private var convert = ToStreamFormat(decoder.rate, decoder.channels, LiveStreamServer.RATE)
    private var pending = ByteArray(0)
    private var at = 0
    private var length = 0

    /** How loud it plays now, and where that is heading: a level that arrives late is eased in. */
    private var gain = Levels.gain(track) ?: 1f

    val ended get() = decoder.ended && at >= length
    val positionMs get() = decoder.atMs
    val describe get() = "${decoder.mime}, ${decoder.rate} Hz, ${decoder.channels} ch"

    fun seek(ms: Long) {
        decoder.seek(ms)
        convert = ToStreamFormat(decoder.rate, decoder.channels, LiveStreamServer.RATE)
        at = 0
        length = 0
    }

    /**
     * Up to [bytes] bytes into [out] from [offset] on. Less than asked for only if the title
     * is through ([ended]) or [alive] said to stop.
     */
    fun fill(out: ByteArray, offset: Int, bytes: Int, alive: () -> Boolean): Int {
        var done = 0
        while (done < bytes) {
            if (at >= length) {
                if (decoder.ended || !alive()) break
                decode()
                continue
            }
            val n = minOf(bytes - done, length - at)
            System.arraycopy(pending, at, out, offset + done, n)
            at += n
            done += n
        }
        return done
    }

    /** Decodes the first sound ahead of time, so that the title starts without a wait when its turn comes. */
    fun prime() {
        var rounds = 0
        while (at >= length && !decoder.ended && rounds++ < 400) decode()
    }

    private fun decode() {
        if (!decoder.step()) {
            if (decoder.changed) {
                decoder.changed = false
                convert = ToStreamFormat(decoder.rate, decoder.channels, LiveStreamServer.RATE)
            }
            return
        }
        if (pending.size < convert.room(decoder.frames)) pending = ByteArray(convert.room(decoder.frames))
        length = convert.convert(decoder.samples, decoder.frames, pending)
        at = 0
        level()
    }

    /** Brings what was just decoded to the title's loudness. */
    private fun level() {
        val target = Levels.gain(track) ?: 1f
        if (gain == 1f && target == 1f) return
        val frames = length / 4
        // No faster than 6 dB a second, so a level found while the title plays cannot be heard arriving.
        val most = 2f.pow(frames.toFloat() / LiveStreamServer.RATE)
        val to = target.coerceIn(gain / most, gain * most)
        Blend.mix(pending, gain, to, null, 0f, 0f, pending, frames)
        gain = to
    }

    fun release() = decoder.release()
}

/**
 * Brings every title to about the same loudness, so that nobody has to reach for the volume
 * between a quiet old record and a loud new one. Each title is listened to once, quickly and
 * in the background; what was found is kept.
 */
object Levels {

    val enabled = MutableStateFlow(false)

    private lateinit var app: Context
    private val known = ConcurrentHashMap<String, Float>()
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val worker = Executors.newSingleThreadExecutor { run ->
        Thread(run, "levels").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    fun init(context: Context) {
        app = context.applicationContext
        enabled.value = prefs().getBoolean("on", false)
        for ((key, value) in prefs().all) if (value is Float) known[key] = value
    }

    private fun prefs() = app.getSharedPreferences("levels", Context.MODE_PRIVATE)

    fun setEnabled(on: Boolean) {
        enabled.value = on
        prefs().edit().putBoolean("on", on).apply()
        AppState.log("Player: same loudness ${if (on) "on" else "off"}")
        if (on) Player.current?.let { want(it) }
    }

    private fun key(track: Track) = "${track.id}:${track.durationMs}"

    /** What [track] is to be multiplied by, or null if it is not known (yet) or nothing is to be changed. */
    fun gain(track: Track): Float? {
        if (!enabled.value) return null
        return known[key(track)]?.let { 10f.pow(it / 20f) }
    }

    /** [track] will play soon: find its loudness if that has not been done. */
    fun want(track: Track) {
        if (!enabled.value) return
        val key = key(track)
        if (known.containsKey(key) || !asked.add(key)) return
        worker.execute {
            val started = System.nanoTime()
            val level = runCatching { measure(track) }
                .onFailure { AppState.log("Player: cannot measure ${track.title}: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()
            // Nothing but silence, or unreadable: it plays as it is.
            val db = level?.let { Loudness.gainDb(it).toFloat() } ?: 0f
            known[key] = db
            prefs().edit().putFloat(key, db).apply()
            asked.remove(key)
            AppState.log("Player: ${track.title}: ${level?.let { "%.1f dB, peak %.2f".format(java.util.Locale.ROOT, it.db, it.peak) } ?: "no level"}, " +
                "plays at ${"%+.1f".format(java.util.Locale.ROOT, db)} dB (measured in ${(System.nanoTime() - started) / 1_000_000} ms)")
        }
    }

    /** Listens to three stretches of the title; to all of a short one. */
    private fun measure(track: Track): Loudness.Level? {
        val decoder = Decoder(app, track)
        try {
            var meter = Loudness.Meter(decoder.rate)
            val whole = track.durationMs < 3 * STRETCH_MS * 2
            val starts = if (whole) listOf(0L) else listOf(15, 45, 75).map { track.durationMs * it / 100 }
            val giveUp = System.nanoTime() + 20_000_000_000L
            for (start in starts) {
                if (start > 0) decoder.seek(start)
                var from = -1L
                while (!decoder.ended && System.nanoTime() < giveUp) {
                    if (!decoder.step()) {
                        if (decoder.changed) {
                            decoder.changed = false
                            meter = Loudness.Meter(decoder.rate)
                        }
                        continue
                    }
                    if (from < 0) from = decoder.atMs
                    meter.feed(decoder.samples, decoder.frames, decoder.channels)
                    if (!whole && abs(decoder.atMs - from) >= STRETCH_MS) break
                }
            }
            return meter.level()
        } finally {
            decoder.release()
        }
    }

    private const val STRETCH_MS = 8_000L
}
