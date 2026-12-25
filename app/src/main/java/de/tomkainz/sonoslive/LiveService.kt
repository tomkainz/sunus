package de.tomkainz.sonoslive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps the live stream alive, captures audio and points the speaker at the URL.
 *
 * Foreground service of type mediaProjection: from Android 14 on, projection
 * consent must exist before the service enters the foreground with this type,
 * which is why resultCode/data from the Activity come along in the start Intent.
 */
class LiveService : Service() {

    private var server: LiveStreamServer? = null
    private var engine: CaptureEngine? = null
    private var projection: MediaProjection? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lowLatencyLock: WifiManager.WifiLock? = null

    private val handler = Handler(Looper.getMainLooper())
    @Volatile
    private var endpoint: StreamEndpoint? = null
    @Volatile
    private var driver: SpeakerDriver? = null

    /** What the running stream carries. */
    private var source = CaptureMode.STANDARD
        set(value) {
            field = value
            AppState.source.value = value
        }

    /** The speakers that play along with the selected one. */
    @Volatile
    private var extras: ExtraOutputs? = null
    private val watchers = mutableListOf<Job>()
    private var netWatch: NetWatch? = null
    private val volumeKeys by lazy { VolumeKeys(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                return START_NOT_STICKY
            }
            // From the notification, while the player is what the stream carries.
            ACTION_PLAYER_TOGGLE, ACTION_PLAYER_NEXT -> {
                if (server != null && source == CaptureMode.PLAYER) {
                    if (intent.action == ACTION_PLAYER_NEXT) Player.next() else Player.toggle(this)
                } else if (server == null) stopSelf()
                return START_NOT_STICKY
            }
        }

        // Already streaming (double tap, second consent): keep the running
        // stream. startForeground is still due after startForegroundService.
        val modeName = intent?.getStringExtra(EXTRA_MODE) ?: AppState.mode.value.name
        val mode = runCatching { CaptureMode.valueOf(modeName) }.getOrDefault(AppState.mode.value)
        server?.let { running ->
            // Something else is to go into the running stream (the player instead of the phone's
            // sound, or the other way round): the speakers stay on it, only the source changes.
            if (mode != source) {
                AppState.log("Source: $source -> $mode")
                running.sourceChanges()
                stopSource(next = mode)
                source = mode
                startInForeground(mode)
                if (!startSource(mode, intent, running)) stopEverything()
            } else startInForeground(mode)
            return START_NOT_STICKY
        }

        Diagnose.beginSession()
        source = mode
        restoreLeftoverVolume(this)

        startInForeground(mode)
        acquireWifiLock()

        val speaker = AppState.selected.value
        if (speaker == null) {
            AppState.message.value = getString(R.string.msg_no_speaker)
            stopSelf()
            return START_NOT_STICKY
        }

        val ip = Net.localIp(this, speaker.ip)
        if (ip == null) {
            Diagnose.fail(this, Diagnose.Code.D1)
            stopSelf()
            return START_NOT_STICKY
        }

        val srv = LiveStreamServer()
        try {
            srv.start()
        } catch (e: Exception) {
            Diagnose.fail(this, Diagnose.Code.D2, e.message, e.stackTraceToString())
            stopSelf()
            return START_NOT_STICKY
        }
        server = srv
        srv.processor = Sound.processor
        Sound.settings.value.takeIf { it.filters().isNotEmpty() }?.let { AppState.log("Sound: ${Sound.describe(it)}") }

        // For the emulator, the stream address can be set by hand
        // (the Sonos only reaches the emulator through host port forwarding).
        val base = AppState.streamBaseOverride.value.ifBlank { "http://$ip:${srv.port}" }
        val stream = StreamEndpoint(base, srv, ip)
        endpoint = stream
        AppState.streamUrl.value = stream.url

        // Clear the old message now, not after starting: capture runs in its
        // own thread and can fail before that.
        AppState.message.value = null
        // Only the speaker may fetch the stream, not every device on the Wi-Fi.
        // With a hand-set address (emulator port forwarding) anyone may. Who else
        // counts as the speaker (say, a group member that fetches for the
        // coordinator) is up to its driver. AirPlay is sent the audio instead,
        // so with it nobody needs to fetch anything.
        if (AppState.streamBaseOverride.value.isBlank()) {
            srv.allowPeer = { peer ->
                val active = driver
                (active != null && active.pullsStream && (peer == speaker.ip || active.allowsPeer(peer))) ||
                    extras?.allows(peer) == true
            }
        }
        srv.delayMs = { peer -> AppState.delayForPeer(peer) }
        srv.reserveMs = { AppState.reserveMs.value }
        AppState.log("Stream: ${AppState.reserveMs.value} ms in store at the speaker")

        // If capture ends by itself, end the service too instead of showing
        if (!startSource(mode, intent, srv)) {
            stopSelf()
            return START_NOT_STICKY
        }

        AppState.running.value = true
        if (!MainActivity.visible && (SunusWidget.present(this) || Sound.perApp.value)) NowPlaying.start(this)
        // While the stream runs the volume keys belong to the speakers, if the user wants that.
        watchers += AppState.scope.launch {
            AppState.volumeKeys.collect { on ->
                handler.post { if (on && AppState.running.value) volumeKeys.start() else volumeKeys.stop() }
            }
        }
        // The notification names the player's title and follows it.
        watchers += AppState.scope.launch {
            combine(Player.active, Player.index, Player.playing, Player.queue) { _, _, _, _ -> Unit }.drop(1).collect {
                handler.post {
                    if (server != null) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
                }
            }
        }
        cutHere = false
        addressPending = false
        hurryUntil = 0
        srv.onCut = { here -> handler.post { hurry(here) } }
        netWatch = NetWatch(this) { Lan.changed(); handler.post { networkChanged() } }.also { it.start() }
        pointSpeakerAtStream()
        playAlong(stream, speaker)
        startWatchdog()
        // Not sticky: after a crash the system would restart the service without
        // the capture consent, and it would only send silence.
        return START_NOT_STICKY
    }

    /** Lets [mode] feed [srv]. False if it cannot; the reason is already reported. */
    private fun startSource(mode: CaptureMode, intent: Intent?, srv: LiveStreamServer): Boolean {
        if (mode == CaptureMode.PLAYER) {
            AppState.status.value = getString(R.string.status_live_player)
            Player.attach(srv)
            return true
        }
        if (mode == CaptureMode.ANNOUNCE) {
            // Nothing to feed: the stream keeps itself going with silence, the message is laid over it.
            AppState.status.value = getString(R.string.status_live_announce)
            return true
        }
        val eng = CaptureEngine(this, srv, onLive = { handler.postDelayed({ checkMediaVolume() }, VOLUME_CHECK_MS) }) { handler.post { if (engine != null) stopEverything() } }
        engine = eng

        if (mode == CaptureMode.STANDARD) {
            val proj = buildProjection(intent)
            if (proj == null) {
                Diagnose.fail(this, Diagnose.Code.S3)
                return false
            }
            projection = proj
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    // Not when the service itself has let go of it to change the source.
                    handler.post { if (projection === proj) stopEverything() }
                }
            }, handler)
            if (AppState.muteLocal.value) muteMusicStream()
            eng.startStandard(proj)
        } else {
            // REMOTE_SUBMIX mutes the phone anyway.
            eng.startAllApps()
        }
        return true
    }

    /** Ends what feeds the stream; the stream and the speakers stay. [next] is what feeds it from now on. */
    private fun stopSource(next: CaptureMode) {
        // The player goes on if it is the one to take over (it has just been told what to play);
        // if the phone's own sound takes over, it has stopped.
        Player.detach(keepPlaying = next == CaptureMode.PLAYER)
        // Nobody would hear a wish while the stream carries something else.
        if (next != CaptureMode.PLAYER) Jukebox.stop()
        engine?.stop()
        engine = null
        val old = projection
        projection = null
        runCatching { old?.stop() }
        restoreMusicStream()
    }

    override fun onDestroy() {
        stopInternals()
        super.onDestroy()
    }

    // ---- Speaker ----------------------------------------------------------

    /**
     * True while the speaker is being pointed at the stream or checked. Play can
     * take many seconds to answer; a second one from the watchdog in that time
     * would restart the speaker's connection attempt.
     */
    private val speakerBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lastSpeakerState = ""
    private var lastCheckError = ""
    private var ticks = 0
    private var silencedFor = 0
    private var playingChecks = 0

    /** The device's ways in that have not had their turn in this stream. */
    private val untried = ArrayDeque<Speaker>()
    private var firstFailure: Exception? = null
    private var firstFailurePulled = true
    @Volatile
    private var playingTo: Speaker? = null

    /**
     * Starts with the way that worked last time, or the one the search put first.
     * The other ways of a device get their turn if it will not play.
     */
    private fun pointSpeakerAtStream() {
        val speaker = AppState.selected.value ?: return
        val remembered = Remembered(this).get(wayKey(speaker))
        val ways = (listOf(speaker) + speaker.alternatives).sortedByDescending { it.protocol.name == remembered }
        untried.clear()
        untried.addAll(ways)
        firstFailure = null
        speakerBusy.set(true)
        AppState.scope.launch {
            try {
                tryNextWay()
            } finally {
                speakerBusy.set(false)
            }
        }
    }

    private fun wayKey(speaker: Speaker) = "way.${speaker.ip}"

    /**
     * Starts the speakers that play along, and follows what is chosen while the stream
     * runs: a speaker added or taken away, or held back by another amount. A slider
     * sends many values, so a change counts once it has rested for a moment.
     */
    @OptIn(FlowPreview::class)
    private fun playAlong(stream: StreamEndpoint, main: Speaker) {
        val outputs = ExtraOutputs(this, stream)
        extras = outputs
        outputs.apply(main, AppState.extras.value, AppState.delays.value)
        watchers += AppState.scope.launch {
            combine(AppState.extras, AppState.delays.debounce(700)) { speakers, delays -> speakers to delays }
                .collect { (speakers, delays) -> outputs.apply(main, speakers, delays) }
        }
        watchers += AppState.scope.launch {
            AppState.delays.map { it[main.udn] ?: 0 }.distinctUntilChanged().drop(1).debounce(700).collect { restartMain() }
        }
    }

    /** The main speaker is to be held back by another amount: that only takes hold in a new connection. */
    private fun restartMain() {
        val stream = endpoint ?: return
        val to = playingTo ?: return
        if (!AppState.running.value || !speakerBusy.compareAndSet(false, true)) return
        try {
            AppState.log("Delay changed, pointing the speaker at the stream again")
            driver?.let { previous -> runCatching { previous.stop() } }
            val fresh = SpeakerDrivers.driver(this, to, mainDelay())
            driver = fresh
            fresh.start(stream)
        } catch (e: Exception) {
            AppState.log("Restart for the delay failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            speakerBusy.set(false)
        }
    }

    private fun mainDelay() = AppState.selected.value?.let { AppState.delayOf(it) } ?: 0

    /** One way after the other, until one has been told to play. Runs off the main thread. */
    private fun tryNextWay() {
        val stream = endpoint ?: return
        while (AppState.running.value) {
            val candidate = untried.removeFirstOrNull() ?: break
            val attempt = SpeakerDrivers.driver(this, candidate, mainDelay())
            driver?.let { previous -> runCatching { previous.stop() } }
            driver = attempt
            playingTo = candidate
            try {
                attempt.start(stream)
                AppState.refreshVolume(candidate)
                return
            } catch (e: Exception) {
                if (!AppState.running.value) return
                AppState.log("${candidate.protocol}: ${e.javaClass.simpleName}: ${e.message}")
                noteFailure(e, attempt)
            }
        }
        reportFailure(stream)
        // A Sonos that does not answer is watched until it does, as it always was. The
        // others have been through everything there is to try.
        if (playingTo?.protocol != SpeakerProtocol.SONOS) handler.post { stopEverything() }
    }

    private fun noteFailure(e: Exception, attempt: SpeakerDriver) {
        // The first failure is the one to report: it is from the way most likely to work.
        if (firstFailure == null) {
            firstFailure = e
            firstFailurePulled = attempt.pullsStream
        }
    }

    private fun reportFailure(stream: StreamEndpoint) {
        val e = firstFailure ?: return
        val srv = stream.server
        val requests = srv.streamRequests.get()
        val refused = synchronized(srv.refusedPeers) { srv.refusedPeers.toList() }
        val facts = "Stream URL: ${stream.url}\nStream requests: $requests\n" +
            "Refused: ${refused.ifEmpty { listOf("none") }.joinToString()}\n\n" +
            e.stackTraceToString()
        val code = Diagnose.Code.forSpeakerFailure(e, requests, firstFailurePulled)
        Diagnose.fail(this@LiveService, code, e.message, facts)
    }

    /**
     * Keeps playback going: if the speaker switches source (say, from its own
     * app), we shut down; if it drops out, we point it at the stream again.
     */
    private fun startWatchdog() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!AppState.running.value) return
                val endsAt = SonosCenter.streamEndsAt
                if (endsAt in 1..System.currentTimeMillis()) {
                    AppState.log("Sleep timer: stopping the stream")
                    stopEverything()
                    return
                }
                val quietLimit = AppState.quietStopMin.value
                if (quietLimit > 0 && source.captures && (server?.quietMs() ?: 0) >= quietLimit * 60_000L) {
                    AppState.log("Nothing to hear for $quietLimit min: stopping the stream")
                    stopEverything()
                    // After the stop, which clears nothing but would be followed by "ready".
                    AppState.message.value = getString(R.string.msg_quiet_stop, quietLimit)
                    return
                }
                // Once a minute, so the log shows how things went before something breaks.
                if (++ticks % 24 == 0) AppState.log("Stream: ${server?.stats()}. ${deviceState()}")
                raiseIfSilenced()
                extras?.check()
                checkSpeaker()
                handler.postDelayed(this, 2500)
            }
        }, 2500)
    }

    /** Network. Leaves nothing playing if the stream was switched off in the meantime. */
    private fun pointAgain(target: SpeakerDriver, stream: StreamEndpoint) {
        if (driver !== target) return
        server?.endUnheard()
        if (driver !== target) return
        target.start(stream)
        if (driver !== target) runCatching { target.stop() }
    }

    /** Asks the speaker how it is doing, off the main thread and one at a time. */
    private fun checkSpeaker() {
        val target = driver
        val stream = endpoint
        if (target != null && stream != null && speakerBusy.compareAndSet(false, true)) {
            AppState.scope.launch {
                try {
                    if (addressPending) {
                        pointAgain(target, stream)
                        addressPending = false
                        cutHere = false
                        return@launch
                    }
                    val check = target.check(stream)
                    // Switched off, or to another speaker, while this one was being asked.
                    if (driver !== target) return@launch
                    lastCheckError = ""
                    when (check) {
                        is SpeakerCheck.Fine -> if (cutHere && target.pullsStream && !check.state.startsWith("PAUSED") && server?.mainIsFetching() == false) {
                            // It still plays what it has in store, but nothing follows on the old connection.
                            AppState.log("The connection broke off here, pointing the speaker at the stream again (${check.state})")
                            lastSpeakerState = ""
                            pointAgain(target, stream)
                            cutHere = false
                        } else {
                            if (check.state.isNotEmpty() && check.state != lastSpeakerState) {
                                lastSpeakerState = check.state
                                AppState.log("Speaker state: ${check.state}")
                            }
                            if (check.state == "PLAYING" && ++playingChecks == WAY_PROVEN_CHECKS) {
                                playingTo?.let { Remembered(this@LiveService).set(wayKey(it), it.protocol.name) }
                            }
                        }
                        is SpeakerCheck.Restart -> {
                            lastSpeakerState = ""
                            AppLog.append("Pointing the speaker at the stream again: ${check.reason}")
                            pointAgain(target, stream)
                            cutHere = false
                        }
                        is SpeakerCheck.Left -> {
                            AppState.log("The speaker left the stream for another source (${check.source ?: "unknown"}${check.scheme.let { if (it.isEmpty()) "" else ", $it" }}), stopping")
                            // Someone switched source: end the stream, but do not
                            // stop the speaker, it is playing the new source now.
                            driver = null
                            val told = whatItPlays(check.source)
                            handler.post {
                                stopEverything()
                                // Otherwise the stream would seem to have ended for no reason.
                                AppState.message.value = told
                            }
                        }
                        is SpeakerCheck.Failed -> {
                            AppState.log("Speaker failed: ${check.reason}")
                            noteFailure(check.cause ?: IOException(check.reason), target)
                            lastSpeakerState = ""
                            playingChecks = 0
                            tryNextWay()
                        }
                    }
                } catch (e: Exception) {
                    // Next round tries again. The first failure in a row is worth a line:
                    // the phone cannot reach the speaker.
                    val error = "${e.javaClass.simpleName}: ${e.message}"
                    if (error != lastCheckError) AppState.log("Speaker check failed: $error")
                    lastCheckError = error
                } finally {
                    speakerBusy.set(false)
                }
            }
        }
    }

    /** What the user reads when the speaker was given something else to play. */
    private fun whatItPlays(source: SonosPlaying.Source?): String {
        val room = (playingTo ?: AppState.selected.value)?.room.orEmpty()
        val name = when (source) {
            SonosPlaying.Source.TV -> R.string.sonos_tv
            SonosPlaying.Source.LINE_IN -> R.string.sonos_line_in
            SonosPlaying.Source.RADIO -> R.string.left_radio
            SonosPlaying.Source.MUSIC -> R.string.left_music
            else -> return getString(R.string.msg_speaker_left, room)
        }
        return getString(R.string.msg_speaker_left_for, room, getString(name))
    }

    /** Android ended the speaker's connection, and it has not been pointed at the stream again since. */
    @Volatile
    private var cutHere = false
    private var hurryUntil = 0L

    /**
     * A connection broke off: every moment until the speaker is back is silence, so the
     * watchdog's next round is not waited for. [here]: see [LiveStreamServer.onCut].
     */
    private fun hurry(here: Boolean) {
        if (!AppState.running.value) return
        if (here) cutHere = true
        val now = SystemClock.elapsedRealtime()
        val waiting = now < hurryUntil
        hurryUntil = now + HURRY_MS
        if (!waiting) handler.postDelayed(hurried, 150)
    }

    private val hurried = object : Runnable {
        override fun run() {
            if (!AppState.running.value) return
            if (server?.mainIsFetching() == true || SystemClock.elapsedRealtime() >= hurryUntil) {
                hurryUntil = 0
                return
            }
            extras?.check()
            checkSpeaker()
            handler.postDelayed(this, 400)
        }
    }

    /**
     * The phone's networks changed. With another address the stream is somewhere else now:
     * the speakers have to be told, or they would knock at the old address.
     */
    private fun networkChanged() {
        val old = endpoint ?: return
        val speaker = AppState.selected.value ?: return
        val srv = server ?: return
        if (!AppState.running.value || AppState.streamBaseOverride.value.isNotBlank()) return
        // None on the Wi-Fi: it is gone for now. The next change brings the new one.
        val ip = Net.localIp(this, speaker.ip, orAny = false) ?: return
        if (ip == old.localIp) return
        if (!speakerBusy.compareAndSet(false, true)) {
            handler.postDelayed({ networkChanged() }, 400)
            return
        }
        val moved = StreamEndpoint("http://$ip:${srv.port}", srv, ip)
        AppState.log("Network: the stream moves from ${old.localIp} to $ip")
        endpoint = moved
        AppState.streamUrl.value = moved.url
        // What the speaker has until it is told is the old address, not "another source".
        addressPending = true
        extras?.moveTo(moved, speaker, AppState.extras.value, AppState.delays.value)
        speakerBusy.set(false)
        checkSpeaker()
    }

    /** The speaker does not know the stream's new address yet. */
    @Volatile
    private var addressPending = false

    private fun deviceState(): String {
        val power = getSystemService(android.os.PowerManager::class.java)
        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION") val info = wifi?.connectionInfo
        return "Wi-Fi ${info?.rssi} dBm, ${info?.linkSpeed} Mbit/s, ${info?.frequency} MHz, " +
            "screen ${if (power.isInteractive) "on" else "off"}, doze ${power.isDeviceIdleMode}, " +
            "battery saver ${power.isPowerSaveMode}"
    }

    // ---- Projection -------------------------------------------------------

    private fun buildProjection(intent: Intent?): MediaProjection? {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (resultCode == 0 || data == null) return null
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return mpm.getMediaProjection(resultCode, data)
    }

    // ---- Phone volume -----------------------------------------------------

    /** Once the sound of all apps flows: does the phone turn it down before it gets here? See [MediaVolume]. */
    private fun checkMediaVolume() {
        if (AppState.source.value != CaptureMode.ALL_APPS || engine == null) return
        val percent = MediaVolume.percent(this)
        AppState.log("All apps: media volume of the capture is $percent %")
        if (!MediaVolume.low(percent)) return
        // A low one may be on purpose, so it is said once. The system check always says it, and can raise it.
        val prefs = prefs(this)
        if (prefs.getBoolean(KEY_VOLUME_HINT_SEEN, false)) return
        prefs.edit().putBoolean(KEY_VOLUME_HINT_SEEN, true).apply()
        AppState.message.value = getString(R.string.msg_all_apps_volume, percent)
    }

    /**
     * An app plays and nothing of it gets here, because the capture's volume is at 0: nobody could
     * turn that up, the volume keys belong to the speaker now. One moment of silence is not enough
     * for that, and a 0 with sound means nothing on this phone.
     */
    private fun raiseIfSilenced() {
        val silenced = AppState.source.value == CaptureMode.ALL_APPS && engine != null && AppState.level.value == 0f &&
            getSystemService(AudioManager::class.java).isMusicActive && MediaVolume.percent(this) == 0
        silencedFor = if (silenced) silencedFor + 1 else 0
        if (silencedFor == SILENCED_TICKS) MediaVolume.full(this)
    }

    // The saved volume lives in the preferences, so it comes back even if the
    // process died while the phone was muted.
    private fun muteMusicStream() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        prefs(this).edit().putInt(KEY_SAVED_VOLUME, am.getStreamVolume(AudioManager.STREAM_MUSIC)).apply()
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
    }

    private fun restoreMusicStream() = restoreLeftoverVolume(this)

    // ---- Teardown ---------------------------------------------------------

    private fun stopEverything() {
        stopInternals()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopInternals() {
        AppState.running.value = false
        AppState.source.value = null
        AppState.status.value = getString(R.string.status_ready)
        Jukebox.stop()
        if (!MainActivity.visible) NowPlaying.stop()
        SonosCenter.streamStopped()
        RoomTuning.cancel()
        handler.removeCallbacksAndMessages(null)
        watchers.forEach { it.cancel() }
        watchers.clear()
        volumeKeys.stop()
        netWatch?.stop()
        netWatch = null
        extras?.stop()
        extras = null
        // Network: not on the main thread, where it would fail silently.
        driver?.let { target ->
            AppState.scope.launch {
                runCatching { target.stop() }
                // AirPlay has a volume only while connected.
                AppState.refreshVolume()
            }
        }
        driver = null
        endpoint = null
        playingTo = null
        Player.detach()
        engine?.stop()
        engine = null
        server?.stop()
        server = null
        runCatching { projection?.stop() }
        projection = null
        restoreMusicStream()
        AppState.streamUrl.value = null
        AppState.clients.value = 0
        AppState.audioFlowing.value = false
        AppState.level.value = 0f
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wifiLock = null
        runCatching { if (lowLatencyLock?.isHeld == true) lowLatencyLock?.release() }
        lowLatencyLock = null
    }

    // ---- Foreground -------------------------------------------------------

    /**
     * The service type must match the mode. mediaProjection may only be set
     * when capture consent really exists (Standard mode, the Activity just
     * obtained it). Otherwise, from Android 14 on, Android rejects the start
     * with a SecurityException ("all of the permissions
     * [FOREGROUND_SERVICE_MEDIA_PROJECTION] any of
     * [CAPTURE_VIDEO_OUTPUT, android:project_media]") and the app crashes.
     * All apps mode has no projection, so connectedDevice is enough there.
     */
    private fun startInForeground(mode: CaptureMode) {
        val standard = mode == CaptureMode.STANDARD
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            val type = if (standard) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LiveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_logo)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        // The player's title with pause and next; otherwise only that the phone's sound is on the speaker.
        val track = Player.current.takeIf { source == CaptureMode.PLAYER }
        if (track != null) {
            fun player(code: Int, action: String) = PendingIntent.getService(
                this, code, Intent(this, LiveService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE
            )
            val playing = Player.playing.value
            builder.setContentTitle(track.title)
                .setContentText(listOf(track.artist, AppState.selected.value?.room.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "))
                .addAction(Notification.Action.Builder(
                    null, getString(if (playing) R.string.now_pause else R.string.now_play), player(2, ACTION_PLAYER_TOGGLE)
                ).build())
                .addAction(Notification.Action.Builder(null, getString(R.string.now_next), player(3, ACTION_PLAYER_NEXT)).build())
        } else {
            builder.setContentTitle(getString(R.string.app_name)).setContentText(getString(R.string.notif_live_text))
        }
        return builder.addAction(Notification.Action.Builder(null, getString(R.string.notif_stop), stop).build()).build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.channel_live), NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            description = getString(R.string.channel_live_desc)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * Keeps Wi-Fi from dozing between packets. HIGH_PERF no longer has an effect
     * on newer Android versions; LOW_LATENCY also turns off Wi-Fi power saving,
     * but Android honours it only while the app is in front and the screen is on.
     */
    @Suppress("DEPRECATION")
    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifiLock = wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sonos-live")
            ?.apply { runCatching { acquire() } }
        lowLatencyLock = wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "sonos-live-low-latency")
            ?.apply { runCatching { acquire() } }
    }

    companion object {
        private const val CHANNEL_ID = "sonos-live"
        private const val NOTIFICATION_ID = 1

        const val ACTION_START = "de.tomkainz.sonoslive.START"
        const val ACTION_STOP = "de.tomkainz.sonoslive.STOP"
        const val ACTION_PLAYER_TOGGLE = "de.tomkainz.sonoslive.PLAYER_TOGGLE"
        const val ACTION_PLAYER_NEXT = "de.tomkainz.sonoslive.PLAYER_NEXT"
        const val EXTRA_MODE = "mode"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        private const val KEY_SAVED_VOLUME = "savedMusicVolume"
        private const val KEY_VOLUME_HINT_SEEN = "volumeHintSeen"
        /** Android needs a moment to send the sound to the capture, and only then its volume is the one that is read. */
        private const val VOLUME_CHECK_MS = 1500L
        /** Looks of the watchdog in a row, so about five seconds. */
        private const val SILENCED_TICKS = 3

        /** How long after a break the speaker is asked more often than usual. */
        private const val HURRY_MS = 12_000L

        /** After about half a minute of playing, this way counts as the one for this device. */
        private const val WAY_PROVEN_CHECKS = 12

        private fun prefs(context: Context) =
            context.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

        /** Puts back the phone's media volume if a Standard stream muted it. */
        fun restoreLeftoverVolume(context: Context) {
            val prefs = prefs(context)
            val saved = prefs.getInt(KEY_SAVED_VOLUME, -1)
            if (saved < 0) return
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) }
            prefs.edit().remove(KEY_SAVED_VOLUME).apply()
        }

        fun startStandard(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, LiveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, CaptureMode.STANDARD.name)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun startAllApps(context: Context) {
            val intent = Intent(context, LiveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, CaptureMode.ALL_APPS.name)
            context.startForegroundService(intent)
        }

        /** The stream carries the app's own player: nothing to ask, nothing to pair. */
        fun startPlayer(context: Context) {
            val intent = Intent(context, LiveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, CaptureMode.PLAYER.name)
            context.startForegroundService(intent)
        }

        /** A stream for nothing but an announcement. */
        fun startAnnouncement(context: Context) {
            val intent = Intent(context, LiveService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, CaptureMode.ANNOUNCE.name)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, LiveService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
