package de.tomkainz.sonoslive

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import de.tomkainz.sonoslive.sound.Overlay
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A spoken message on all speakers that are chosen. It is recorded first and goes out when
 * it is finished: the speakers play a second or two late, and a microphone that stayed open
 * would hear the message come back and send it round and round.
 *
 * While a stream runs, the message is laid over it. Otherwise a stream starts just for the
 * message, and a Sonos afterwards goes on with what it played before.
 */
object Announcement {

    enum class State { IDLE, RECORDING, SENDING, PLAYING }

    val state = MutableStateFlow(State.IDLE)

    /** How loud the microphone hears it, 0 to 1, and for how long it has been listening. */
    val level = MutableStateFlow(0f)
    val seconds = MutableStateFlow(0)

    /** Three soft tones before the message. */
    val gong = MutableStateFlow(true)

    private const val RATE = Overlay.RATE
    const val MOST_SECONDS = 60

    private var recorder: Thread? = null
    @Volatile
    private var listening = false
    @Volatile
    private var wanted = true

    fun init(context: Context) {
        gong.value = prefs(context).getBoolean("gong", true)
        said.value = runCatching {
            (MiniJson.parse(prefs(context).getString("said", "[]")!!) as List<*>).filterIsInstance<String>()
        }.getOrDefault(emptyList())
    }

    private fun prefs(context: Context) = context.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

    fun setGong(context: Context, on: Boolean) {
        gong.value = on
        prefs(context).edit().putBoolean("gong", on).apply()
    }

    /** Starts to listen. The microphone permission must have been given. */
    fun start(context: Context) {
        if (AppState.selected.value == null) {
            AppState.message.value = AppState.text(R.string.msg_pick_speaker)
            return
        }
        if (RoomTuning.state.value.let { it is RoomTuning.State.Running }) return
        if (!state.compareAndSet(State.IDLE, State.RECORDING)) return
        val app = context.applicationContext
        seconds.value = 0
        level.value = 0f
        listening = true
        wanted = true
        AppState.log("Announcement: listening")
        recorder = Thread({ listen(app) }, "announcement").apply {
            isDaemon = true
            start()
        }
    }

    /** What was typed and said before, newest first: one tap says it again. */
    val said = MutableStateFlow<List<String>>(emptyList())

    /** A typed message, read by the phone's speech output. It goes out like a spoken one. */
    fun say(context: Context, text: String) {
        val words = text.trim().take(Speech.MOST_LETTERS)
        if (words.isEmpty()) return
        if (AppState.selected.value == null) {
            AppState.message.value = AppState.text(R.string.msg_pick_speaker)
            return
        }
        if (RoomTuning.state.value.let { it is RoomTuning.State.Running }) return
        if (!state.compareAndSet(State.IDLE, State.SENDING)) return
        val app = context.applicationContext
        wanted = true
        said.value = (listOf(words) + said.value.filterNot { it == words }).take(SAID_KEPT)
        prefs(app).edit().putString("said", MiniJson.write(said.value)).apply()
        // What is said is nobody's business, also not the log's.
        AppState.log("Announcement: ${words.length} letters to be read out")
        AppState.scope.launch {
            try {
                val voice = Speech.render(app, words)?.let { Overlay.voice(it) }
                if (voice == null) {
                    AppState.message.value = AppState.text(R.string.announce_err_speech)
                    return@launch
                }
                if (!wanted) return@launch
                val message = if (gong.value) Overlay.gong() + voice else voice
                if (AppState.running.value) play(message, alone = false) else playAlone(app, message)
            } catch (e: Exception) {
                AppState.log("Announcement failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                state.value = State.IDLE
            }
        }
    }

    private const val SAID_KEPT = 4

    /** The message is complete: out with it. */
    fun send() {
        listening = false
    }

    fun cancel() {
        wanted = false
        listening = false
        LiveStreamServer.active?.overlay = null
    }

    /**
     * The button is gone from the screen. Nobody may be recorded without seeing it, and what was said
     * until then must not go out by itself. A message that is already complete still plays.
     */
    fun leave() {
        if (!listening) return
        AppState.log("Announcement: left while listening")
        cancel()
    }

    @SuppressLint("MissingPermission")
    private fun listen(context: Context) {
        val heard = ShortArray(RATE * MOST_SECONDS)
        var length = 0
        var record: AudioRecord? = null
        try {
            val simulated = AppState.simulatedVoice
            if (!simulated) {
                val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                record = AudioRecord(
                    MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, RATE)
                )
                check(record.state == AudioRecord.STATE_INITIALIZED) { "not initialised" }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "not recording" }
            }
            val piece = RATE / 20
            while (listening && length + piece <= heard.size) {
                val n = if (simulated) {
                    // For the emulator, which has no microphone: a tone of 440 Hz.
                    Thread.sleep(50)
                    for (i in 0 until piece) heard[length + i] = (2500 * sin(2 * PI * 440 * (length + i) / RATE)).toInt().toShort()
                    piece
                } else record!!.read(heard, length, piece)
                if (n <= 0) error("read = $n")
                var peak = 0
                for (i in length until length + n) peak = maxOf(peak, abs(heard[i].toInt()))
                level.value = peak / 32768f
                length += n
                seconds.value = length / RATE
            }
        } catch (e: Exception) {
            AppState.log("Announcement: microphone: ${e.javaClass.simpleName}: ${e.message}")
            AppState.message.value = AppState.text(R.string.announce_err_microphone)
            wanted = false
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            level.value = 0f
        }
        if (!wanted) {
            AppState.log("Announcement: dropped")
            state.value = State.IDLE
            return
        }
        state.value = State.SENDING
        val voice = Overlay.voice(heard, length)
        AppState.log("Announcement: ${length / (RATE / 1000)} ms recorded, ${voice?.let { "${it.size / (RATE / 1000)} ms of it speech" } ?: "nothing said"}")
        if (voice == null) {
            AppState.message.value = AppState.text(R.string.announce_err_quiet)
            state.value = State.IDLE
            return
        }
        val message = if (gong.value) Overlay.gong() + voice else voice
        AppState.scope.launch {
            try {
                if (AppState.running.value) play(message, alone = false) else playAlone(context, message)
            } catch (e: Exception) {
                AppState.log("Announcement failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                state.value = State.IDLE
            }
        }
    }

    /** Lays [message] over the running stream and waits until it is through. */
    private suspend fun play(message: FloatArray, alone: Boolean) {
        val server = LiveStreamServer.active ?: return
        val overlay = Overlay(message)
        server.overlay = overlay
        state.value = State.PLAYING
        AppState.log("Announcement: goes out, ${message.size / (RATE / 1000)} ms${if (alone) ", in a stream of its own" else ""}")
        withTimeoutOrNull((MOST_SECONDS + 20) * 1000L) {
            while (!overlay.finished && wanted && LiveStreamServer.active === server) delay(50)
        }
    }

    private suspend fun playAlone(context: Context, message: FloatArray) {
        val speakers = listOfNotNull(AppState.selected.value) + AppState.extras.value
        // What each Sonos plays now; the leader of a group answers for the whole of it.
        val before = LinkedHashMap<String, SonosMoment>()
        for (speaker in speakers.filter { it.protocol == SpeakerProtocol.SONOS }) runCatching {
            val ip = if (speaker == speakers.first()) Sonos(speaker).coordinatorIp() else speaker.ip
            SonosHome(ip).remember()?.let { before[ip] = it }
        }
        LiveService.startAnnouncement(context)
        val ready = withTimeoutOrNull(20_000) {
            AppState.clients.first { it > 0 }
            // The others are given a moment to join in.
            withTimeoutOrNull(5_000) { AppState.extraStates.first { states -> states.values.none { it == OutputState.STARTING } } }
            true
        }
        if (ready == null) AppState.log("Announcement: no speaker fetched the stream")
        else {
            // A speaker that has just begun to play may swallow the first moment.
            delay(400)
            play(message, alone = true)
            // It is sent, not heard yet: what the speaker has in store has to play out.
            if (wanted) delay(AppState.reserveMs.value + 2_500L)
        }
        // Somebody may have started the phone's sound in the meantime: that stays.
        if (AppState.source.value != CaptureMode.ANNOUNCE) return
        LiveService.stop(context)
        withTimeoutOrNull(5_000) { AppState.running.first { !it } }
        if (before.isEmpty()) return
        delay(1_200)
        for ((ip, moment) in before) {
            runCatching { SonosHome(ip).restore(moment) }
                .onSuccess { AppState.log("Announcement: $ip goes on with what it played (${if (moment.playing) "playing" else "paused"})") }
                .onFailure { AppState.log("Announcement: $ip cannot go on: ${it.message}") }
        }
    }
}
