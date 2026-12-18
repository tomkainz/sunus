package de.tomkainz.sonoslive

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import de.tomkainz.sonoslive.sound.Measurement
import de.tomkainz.sonoslive.sound.PingEar
import de.tomkainz.sonoslive.sound.RoomAnalysis
import de.tomkainz.sonoslive.sound.RoomCorrection
import de.tomkainz.sonoslive.sound.SimulatedRoom
import de.tomkainz.sonoslive.sound.TestSignal
import de.tomkainz.sonoslive.sound.TuningError
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Measures what the room does to the speaker's sound, and works out a correction: the
 * stream plays sonar-like pings, the phone's microphone listens, first right in front of the
 * speaker and then where the user sits. What the speaker is, how it
 * is connected and how late it plays does not matter, so this works for every speaker.
 */
object RoomTuning {

    enum class Step(val seconds: Double) {
        /** Right in front of the speaker: what the speaker and the microphone are like without the room. */
        SPEAKER(TestSignal.SPEAKER_S),

        /** At the listening place, the phone moved about. */
        ROOM(TestSignal.ROOM_S),

        /** At the listening place again, through the correction. */
        CHECK(TestSignal.ROOM_S)
    }

    sealed interface State {
        data object Idle : State

        /** [progress] from 0 to 1. */
        data class Running(val step: Step, val progress: Float) : State

        /** The speaker is measured; waiting until the user has gone to where they listen. */
        data object GoToSeat : State
        data class Failed(val error: TuningError, val step: Step) : State
        data class Done(val check: Boolean, val filters: Int) : State
    }

    val state = MutableStateFlow<State>(State.Idle)

    /** How many pings the microphone has heard in this step so far, for the picture of them. */
    val pings = MutableStateFlow(0)

    private const val RATE = 48000

    /** How long to keep listening after the stream has sent the pings: speakers play late. */
    private const val MAX_WAIT_S = 12

    /** More than one: the periods at the listening place are compared with each other, to see what changes as the phone moves. */
    private const val STRETCHES = 6

    @Volatile
    private var worker: Thread? = null

    /** From the first step, kept until the second has used it. */
    @Volatile
    private var speaker: Measurement? = null

    private interface Microphone {
        val name: String

        /** Up to [buffer].size samples, waiting for them. Negative: the microphone failed. */
        fun read(buffer: ShortArray): Int
        fun close()
    }

    val running get() = worker?.isAlive == true

    /** [Step.ROOM] only after [Step.SPEAKER] has been measured; [Step.CHECK] only with a correction in place. */
    fun start(context: Context, step: Step) {
        if (running) return
        if (step == Step.ROOM && speaker == null) return
        val app = context.applicationContext
        state.value = State.Running(step, 0f)
        worker = Thread({ run(app, step) }, "room-tuning").apply {
            isDaemon = true
            start()
        }
    }

    fun cancel() {
        worker?.interrupt()
    }

    fun dismiss() {
        if (running) return
        speaker = null
        state.value = State.Idle
    }

    private fun run(context: Context, step: Step) {
        val measurement = record(context, step) ?: return
        fun numbers(values: DoubleArray) = values.joinToString(" ") { "%.1f".format(java.util.Locale.ROOT, it) }
        AppState.log("Room tuning: $step heard the pings ${measurement.startMs - (TestSignal.QUIET_S * 1000).toLong()} ms " +
            "after it was sent, ${"%.0f".format(java.util.Locale.ROOT, measurement.aboveRoomDb)} dB above the room. " +
            "Response 31 Hz to 16 kHz, six bands to the octave: ${numbers(measurement.db)}")
        measurement.spread?.let { AppState.log("Room tuning: $step changed by (dB) ${numbers(it)}") }
        when (step) {
            Step.SPEAKER -> {
                speaker = measurement
                state.value = State.GoToSeat
            }
            Step.ROOM -> {
                val reference = speaker
                val correction = RoomCorrection.of(measurement, reference, Sound.target.value)
                Sound.setRoom(correction, reference?.db, de.tomkainz.sonoslive.sound.RawRoom(measurement, reference))
                speaker = null
                AppState.log("Room tuning: ${Sound.describe(Sound.settings.value)}")
                state.value = State.Done(check = false, filters = correction.filters.size)
            }
            Step.CHECK -> {
                // Against the same measurement of the speaker as the correction was made from.
                val reference = Sound.curves.value?.speaker?.let { db ->
                    Measurement(db.toDoubleArray(), DoubleArray(db.size) { 99.0 })
                }?.takeIf { it.db.size == measurement.db.size }
                Sound.setChecked(RoomCorrection.deviation(measurement, reference).db)
                state.value = State.Done(check = true, filters = Sound.settings.value.room.size)
            }
        }
    }

    /** Plays the pings for [step] and records them. Null when it failed; the state then says why. */
    private fun record(context: Context, step: Step): Measurement? {
        fun fail(error: TuningError): Measurement? {
            state.value = State.Failed(error, step)
            return null
        }
        val server = LiveStreamServer.active
        if (server == null || AppState.clients.value == 0) return fail(TuningError.NOT_LIVE)
        val microphone = open(context, server, near = step == Step.SPEAKER) ?: return fail(TuningError.NO_MICROPHONE)
        val signal = TestSignal(step.seconds, throughEq = step == Step.CHECK, rate = RATE)
        val samples = ShortArray(((signal.seconds + MAX_WAIT_S) * RATE).toInt())
        var length = 0
        var found: RoomAnalysis.Location? = null
        val ear = PingEar(RATE)
        pings.value = 0
        AppState.log("Room tuning: $step, microphone ${microphone.name}")
        val quietPhone = quietPhone(context)
        try {
            server.testSignal = signal
            val buffer = ShortArray(RATE / 10)
            var lookedAt = 0
            // By the clock as well: a microphone that delivers nothing must not hold this up for ever.
            val giveUpAt = System.nanoTime() + ((signal.seconds + MAX_WAIT_S + 5) * 1e9).toLong()
            while (length < samples.size && System.nanoTime() < giveUpAt) {
                if (Thread.interrupted()) throw InterruptedException()
                if (LiveStreamServer.active !== server) return fail(TuningError.NOT_LIVE)
                val n = microphone.read(buffer)
                if (n < 0) return fail(TuningError.NO_MICROPHONE)
                val take = minOf(n, samples.size - length)
                buffer.copyInto(samples, length, 0, take)
                length += take
                pings.value += ear.feed(buffer, take)
                state.value = State.Running(step, (length / ((signal.seconds + 2) * RATE)).toFloat().coerceAtMost(0.97f))
                if (!signal.finished) continue
                // The speaker plays late by an unknown time: look twice a second whether all of the pings are in.
                if (length - lookedAt < RATE / 2) continue
                lookedAt = length
                val where = RoomAnalysis.locate(samples, RATE, signal.pingSeconds, length)
                if (where != null && where.start + (signal.pingSeconds + 0.3) * RATE <= length) {
                    found = where
                    break
                }
            }
            if (found == null) found = RoomAnalysis.locate(samples, RATE, signal.pingSeconds, length)
        } catch (e: InterruptedException) {
            AppState.log("Room tuning: cancelled")
            return fail(TuningError.CANCELLED)
        } finally {
            if (server.testSignal === signal) server.testSignal = null
            server.tap = null
            microphone.close()
            quietPhone()
        }

        AppState.log("Room tuning: $step, ${pings.value} pings noticed while listening, ${signal.periods * 2} sent")
        val where = found
        if (where == null) {
            AppState.log("Room tuning: the pings were not heard in ${length / RATE} s of recording")
            return fail(TuningError.TOO_QUIET)
        }
        val parts = if (step == Step.SPEAKER) 1 else STRETCHES
        val measurement = RoomAnalysis.measure(samples.copyOf(length), RATE, where, signal.pingSeconds, parts)
        if (measurement == null) {
            AppState.log("Room tuning: the microphone clipped")
            return fail(TuningError.TOO_LOUD)
        }
        return measurement
    }

    /**
     * In Standard mode with "Mute phone" off, the phone itself plays the music that the
     * stream has just replaced with pings, right next to its own microphone. Turns the
     * phone's media volume down for the measurement; the capture does not depend on it.
     * Returns what puts it back.
     */
    private fun quietPhone(context: Context): () -> Unit {
        if (AppState.mode.value != CaptureMode.STANDARD || AppState.muteLocal.value) return {}
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (before == 0) return {}
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
        return { runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) } }
    }

    private fun open(context: Context, server: LiveStreamServer, near: Boolean): Microphone? {
        val simulated = AppState.simulatedRoom
        if (simulated.isNotBlank()) {
            val room = SimulatedRoom(simulated, RATE)
            room.near = near
            server.tap = room::feed
            return object : Microphone {
                override val name = "simulated room ($simulated)${if (near) ", close to the speaker" else ""}"
                private var pending = ShortArray(0)
                private var at = 0
                override fun read(buffer: ShortArray): Int {
                    if (at >= pending.size) {
                        pending = room.read(500) ?: return 0
                        at = 0
                    }
                    val n = minOf(pending.size - at, buffer.size)
                    pending.copyInto(buffer, 0, at, at + n)
                    at += n
                    return n
                }

                override fun close() {}
            }
        }
        return phoneMicrophone(context)
    }

    /**
     * The phone's microphone as raw as Android gives it: without the gain control and
     * noise suppression that calls get, which would level out what is to be measured.
     */
    @SuppressLint("MissingPermission")
    private fun phoneMicrophone(context: Context): Microphone? {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val raw = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = runCatching {
            AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, RATE * 2))
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                ?.also { it.startRecording() }
                ?.takeIf { it.recordingState == AudioRecord.RECORDSTATE_RECORDING }
        }.onFailure { AppState.log("Room tuning: microphone: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
            ?: return null
        return object : Microphone {
            override val name = if (raw) "unprocessed" else "voice recognition"
            override fun read(buffer: ShortArray): Int = record.read(buffer, 0, buffer.size)
            override fun close() {
                runCatching { record.stop() }
                record.release()
            }
        }
    }
}
