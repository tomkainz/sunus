package de.tomkainz.sonoslive

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * What the screen shows of the Sonos system around the selected speaker, and the
 * actions on it. Asks the speaker every few seconds while the app is in front; the
 * Sonos app or a button on the speaker can change everything at any time.
 */
object SonosCenter {

    const val SUB = "SubGain"
    const val SURROUND = "SurroundLevel"
    private const val REFRESH_MS = 4000L

    val rooms = MutableStateFlow<List<SonosRoom>>(emptyList())
    val volumes = MutableStateFlow<Map<String, Int>>(emptyMap())
    val playing = MutableStateFlow<SonosPlaying?>(null)
    val favorites = MutableStateFlow<List<SonosFavorite>>(emptyList())
    val inputs = MutableStateFlow<Set<SonosPlaying.Source>>(emptySet())
    val alarms = MutableStateFlow<List<SonosAlarm>>(emptyList())

    /** [SUB] and [SURROUND], where the room has them. */
    val levels = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Seconds until the music stops, or null. */
    val sleepLeft = MutableStateFlow<Int?>(null)

    /** A command is on its way: the screen holds its buttons until the speaker has answered. */
    val busy = MutableStateFlow(false)

    /**
     * While the phone streams, the timer is the app's: the speaker stopping by itself
     * would only make the app point it at the stream again. Wall-clock milliseconds, 0 for none.
     */
    @Volatile
    var streamEndsAt = 0L
        private set

    private var poll: Job? = null
    private var loadedFor: String? = null

    private fun sonos(): Speaker? = AppState.selected.value?.takeIf { it.protocol == SpeakerProtocol.SONOS }

    /** The selected speaker's room, and the one that leads its group. */
    private fun own(): SonosRoom? = sonos()?.let { speaker -> rooms.value.firstOrNull { it.udn == speaker.udn } }
    private fun leader(): SonosRoom? = own()?.let { mine -> rooms.value.firstOrNull { it.udn == mine.coordinator } ?: mine }

    /** Playback belongs to the group's coordinator; before the rooms are known, to the speaker itself. */
    private fun leaderIp(): String? = leader()?.ip ?: sonos()?.ip
    private fun leaderUdn(): String? = leader()?.udn ?: sonos()?.udn

    fun start() {
        if (poll?.isActive == true) return
        poll = AppState.scope.launch {
            while (isActive) {
                runCatching { refresh() }
                delay(REFRESH_MS)
            }
        }
    }

    fun stop() {
        poll?.cancel()
        poll = null
    }

    /** The stream ended: its timer goes with it. */
    fun streamStopped() {
        streamEndsAt = 0
        sleepLeft.value = null
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        if (streamEndsAt > 0) sleepLeft.value = ((streamEndsAt - now) / 1000).toInt().coerceAtLeast(0)
        val speaker = sonos()
        if (speaker == null) {
            if (loadedFor != null) clear()
            return
        }
        if (loadedFor != speaker.udn) {
            clear()
            rooms.value = SonosHome(speaker.ip).rooms()
            loadRarely(speaker)
            // Only now: a speaker that did not answer is asked for everything again next time.
            loadedFor = speaker.udn
        } else {
            rooms.value = SonosHome(speaker.ip).rooms()
        }
        val leaderIp = leaderIp() ?: return
        playing.value = SonosHome(leaderIp).playing(AppState.streamUrl.value)
        if (streamEndsAt == 0L) sleepLeft.value = SonosHome(leaderIp).sleepLeft()
        // Volumes of the rooms that play along; the selected one has its own slider.
        val group = own()?.coordinator
        val others = rooms.value.filter { it.coordinator == group && it.udn != speaker.udn }
        val asked = System.nanoTime()
        val answers = others.mapNotNull { room ->
            runCatching { SonosHome(room.ip).volume() }.getOrNull()?.let { room.udn to it }
        }.toMap()
        // A slider that is being dragged must not jump back to what the speaker had before.
        if (volumeSetAt < asked - SETTLE_NANOS) volumes.value = answers
    }

    /** What only changes when somebody sets it: asked once per speaker and after our own changes. */
    private fun loadRarely(speaker: Speaker) {
        val home = SonosHome(speaker.ip)
        inputs.value = runCatching { home.inputs() }.getOrDefault(emptySet())
        alarms.value = runCatching { home.alarms() }.getOrDefault(emptyList())
        val room = own()
        levels.value = buildMap {
            if (room?.hasSub == true) home.level(SUB)?.let { put(SUB, it) }
            if (room?.hasSurrounds == true) home.level(SURROUND)?.let { put(SURROUND, it) }
        }
    }

    private fun clear() {
        loadedFor = null
        rooms.value = emptyList()
        volumes.value = emptyMap()
        playing.value = null
        favorites.value = emptyList()
        inputs.value = emptySet()
        alarms.value = emptyList()
        levels.value = emptyMap()
        if (streamEndsAt == 0L) sleepLeft.value = null
    }

    /** Runs [action] off the main thread, says what went wrong, and reads the new state. */
    private fun act(what: String, action: () -> Unit) {
        AppState.scope.launch {
            busy.value = true
            try {
                action()
                AppState.log("Sonos: $what")
            } catch (e: Exception) {
                AppState.log("Sonos: $what failed: ${e.javaClass.simpleName}: ${e.message}")
                AppState.message.value = AppState.text(R.string.msg_sonos_error, e.message ?: e.javaClass.simpleName)
            }
            // The speaker needs a moment before it reports the new state.
            delay(400)
            runCatching { refresh() }
            busy.value = false
        }
    }

    // ---- Playback on the speaker ------------------------------------------

    fun playPause() {
        val ip = leaderIp() ?: return
        val isPlaying = playing.value?.playing == true
        act(if (isPlaying) "pause" else "play") { if (isPlaying) SonosHome(ip).pause() else SonosHome(ip).play() }
    }

    /** Silence in the whole house: the stream ends, and every Sonos group that plays by itself pauses. */
    fun pauseAll(context: android.content.Context) {
        if (AppState.running.value) {
            AppState.log("Pause all: stopping the stream")
            LiveService.stop(context)
        }
        val leaders = rooms.value.filter { it.udn == it.coordinator }
        if (leaders.isEmpty()) return
        act("pause in ${leaders.size} groups") {
            // A group that plays nothing refuses to pause: that is what is wanted anyway.
            for (room in leaders) runCatching { SonosHome(room.ip).pause() }
        }
    }

    fun next() {
        val ip = leaderIp() ?: return
        act("next") { SonosHome(ip).next() }
    }

    fun previous() {
        val ip = leaderIp() ?: return
        act("previous") { SonosHome(ip).previous() }
    }

    fun play(favorite: SonosFavorite) {
        val ip = leaderIp() ?: return
        val udn = leaderUdn() ?: return
        act("play favourite \"${favorite.title}\"") { SonosHome(ip).play(favorite, udn) }
    }

    /** For a scene: the speaker has only just been chosen, its rooms are not known yet. Not on the main thread. */
    fun playInputOf(speaker: Speaker, source: SonosPlaying.Source) {
        if (speaker.protocol != SpeakerProtocol.SONOS) return
        val ip = runCatching { Sonos(speaker).coordinatorIp() }.getOrDefault(speaker.ip)
        act("play $source of ${speaker.room}") {
            if (source == SonosPlaying.Source.TV) SonosHome(ip).playTv(speaker.udn) else SonosHome(ip).playLineIn(speaker.udn)
        }
    }

    /** The other rooms the Sonos system has in the selected speaker's group. */
    fun groupedRooms(): List<SonosRoom> {
        val mine = own() ?: return emptyList()
        return rooms.value.filter { it.coordinator == mine.coordinator && it.udn != mine.udn }
    }

    /** An input belongs to the speaker that has the socket: the selected one. */
    fun playInput(source: SonosPlaying.Source) {
        val speaker = sonos() ?: return
        val ip = leaderIp() ?: return
        act("play $source of ${speaker.room}") {
            if (source == SonosPlaying.Source.TV) SonosHome(ip).playTv(speaker.udn) else SonosHome(ip).playLineIn(speaker.udn)
        }
    }

    // ---- Rooms ------------------------------------------------------------

    /** Lets [room] play along with the selected speaker's group, or takes it out again. */
    fun setJoined(room: SonosRoom, joined: Boolean) {
        val leader = leaderUdn() ?: return
        act(if (joined) "${room.name} joins $leader" else "${room.name} leaves its group") {
            if (joined) SonosHome(room.ip).join(leader) else SonosHome(room.ip).leave()
        }
    }

    private val volumeJobs = HashMap<String, Job>()
    @Volatile
    private var volumeSetAt = Long.MIN_VALUE / 2
    private const val SETTLE_NANOS = 1_500_000_000L

    /** Like the main slider: only the last value of a drag is sent. */
    @Synchronized
    fun setVolume(room: SonosRoom, volume: Int) {
        volumes.update { it + (room.udn to volume) }
        volumeSetAt = System.nanoTime()
        volumeJobs[room.udn]?.cancel()
        volumeJobs[room.udn] = AppState.scope.launch {
            delay(150)
            runCatching { SonosHome(room.ip).setVolume(volume) }
                .onFailure { AppState.message.value = AppState.text(R.string.msg_volume_error, it.message ?: "") }
        }
    }

    private var levelJob: Job? = null

    @Synchronized
    fun setLevel(type: String, level: Int) {
        val speaker = sonos() ?: return
        levels.update { it + (type to level) }
        levelJob?.cancel()
        levelJob = AppState.scope.launch {
            delay(150)
            runCatching { SonosHome(speaker.ip).setLevel(type, level) }
                .onFailure { AppState.message.value = AppState.text(R.string.msg_eq_error, it.message ?: "") }
        }
    }

    // ---- Sleep timer ------------------------------------------------------

    fun setSleep(minutes: Int?) {
        if (AppState.running.value) {
            streamEndsAt = if (minutes == null) 0 else System.currentTimeMillis() + minutes * 60_000L
            sleepLeft.value = minutes?.let { it * 60 }
            AppState.log("Sleep timer: the stream ${if (minutes == null) "plays on" else "stops in $minutes min"}")
            return
        }
        val ip = leaderIp() ?: return
        act("sleep timer ${minutes ?: "off"}") { SonosHome(ip).setSleep(minutes?.let { it * 60 }) }
    }

    // ---- Alarms -----------------------------------------------------------

    private fun alarmAction(what: String, action: (SonosHome) -> Unit) {
        val speaker = sonos() ?: return
        act(what) {
            val home = SonosHome(speaker.ip)
            action(home)
            alarms.value = home.alarms()
        }
    }

    /** Creates [alarm] if it has no id yet. */
    fun save(alarm: SonosAlarm) = alarmAction("alarm ${alarm.time} ${alarm.recurrence} saved") {
        if (alarm.id.isEmpty()) it.createAlarm(alarm) else it.updateAlarm(alarm)
    }

    fun delete(alarm: SonosAlarm) = alarmAction("alarm ${alarm.time} deleted") { it.deleteAlarm(alarm.id) }
}
