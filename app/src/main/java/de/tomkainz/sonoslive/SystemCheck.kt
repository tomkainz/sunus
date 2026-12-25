package de.tomkainz.sonoslive

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Looks at what most often stands behind dropouts and a speaker that will not play: Android
 * slowing the app down in the background, a weak or slow Wi-Fi, a permission that is missing,
 * a speaker that does not answer. Every finding comes with what to do about it.
 */
object SystemCheck {

    enum class Grade { GOOD, WARN, BAD }

    /** Where a finding can be put right. */
    enum class Fix { BATTERY, APP_SETTINGS, WIFI, VOLUME, PAIR }

    data class Item(val grade: Grade, val title: String, val text: String, val fix: Fix? = null)

    /** Null: not looked yet. */
    val items = MutableStateFlow<List<Item>?>(null)
    val running = MutableStateFlow(false)

    fun run(context: Context) {
        if (running.value) return
        running.value = true
        val app = context.applicationContext
        AppState.scope.launch {
            try {
                val found = listOfNotNull(battery(app), saver(app), wifi(app)) + permissions(app) +
                    listOfNotNull(speaker(app), capture(app), stream(app))
                items.value = found
                AppState.log("System check: " + found.joinToString("; ") { "${it.grade} ${it.title}" })
            } finally {
                running.value = false
            }
        }
    }

    private fun text(id: Int, vararg args: Any) = AppState.text(id, *args)

    // ---- What is looked at ------------------------------------------------

    private fun battery(context: Context): Item {
        val power = context.getSystemService(PowerManager::class.java)
        return if (power.isIgnoringBatteryOptimizations(context.packageName)) {
            Item(Grade.GOOD, text(R.string.check_battery), text(R.string.check_battery_good))
        } else Item(Grade.WARN, text(R.string.check_battery), text(R.string.check_battery_warn), Fix.BATTERY)
    }

    private fun saver(context: Context): Item? {
        val power = context.getSystemService(PowerManager::class.java)
        return if (power.isPowerSaveMode) Item(Grade.WARN, text(R.string.check_saver), text(R.string.check_saver_warn)) else null
    }

    private fun wifi(context: Context): Item {
        val title = text(R.string.check_wifi)
        if (Net.localIp(context) == null) return Item(Grade.BAD, title, text(R.string.check_wifi_none), Fix.WIFI)
        val manager = context.applicationContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION") val info = manager?.connectionInfo
        val mhz = info?.frequency ?: -1
        val dbm = info?.rssi ?: -127
        // The emulator and a cable have no radio to speak of.
        if (mhz <= 0 || dbm <= -127) return Item(Grade.GOOD, title, text(R.string.check_wifi_plain))
        val band = band(mhz)
        val speed = info?.linkSpeed ?: 0
        val facts = text(R.string.check_wifi_facts, band, dbm, speed)
        return when (rate(mhz, dbm)) {
            Signal.WEAK -> Item(Grade.WARN, title, facts + " " + text(R.string.check_wifi_weak), Fix.WIFI)
            Signal.SLOW_BAND -> Item(Grade.WARN, title, facts + " " + text(R.string.check_wifi_24), Fix.WIFI)
            Signal.FINE -> Item(Grade.GOOD, title, facts)
        }
    }

    enum class Signal { FINE, SLOW_BAND, WEAK }

    /** "2,4", "5" or "6" GHz for a channel's frequency in MHz. */
    fun band(mhz: Int) = when {
        mhz < 3000 -> "2,4"
        mhz < 5925 -> "5"
        else -> "6"
    }

    /** A weak signal matters more than the band: with it, every band stutters. */
    fun rate(mhz: Int, dbm: Int) = when {
        dbm < WEAK_DBM -> Signal.WEAK
        mhz < 3000 -> Signal.SLOW_BAND
        else -> Signal.FINE
    }

    private fun permissions(context: Context): List<Item> {
        fun has(name: String) = context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED
        val out = ArrayList<Item>()
        if (Build.VERSION.SDK_INT >= 37 && !has("android.permission.ACCESS_LOCAL_NETWORK")) {
            out += Item(Grade.BAD, text(R.string.check_permissions), text(R.string.check_perm_network), Fix.APP_SETTINGS)
        }
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) {
            out += Item(Grade.WARN, text(R.string.check_permissions), text(R.string.check_perm_notifications), Fix.APP_SETTINGS)
        }
        if (AppState.mode.value == CaptureMode.STANDARD && !has(Manifest.permission.RECORD_AUDIO)) {
            out += Item(Grade.WARN, text(R.string.check_permissions), text(R.string.check_perm_record), Fix.APP_SETTINGS)
        }
        if (out.isEmpty()) out += Item(Grade.GOOD, text(R.string.check_permissions), text(R.string.check_perm_good))
        return out
    }

    private fun speaker(context: Context): Item {
        val title = text(R.string.check_speaker)
        val speaker = AppState.selected.value ?: return Item(Grade.WARN, title, text(R.string.check_speaker_none))
        val ms = answerMs(speaker)
        val mine = Net.localIp(context, speaker.ip)
        return when {
            ms == null -> Item(Grade.BAD, title, text(R.string.check_speaker_silent, speaker.room, speaker.ip))
            mine != null && !sameNet(mine, speaker.ip) ->
                Item(Grade.WARN, title, text(R.string.check_speaker_other_net, speaker.room, speaker.ip, mine))
            ms > SLOW_MS -> Item(Grade.WARN, title, text(R.string.check_speaker_slow, speaker.room, ms))
            else -> Item(Grade.GOOD, title, text(R.string.check_speaker_good, speaker.room, ms))
        }
    }

    /** The first three parts of both addresses agree: the usual home network. */
    fun sameNet(a: String, b: String): Boolean {
        val first = a.split('.')
        val second = b.split('.')
        if (first.size != 4 || second.size != 4) return true
        return first.take(3) == second.take(3)
    }

    /** How long the speaker takes to answer, the middle one of three tries. Null: not at all. */
    private fun answerMs(speaker: Speaker): Long? {
        val port = when (speaker.protocol) {
            SpeakerProtocol.SONOS -> 1400
            // Cast and AirPlay keep the port there, UPnP the address of its description.
            else -> speaker.address.toIntOrNull()
                ?: Regex(""":(\d{2,5})""").find(speaker.address.substringAfter("//"))?.groupValues?.get(1)?.toIntOrNull()
        }
        val times = (1..3).mapNotNull {
            val started = System.nanoTime()
            val answered = runCatching {
                if (port != null) Lan.socket(speaker.ip).use { it.connect(InetSocketAddress(speaker.ip, port), 1500) }
                else check(InetAddress.getByName(speaker.ip).isReachable(1500))
            }.isSuccess
            if (answered) (System.nanoTime() - started) / 1_000_000 else null
        }
        return times.sorted().getOrNull(times.size / 2)
    }

    private fun capture(context: Context): Item? {
        if (AppState.mode.value != CaptureMode.ALL_APPS) return null
        val title = text(R.string.check_capture)
        if (!AppState.adbPaired.value) return Item(Grade.WARN, title, text(R.string.check_capture_unpaired), Fix.PAIR)
        // Before that Android would only tell the volume of the phone's own speaker.
        if (!MediaVolume.counts()) return Item(Grade.GOOD, title, text(R.string.check_capture_ready))
        val percent = MediaVolume.percent(context)
        // Some phones say 0 all through a stream that can be heard.
        if (percent == 0) return Item(Grade.GOOD, title, text(R.string.check_capture_ready))
        return if (MediaVolume.low(percent)) Item(Grade.WARN, title, text(R.string.check_capture_quiet, percent), Fix.VOLUME)
        else Item(Grade.GOOD, title, text(R.string.check_capture_good, percent))
    }

    /** How the running stream has done so far. */
    private fun stream(context: Context): Item? {
        val server = LiveStreamServer.active ?: return null
        if (!AppState.running.value) return null
        val title = text(R.string.check_stream)
        return if (server.gaps == 0L && server.drops == 0L) Item(Grade.GOOD, title, text(R.string.check_stream_good))
        else Item(Grade.WARN, title, text(R.string.check_stream_gaps, server.gaps, server.maxWaitMs, server.drops))
    }

    // ---- Putting it right -------------------------------------------------

    /** True: something opens over the app, and the user comes back from it. False: done at once. */
    fun open(context: Context, fix: Fix): Boolean {
        val pkg = Uri.parse("package:${context.packageName}")
        val tries = when (fix) {
            Fix.VOLUME -> {
                MediaVolume.full(context)
                run(context)
                return false
            }
            Fix.PAIR -> {
                AppState.requestPairing.value = true
                return false
            }
            // Android's own question first; on phones without it, the list of all apps.
            Fix.BATTERY -> listOf(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            )
            Fix.APP_SETTINGS -> listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
            Fix.WIFI -> listOf(Intent(Settings.Panel.ACTION_WIFI), Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        for (intent in tries) {
            if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
        }
        AppState.log("System check: no settings page for $fix")
        return false
    }

    private const val WEAK_DBM = -72
    private const val SLOW_MS = 150L
}
