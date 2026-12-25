package de.tomkainz.sonoslive

import androidx.compose.runtime.LaunchedEffect
import androidx.activity.SystemBarStyle
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import de.tomkainz.sonoslive.adb.AdbManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        asking = false
        refreshPermissions()
        // If the notification request came from "Start pairing", continue right away.
        val continuePairing = pairingAfterPermission
        pairingAfterPermission = false
        if (continuePairing && notificationsAllowed()) startPairing()
        searchAgainAfterPermission()
    }

    /** The step of the room measurement that waits for the microphone permission, if one does. */
    private var measureAfterPermission: RoomTuning.Step? = null

    private val microphoneLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val step = measureAfterPermission
        measureAfterPermission = null
        if (granted && step != null) RoomTuning.start(this, step)
        else if (!granted) AppState.message.value = getString(R.string.room_need_microphone)
    }

    /** The room measurement listens with the phone's microphone. */
    private fun measureRoom(step: RoomTuning.Step) {
        AppState.log("Room tuning pressed: $step")
        if (AppState.simulatedRoom.isNotBlank() || granted(Manifest.permission.RECORD_AUDIO)) {
            RoomTuning.start(this, step)
        } else {
            measureAfterPermission = step
            microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Android's question about the permissions is open. */
    private var asking = false

    /** Follows the Wi-Fi while the app is in front. */
    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = lanChanged()
        override fun onLost(network: Network) = lanChanged()
    }

    private fun lanChanged() {
        Lan.changed()
        val on = AppState.onLan()
        val back = on && !AppState.lan.value
        if (on != AppState.lan.value) AppState.log(if (on) "Wi-Fi is there" else "No Wi-Fi")
        AppState.lan.value = on
        // What was looked for in vain is looked for again.
        if (back) {
            AppState.discover(applicationContext)
            connectAhead()
        }
    }

    /** A pairing is waiting for the notification permission. */
    private var pairingAfterPermission = false

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            LiveService.startStandard(this, result.resultCode, data)
        } else {
            AppState.log("Standard: no consent to record")
            AppState.message.value = getString(R.string.msg_no_consent)
        }
    }

    /**
     * The first search runs before the local network permission is granted and
     * finds nothing. Without this, "No Sonos found" stays until the user searches.
     * A grant takes a few seconds to reach the network, so this tries more than once.
     */
    private fun searchAgainAfterPermission() {
        if (AppState.speakers.value.isNotEmpty()) return
        if (Build.VERSION.SDK_INT >= 37 && !granted("android.permission.ACCESS_LOCAL_NETWORK")) return
        val app = applicationContext
        AppState.scope.launch {
            repeat(4) {
                delay(3000)
                while (AppState.searching.value) delay(200)
                if (AppState.speakers.value.isNotEmpty()) return@launch
                AppState.discover(app)
                while (AppState.searching.value) delay(200)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutostart(intent)
    }

    /** Sent by [AutomationActivity], but any app could send it: it obeys the same switch. */
    private fun handleAutostart(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTOSTART, false) != true) return
        intent.removeExtra(EXTRA_AUTOSTART)
        if (AppState.automationAllowed.value && !AppState.running.value) requestStart()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        lanChanged()
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerNetworkCallback(NetworkRequest.Builder().build(), networks)
        }
        NowPlaying.start(this)
        SonosCenter.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app launches with the black splash screen (Theme.SonosLive.Start).
        setTheme(R.style.Theme_SonosLive)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            // Dark icons in the system's bars on the light look, light ones on the dark.
            val dark = looksDark()
            LaunchedEffect(dark) {
                val clear = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(SystemBarStyle.auto(clear, clear) { dark }, SystemBarStyle.auto(clear, clear) { dark })
            }
            SonosLiveTheme {
                SonosLiveApp(
                    onStart = { requestStart() },
                    onStop = {
                        AppState.log("Stop pressed")
                        LiveService.stop(this)
                    },
                    onDiscover = { AppState.discover(this) },
                    onSelect = { AppState.select(it) },
                    onAddManual = { AppState.addManual(it) },
                    onSetVolume = { AppState.setVolume(it) },
                    onStartPairing = { startPairing() },
                    onMeasureRoom = { measureRoom(it) },
                    onCaptureExplained = {
                        AppState.noteCaptureExplained()
                        requestStart()
                    }
                )
            }
        }

        AppState.discover(this)
        ensurePermissions()
        if (!AppState.running.value) LiveService.restoreLeftoverVolume(this)
        if (savedInstanceState == null) handleAutostart(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        // The tile in the quick settings opened the app to start the stream.
        if (LiveTile.startRequested) {
            LiveTile.startRequested = false
            if (!AppState.running.value) requestStart()
        }
        connectAhead()
    }

    /**
     * Connect ADB as soon as the app opens: finding the port takes a few seconds, so "Start"
     * then begins immediately. Without a Wi-Fi Android keeps wireless debugging off, and the
     * search for it would only go through every port of the phone for nothing.
     */
    private fun connectAhead() {
        if (AppState.mode.value != CaptureMode.ALL_APPS || !AppState.adbPaired.value || AppState.running.value || !AppState.onLan()) return
        val app = applicationContext
        AppState.scope.launch { runCatching { AdbManager.connect(app) } }
    }

    override fun onStop() {
        super.onStop()
        visible = false
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks) }
        Announcement.leave()
        // The widget names the title as long as the stream runs.
        // The same for the equalizer that is remembered for each app.
        if (!AppState.running.value || !(SunusWidget.present(this) || Sound.perApp.value)) NowPlaying.stop()
        SonosCenter.stop()
        // Do not keep the ADB session (and Android's notice about it) open
        // while nothing is streaming. Network: not on the main thread.
        if (!AppState.running.value) {
            val app = applicationContext
            AppState.scope.launch { AdbManager.disconnectIfIdle(app) }
        }
    }

    // ---- Start of the selected mode --------------------------------------

    private fun requestStart() {
        AppState.log("Start pressed: ${AppState.mode.value}, speaker ${AppState.selected.value?.room}")
        if (AppState.selected.value == null) {
            AppState.message.value = getString(R.string.msg_pick_speaker)
            return
        }
        if (!AppState.onLan()) {
            AppState.message.value = getString(R.string.msg_no_wifi)
            return
        }
        when (AppState.mode.value) {
            CaptureMode.STANDARD -> {
                if (!granted(Manifest.permission.RECORD_AUDIO)) {
                    ensurePermissions(withMicrophone = true)
                    AppState.message.value = getString(R.string.msg_need_record)
                    return
                }
                // The first time, the app says in its own words what Android is about to ask.
                if (!AppState.captureExplained) {
                    AppState.explainCapture.value = true
                    return
                }
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                // Audio only: we create no VirtualDisplay. Force the full display
                // so the "single app" choice does not restrict the capture.
                val intent = if (Build.VERSION.SDK_INT >= 34) {
                    val config = android.media.projection.MediaProjectionConfig
                        .createConfigForDefaultDisplay()
                    mpm.createScreenCaptureIntent(config)
                } else {
                    mpm.createScreenCaptureIntent()
                }
                projectionLauncher.launch(intent)
            }
            // Never the user's choice of capture, see CaptureMode.
            CaptureMode.PLAYER, CaptureMode.ANNOUNCE -> Unit
            CaptureMode.ALL_APPS -> {
                if (!AppState.adbPaired.value) {
                    AppState.requestPairing.value = true
                    return
                }
                LiveService.startAllApps(this)
            }
        }
    }

    // ---- Permissions ------------------------------------------------------

    /** The microphone permission only matters for Standard mode, so only ask then. */
    private fun needed(withMicrophone: Boolean = AppState.mode.value == CaptureMode.STANDARD): List<String> {
        val list = mutableListOf<String>()
        if (withMicrophone) list += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= 37) list += "android.permission.ACCESS_LOCAL_NETWORK"
        return list
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissions(withMicrophone: Boolean = AppState.mode.value == CaptureMode.STANDARD) {
        val missing = needed(withMicrophone).filterNot { granted(it) }
        if (missing.isNotEmpty()) {
            AppState.log("Asking for permissions: ${missing.joinToString()}")
            asking = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun refreshPermissions() {
        val networkOk = Build.VERSION.SDK_INT < 37 || granted("android.permission.ACCESS_LOCAL_NETWORK")
        // Not while Android's own question is still on the screen: nobody has said no yet.
        if (!networkOk && !asking) {
            AppState.message.value = getString(R.string.msg_need_network)
        }
    }

    /**
     * Starts pairing: a service with the code notification and port search,
     * then "Wireless debugging". This does not work without notifications,
     * because the code is entered there.
     */
    private fun startPairing() {
        if (!notificationsAllowed()) {
            AppState.adbMessage.value = getString(R.string.pair_need_notifications)
            pairingAfterPermission = true
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            return
        }
        PairingService.start(this)
        openWirelessDebugging()
    }

    private fun notificationsAllowed() =
        Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)

    /**
     * Opens the "Wireless debugging" page directly, where "Pair device with
     * pairing code" is listed. There is no public intent for this; the path
     * is the same as a long press on the Quick Settings tile (tested in the
     * emulator with Android 17). If the tile is missing, for example on
     * older versions or other manufacturers: Developer options.
     */
    private fun openWirelessDebugging() {
        val developerOptions = android.provider.Settings.Global.getInt(
            contentResolver, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0
        ) == 1
        if (!developerOptions) {
            AppState.adbMessage.value = getString(R.string.pair_unlock_dev)
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)) }
            return
        }
        val tile = ComponentName(SETTINGS, "$SETTINGS.development.qstile.AdbWirelessDebuggingDevelopmentTile")
        // Developer tiles stay disabled until added; all that matters is whether the tile exists.
        val hasTile = runCatching {
            packageManager.getServiceInfo(tile, PackageManager.MATCH_DISABLED_COMPONENTS)
        }.isSuccess
        if (hasTile) {
            val intent = Intent(TileService.ACTION_QS_TILE_PREFERENCES)
                .setClassName(SETTINGS, "$SETTINGS.qstile.QSTileLongPressGatewayActivity")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, tile)
            // Makers with settings of their own (OPPO, for one) have the tile but not this page.
            if (intent.resolveActivity(packageManager) != null && runCatching { startActivity(intent) }.isSuccess) {
                // On some devices the gateway accepts the intent and still
                // opens nothing. If the app is still in front afterwards: Developer options.
                window.decorView.postDelayed({
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        AppState.log("Wireless debugging did not open, opening Developer options")
                        openDeveloperOptions()
                    }
                }, OPEN_CHECK_MS)
                return
            }
            AppState.log("This phone has no direct way to Wireless debugging, opening Developer options")
        } else {
            AppState.log("No tile for Wireless debugging, opening Developer options")
        }
        openDeveloperOptions()
    }

    private fun openDeveloperOptions() {
        // This key makes Settings scroll straight to "Wireless
        // debugging" and highlight the entry.
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure {
                AppState.adbMessage.value = getString(R.string.pair_dev_locked)
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS))
                }
            }
    }

    companion object {
        /** The app is in front. */
        @Volatile
        var visible = false
            private set

        const val EXTRA_AUTOSTART = "de.tomkainz.sonoslive.extra.AUTOSTART"
        private const val SETTINGS = "com.android.settings"
        private const val OPEN_CHECK_MS = 1500L
    }
}
