package de.tomkainz.sonoslive

import android.content.Context
import android.os.Build
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CaptureMode {
    /** Shell helper over the app's own ADB connection: every app, phone muted. */
    ALL_APPS,

    /** Official AudioPlaybackCapture: no setup, but apps may opt out. */
    STANDARD,

    /**
     * No capture at all: the app's own [Player] feeds the stream with music from the phone.
     * Never the user's choice of how to capture ([AppState.mode]), only what a running stream carries.
     */
    PLAYER,

    /** Nothing but silence: the stream is there for an [Announcement]. Never the user's choice either. */
    ANNOUNCE;

    /** A way to get at the phone's sound, so one of the choices in the settings. */
    val captures get() = this == ALL_APPS || this == STANDARD
}

/** Shared state for the UI and the service. */
/** The choices for [AppState.reserveMs]: none as up to 2.0-alpha10, one second, two and a half. */
val RESERVE_CHOICES_MS = listOf(0, 1000, 2500)
const val RESERVE_DEFAULT_MS = 1000

/** The choices for [AppState.quietStopMin]. */
val QUIET_CHOICES_MIN = listOf(0, 5, 15, 30, 60)

object AppState {

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: SharedPreferences

    val speakers = MutableStateFlow<List<Speaker>>(emptyList())
    val selected = MutableStateFlow<Speaker?>(null)
    val searching = MutableStateFlow(false)

    /** Speakers that play along with the selected one, see [ExtraOutputs]. */
    val extras = MutableStateFlow<List<Speaker>>(emptyList())
    val extraStates = MutableStateFlow<Map<String, OutputState>>(emptyMap())
    val extraVolumes = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** By UDN, in ms: how long a speaker's stream is held back to line it up with the others. */
    val delays = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The shell helper reads REMOTE_SUBMIX, which needs Android 12. */
    val allAppsSupported = Build.VERSION.SDK_INT >= 31

    val mode = MutableStateFlow(if (allAppsSupported) CaptureMode.ALL_APPS else CaptureMode.STANDARD)
    val muteLocal = MutableStateFlow(true)
    val automationAllowed = MutableStateFlow(false)

    /** While streaming, the phone's volume keys set the speakers instead of the phone. */
    val volumeKeys = MutableStateFlow(true)

    /** The user has opened the menu around the button once: no need to point it out any more. */
    val menuFound = MutableStateFlow(false)

    val look = MutableStateFlow(Look.DARK)
    val skin = MutableStateFlow(Skin.GLASS)

    /**
     * How much sound the speaker gets ahead, in ms: it bridges stalls in the Wi-Fi and
     * makes the sound that much later. Takes hold with the next connection.
     */
    val reserveMs = MutableStateFlow(RESERVE_DEFAULT_MS)

    /** Minutes of silence after which a stream of the phone's sound ends by itself. 0: it never does. */
    val quietStopMin = MutableStateFlow(0)

    /** Standard capture takes the sound of this app only. Empty: of every app that lets itself be recorded. */
    val onlyApp = MutableStateFlow("")

    /** The page that explains Android's question about recording is up. */
    val explainCapture = MutableStateFlow(false)

    /** That page has been read once: from then on Android's question comes at once. */
    @Volatile
    var captureExplained = false
        private set

    /** The parts of the start page, in the user's order. */
    val home = MutableStateFlow(HomeLayout.DEFAULT)

    /** Opening an app from the start page also starts the stream. */
    val startWithApp = MutableStateFlow(true)
    val streamBaseOverride = MutableStateFlow("")

    /**
     * For the emulator, whose microphone does not hear the speaker: a room to measure
     * instead, see [de.tomkainz.sonoslive.sound.SimulatedRoom]. Empty on a phone.
     */
    @Volatile
    var simulatedRoom = ""
        private set

    /** Likewise for the announcement: a tone instead of the microphone. */
    @Volatile
    var simulatedVoice = false
        private set

    /** Has ADB pairing succeeded once? */
    val adbPaired = MutableStateFlow(false)
    /** Only while the code is being checked; before that, pairing can be restarted. */
    val adbBusy = MutableStateFlow(false)
    val adbMessage = MutableStateFlow<String?>(null)

    /** Set for the UI when the All apps mode needs pairing. */
    val requestPairing = MutableStateFlow(false)

    fun needsPairing() {
        setAdbPaired(false)
        requestPairing.value = true
    }

    val running = MutableStateFlow(false)

    /** What the running stream carries; null while none runs. */
    val source = MutableStateFlow<CaptureMode?>(null)
    val status = MutableStateFlow("")

    /** The start page offers to show titles and covers, until that is declined. */
    val titleOffer = MutableStateFlow(true)

    fun dropTitleOffer() {
        titleOffer.value = false
        prefs.edit().putBoolean("titleOffer", false).apply()
    }

    val message = MutableStateFlow<String?>(null)

    /** Latest error report (see [Diagnose]), for sharing or saving. */
    val report = MutableStateFlow<String?>(null)
    val streamUrl = MutableStateFlow<String?>(null)
    val clients = MutableStateFlow(0)
    val lastClient = MutableStateFlow<String?>(null)
    val audioFlowing = MutableStateFlow(false)
    val level = MutableStateFlow(0f)
    val volume = MutableStateFlow<Int?>(null)
    val muted = MutableStateFlow(false)
    val eq = MutableStateFlow<Eq?>(null)
    /** Recent log lines, newest first; they go into the error report. */
    val requestLog = MutableStateFlow<List<String>>(emptyList())

    /** For messages from places without their own Context. */
    private lateinit var app: Context

    fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    /** What the user reads when a speaker did not do what it was told. "Failed to connect to /192.168…" helps nobody. */
    fun problem(id: Int, e: Throwable, speaker: Speaker? = selected.value): String = when {
        !Lan.unreachable(e) -> text(id, e.message ?: e.javaClass.simpleName)
        !onLan() -> text(R.string.msg_no_wifi)
        else -> text(R.string.msg_unreachable, speaker?.room ?: text(R.string.section_speaker))
    }

    /** Whether there is a Wi-Fi (or a cable) the speakers could be on. */
    fun onLan(): Boolean = streamBaseOverride.value.isNotBlank() || Net.localIp(app, orAny = false) != null

    /** The same, followed while the app is in front, for the pages. */
    val lan = MutableStateFlow(true)

    fun init(context: Context) {
        app = context.applicationContext
        prefs = context.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)
        status.value = text(R.string.status_ready)
        mode.value = runCatching { CaptureMode.valueOf(prefs.getString("mode", null)!!) }
            .getOrDefault(CaptureMode.ALL_APPS)
            .takeIf { it.captures }
            .takeIf { allAppsSupported } ?: CaptureMode.STANDARD
        muteLocal.value = prefs.getBoolean("muteLocal", true)
        automationAllowed.value = prefs.getBoolean("automation", false)
        volumeKeys.value = prefs.getBoolean("volumeKeys", true)
        startWithApp.value = prefs.getBoolean("startWithApp", true)
        menuFound.value = prefs.getBoolean("menuFound", false)
        titleOffer.value = prefs.getBoolean("titleOffer", true)
        look.value = runCatching { Look.valueOf(prefs.getString("look", null)!!) }.getOrDefault(Look.DARK)
        look.value.tellSystem(context)
        skin.value = runCatching { Skin.valueOf(prefs.getString("skin", null)!!) }.getOrDefault(Skin.GLASS)
        home.value = HomeLayout.parse(prefs.getString("home", null))
        reserveMs.value = prefs.getInt("reserveMs", RESERVE_DEFAULT_MS).coerceIn(0, LiveStreamServer.MAX_RESERVE_MS)
        streamBaseOverride.value = prefs.getString("streamBase", "") ?: ""
        quietStopMin.value = prefs.getInt("quietStopMin", 0).takeIf { it in QUIET_CHOICES_MIN } ?: 0
        onlyApp.value = prefs.getString("onlyApp", "") ?: ""
        captureExplained = prefs.getBoolean("captureExplained", false)
        simulatedRoom = prefs.getString("simulatedRoom", "") ?: ""
        simulatedVoice = prefs.getBoolean("simulatedVoice", false)
        adbPaired.value = prefs.getBoolean("adbPaired", false)
        val ip = prefs.getString("speakerIp", null)
        val udn = prefs.getString("speakerUdn", null)
        if (ip != null && udn != null) {
            selected.value = Speaker(
                room = prefs.getString("speakerRoom", ip) ?: ip,
                ip = ip,
                udn = udn,
                model = prefs.getString("speakerModel", "Sonos") ?: "Sonos",
                protocol = runCatching { SpeakerProtocol.valueOf(prefs.getString("speakerProtocol", null)!!) }
                    .getOrDefault(SpeakerProtocol.SONOS),
                address = prefs.getString("speakerAddress", "") ?: "",
                details = prefs.getString("speakerDetails", "") ?: ""
            )
        }
        extras.value = runCatching {
            (MiniJson.parse(prefs.getString("extraSpeakers", "[]")!!) as List<*>).mapNotNull { speakerOf(it as? Map<*, *>) }
        }.getOrDefault(emptyList())
        delays.value = runCatching {
            (MiniJson.parse(prefs.getString("delays", "{}")!!) as Map<*, *>)
                .mapNotNull { (udn, ms) -> (udn as? String)?.let { it to (ms as Number).toInt() } }.toMap()
        }.getOrDefault(emptyMap())
        logChanges()
    }

    private fun saveExtras() {
        prefs.edit().putString("extraSpeakers", MiniJson.write(extras.value.map { it.toMap() })).apply()
    }

    /** The search lists a device once, with its other ways in as [Speaker.alternatives]. */
    fun sameDevice(a: Speaker, b: Speaker?) = b != null &&
        (a.udn == b.udn || a.alternatives.any { it.udn == b.udn } || b.alternatives.any { it.udn == a.udn })

    fun isExtra(speaker: Speaker) = extras.value.any { sameDevice(it, speaker) }

    /** Lets [speaker] play along with the selected one, or not any more. A running stream follows. */
    fun toggleExtra(speaker: Speaker) {
        if (sameDevice(speaker, selected.value)) return
        extras.value = if (isExtra(speaker)) extras.value.filterNot { sameDevice(it, speaker) } else extras.value + speaker
        saveExtras()
        refreshExtraVolumes()
    }

    /** Everything that was found plays along, or nothing but the selected speaker. */
    fun setAllAlong(on: Boolean) {
        val main = selected.value ?: speakers.value.firstOrNull()?.also { select(it) } ?: return
        val others = speakers.value.filterNot { sameDevice(it, main) }
        // Those that play along already stay as they are: their stream is not to break off.
        extras.value = if (on) extras.value + others.filterNot { isExtra(it) } else emptyList()
        saveExtras()
        refreshExtraVolumes()
        log("Playing along: ${if (on) "all ${extras.value.size}" else "none"}")
    }

    /** The speakers of a scene, all at once. */
    fun setOutputs(main: Speaker, along: List<Speaker>) {
        if (!sameDevice(main, selected.value)) select(main)
        extras.value = along.filterNot { sameDevice(it, selected.value) }
        saveExtras()
        refreshExtraVolumes()
    }

    /** The main speaker steps out; the first of those that played along takes its place. Not while a stream runs. */
    fun handOver() {
        if (running.value) return
        val next = extras.value.firstOrNull() ?: return
        log("Speakers: ${selected.value?.room} steps out, ${next.room} leads")
        select(next)
    }

    fun delayOf(speaker: Speaker) = delays.value[speaker.udn] ?: 0

    fun setDelay(speaker: Speaker, ms: Int) {
        delays.update { it + (speaker.udn to ms.coerceIn(0, LiveStreamServer.MAX_DELAY_MS)) }
        prefs.edit().putString("delays", MiniJson.write(delays.value)).apply()
    }

    /** For the stream server, which knows a speaker only by the address it fetches from. */
    fun delayForPeer(peer: String): Int {
        val all = listOfNotNull(selected.value) + extras.value
        return (all.firstOrNull { it.ip == peer } ?: selected.value)?.let { delayOf(it) } ?: 0
    }

    fun refreshExtraVolumes() {
        scope.launch {
            for (speaker in extras.value) {
                val asked = System.nanoTime()
                val volume = runCatching { SpeakerDrivers.control(speaker).volume() }.getOrNull() ?: continue
                // Set in the meantime: that counts, not what the speaker said before it.
                if ((extraVolumeSet[speaker.udn] ?: Long.MIN_VALUE) > asked - SETTLE_NANOS) continue
                extraVolumes.update { it + (speaker.udn to volume) }
            }
        }
    }

    private val extraVolumeJobs = HashMap<String, Job>()
    private val extraVolumeSet = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A speaker that was just set may still report what it had before. */
    private const val SETTLE_NANOS = 1_500_000_000L

    /** Like [setVolume], for a speaker that plays along. */
    @Synchronized
    fun setExtraVolume(speaker: Speaker, v: Int) {
        val value = v.coerceIn(0, 100)
        extraVolumes.update { it + (speaker.udn to value) }
        extraVolumeSet[speaker.udn] = System.nanoTime()
        extraVolumeJobs[speaker.udn]?.cancel()
        extraVolumeJobs[speaker.udn] = scope.launch {
            delay(150)
            runCatching { SpeakerDrivers.control(speaker).setVolume(value) }
                .onFailure { message.value = problem(R.string.msg_volume_error, it, speaker) }
        }
    }

    /** What the user saw, in the order they saw it. Volume and level would only flood the log. */
    private fun logChanges() {
        watch("Mode", mode)
        watch("Running", running)
        watch("Status", status)
        watch("Message", message)
        watch("Audio flowing", audioFlowing)
        watch("Stream clients", clients)
        watch("Stream URL", streamUrl)
        watch("Selected speaker", selected)
        watch("Playing along", extras)
        watch("Delays", delays)
        watch("Speakers found", speakers)
        watch("ADB paired", adbPaired)
        watch("ADB message", adbMessage)
        watch("Pairing asked", requestPairing)
        watch("Now playing access", NowPlaying.enabled)
    }

    private fun <T> watch(name: String, flow: StateFlow<T>) {
        scope.launch { flow.collect { log("$name: $it") } }
    }

    fun setMode(m: CaptureMode) {
        if (m == CaptureMode.ALL_APPS && !allAppsSupported) return
        if (!m.captures) return
        mode.value = m
        prefs.edit().putString("mode", m.name).apply()
    }

    fun setMuteLocal(on: Boolean) {
        muteLocal.value = on
        prefs.edit().putBoolean("muteLocal", on).apply()
    }

    fun setAutomationAllowed(on: Boolean) {
        automationAllowed.value = on
        prefs.edit().putBoolean("automation", on).apply()
    }

    fun setVolumeKeys(on: Boolean) {
        volumeKeys.value = on
        prefs.edit().putBoolean("volumeKeys", on).apply()
    }

    fun setSkin(value: Skin) {
        skin.value = value
        prefs.edit().putString("skin", value.name).apply()
        log("Look: $value, ${look.value}")
    }

    fun setLook(value: Look, context: Context) {
        look.value = value
        prefs.edit().putString("look", value.name).apply()
        value.tellSystem(context)
    }

    fun noteMenuFound() {
        if (menuFound.value) return
        menuFound.value = true
        prefs.edit().putBoolean("menuFound", true).apply()
    }

    fun setReserve(ms: Int) {
        reserveMs.value = ms.coerceIn(0, LiveStreamServer.MAX_RESERVE_MS)
        prefs.edit().putInt("reserveMs", reserveMs.value).apply()
        log("Reserve: ${reserveMs.value} ms, from the next start")
    }

    fun setQuietStop(minutes: Int) {
        quietStopMin.value = minutes
        prefs.edit().putInt("quietStopMin", minutes).apply()
        log("Stop after silence: ${if (minutes > 0) "$minutes min" else "never"}")
    }

    fun setOnlyApp(pkg: String) {
        onlyApp.value = pkg
        prefs.edit().putString("onlyApp", pkg).apply()
        log("Standard: ${if (pkg.isEmpty()) "every app" else "only $pkg"}, from the next start")
    }

    fun noteCaptureExplained() {
        captureExplained = true
        explainCapture.value = false
        prefs.edit().putBoolean("captureExplained", true).apply()
    }

    fun setHome(shown: List<HomeBlock>) {
        if (shown == home.value) return
        home.value = shown
        prefs.edit().putString("home", HomeLayout.write(shown)).apply()
        log("Start page: ${HomeLayout.write(shown).ifEmpty { "empty" }}")
    }

    fun setStartWithApp(on: Boolean) {
        startWithApp.value = on
        prefs.edit().putBoolean("startWithApp", on).apply()
    }

    fun setStreamBaseOverride(value: String) {
        streamBaseOverride.value = value.trim().trimEnd('/')
        prefs.edit().putString("streamBase", streamBaseOverride.value).apply()
    }

    fun setAdbPaired(on: Boolean) {
        adbPaired.value = on
        prefs.edit().putBoolean("adbPaired", on).apply()
    }

    fun select(speaker: Speaker) {
        selected.value = speaker
        if (isExtra(speaker)) {
            extras.value = extras.value.filterNot { sameDevice(it, speaker) }
            saveExtras()
        }
        prefs.edit()
            .putString("speakerIp", speaker.ip)
            .putString("speakerUdn", speaker.udn)
            .putString("speakerRoom", speaker.room)
            .putString("speakerModel", speaker.model)
            .putString("speakerProtocol", speaker.protocol.name)
            .putString("speakerAddress", speaker.address)
            .putString("speakerDetails", speaker.details)
            .apply()
        refreshVolume()
    }

    fun discover(context: Context) {
        if (searching.value) return
        // Without a Wi-Fi there is nobody to be found, and the page says so.
        if (!onLan()) {
            log("Search: no Wi-Fi")
            lan.value = false
            return
        }
        searching.value = true
        // The search takes seconds; the one that is chosen already can say at once how loud it is.
        if (selected.value != null) refreshVolume()
        scope.launch {
            try {
                // 1. Quickly via SSDP and mDNS (multicast)
                var found = Discovery.search(context)

                // 2. If that finds nothing, scan the local network (routers
                //    sometimes filter multicast). Hits show up in the list right away.
                if (found.isEmpty()) {
                    val ip = Net.localIp(context)
                    if (ip != null) {
                        // A search during a stream must not overwrite "Live".
                        if (!running.value) status.value = text(R.string.status_scanning)
                        found = Discovery.scan(ip) { sp -> addFound(sp) }
                        if (!running.value) status.value = text(R.string.status_ready)
                    }
                }

                val current = selected.value
                val merged = Discovery.merge(Ssdp.visibleOnly(found + speakers.value + listOfNotNull(current) + extras.value))
                speakers.value = merged
                if (current == null && merged.size == 1) select(merged.first())
                else if (current != null) refreshSelected(current, merged)
                // The empty state is already shown in the list; no duplicate message.
                refreshVolume()
                refreshExtraVolumes()
            } finally {
                searching.value = false
            }
        }
    }

    /**
     * The search may have found another way into the selected device, or a better one.
     * While streaming, the running driver stays as it is.
     */
    private fun refreshSelected(current: Speaker, merged: List<Speaker>) {
        if (running.value) return
        merged.firstOrNull { row -> row.udn == current.udn || row.alternatives.any { it.udn == current.udn } }
            ?.takeIf { it != current }
            ?.let { select(it) }
    }

    /** Adds a speaker found during the search right away. */
    private fun addFound(speaker: Speaker) {
        val merged = Discovery.merge(listOf(speaker) + speakers.value)
        speakers.value = merged
        if (selected.value == null && merged.size == 1) select(speaker)
    }

    fun addManual(ip: String) {
        val clean = ip.trim()
        if (clean.isEmpty()) return
        scope.launch {
            val speaker = Discovery.probe(clean).firstOrNull()
            if (speaker == null) {
                message.value = text(R.string.msg_no_speaker_at, clean)
            } else {
                speakers.value = Discovery.merge(listOf(speaker) + speakers.value)
                // With a speaker chosen already, this one is only listed: it may be meant to play along.
                if (selected.value == null) select(speaker)
            }
        }
    }

    /** [speaker] is who the stream really went to, if not the selected one's first way in. */
    fun refreshVolume(speaker: Speaker? = selected.value) {
        val target = speaker ?: return
        activeControl = SpeakerDrivers.control(target)
        scope.launch {
            val control = SpeakerDrivers.control(target)
            val asked = System.nanoTime()
            val now = runCatching { control.volume() }.getOrNull()
            // Set while the speaker was asked (a scene does both at once): what was set counts.
            if (volumeSetAt < asked - SETTLE_NANOS || volume.value == null) volume.value = now
            muted.value = runCatching { control.muted() }.getOrDefault(false)
            // Only Sonos has these settings.
            eq.value = (control as? Sonos)?.let { sonos -> runCatching { sonos.eq() }.getOrNull() }
            eqOnSpeaker = eq.value
        }
    }

    /** Who the slider talks to. */
    @Volatile
    private var activeControl: SpeakerControl? = null

    private fun control(): SpeakerControl? = activeControl ?: selected.value?.let { SpeakerDrivers.control(it) }

    private var eqJob: Job? = null

    /** What the speaker has, as far as we know; set on load and after sending. */
    @Volatile
    private var eqOnSpeaker: Eq? = null

    /**
     * Like [setVolume]: only the last value of a drag is sent. Only what
     * differs from the speaker is sent, so a bass drag does not also rewrite
     * the treble.
     */
    fun setEq(value: Eq) {
        val speaker = selected.value ?: return
        eq.value = value
        eqJob?.cancel()
        eqJob = scope.launch {
            delay(150)
            val before = eqOnSpeaker
            runCatching {
                val sonos = Sonos(speaker)
                if (before == null || before.bass != value.bass) sonos.setBass(value.bass)
                if (before == null || before.treble != value.treble) sonos.setTreble(value.treble)
                if (before == null || before.loudness != value.loudness) sonos.setLoudness(value.loudness)
                if (value.night != null && before?.night != value.night) sonos.setNightMode(value.night)
                if (value.speech != null && before?.speech != value.speech) sonos.setSpeech(value.speech)
                eqOnSpeaker = value
            }.onFailure { message.value = problem(R.string.msg_eq_error, it, speaker) }
        }
    }

    private var volumeJob: Job? = null
    @Volatile
    private var volumeSetAt = Long.MIN_VALUE / 2

    /**
     * The slider calls this for every frame of a drag. Only the last value is
     * sent, shortly after, so requests cannot overtake each other.
     */
    fun setVolume(v: Int) {
        val target = control() ?: return
        val value = v.coerceIn(0, 100)
        volume.value = value
        volumeSetAt = System.nanoTime()
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(150)
            runCatching {
                target.setVolume(value)
                // As in the Sonos app: changing the volume ends muting.
                if (muted.value) setMuted(false)
            }.onFailure { message.value = problem(R.string.msg_volume_error, it) }
        }
    }

    /**
     * One step up or down for every speaker that plays, each from where it is: the volume
     * keys and the drag on the button. False if there is no volume to set.
     */
    fun stepVolume(step: Int): Boolean {
        val now = volume.value ?: return false
        if (step == 0) return true
        setVolume(now + step)
        if (running.value) {
            for (speaker in extras.value) {
                val own = extraVolumes.value[speaker.udn] ?: continue
                // A Sonos in the group of another keeps its own volume, too.
                if (extraStates.value[speaker.udn] == OutputState.PLAYING) setExtraVolume(speaker, own + step)
            }
        }
        for (room in SonosCenter.groupedRooms()) {
            if (running.value && extras.value.any { it.udn == room.udn }) continue
            SonosCenter.volumes.value[room.udn]?.let { SonosCenter.setVolume(room, (it + step).coerceIn(0, 100)) }
        }
        return true
    }

    /** Mutes everything that plays, and lets all of it be heard again. */
    fun setMuted(on: Boolean) {
        val target = control() ?: return
        muted.value = on
        val along = extras.value
        val grouped = SonosCenter.groupedRooms().filter { room -> along.none { it.udn == room.udn } }
        scope.launch {
            along.forEach { runCatching { SpeakerDrivers.control(it).setMuted(on) } }
            grouped.forEach { runCatching { SonosHome(it.ip).setMuted(on) } }
        }
        scope.launch {
            runCatching { target.setMuted(on) }
                .onFailure {
                    muted.value = !on
                    message.value = problem(R.string.msg_volume_error, it)
                }
        }
    }

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    fun log(line: String) {
        val stamped = synchronized(timeFormat) { "${timeFormat.format(Date())}  $line" }
        android.util.Log.i("Sunus", line)
        AppLog.append(line)
        requestLog.update { (listOf(stamped) + it).take(100) }
    }
}
