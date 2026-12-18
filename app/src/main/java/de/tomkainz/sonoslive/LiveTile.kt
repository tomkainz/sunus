package de.tomkainz.sonoslive

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The tile in the quick settings: the stream on and off without opening the app. Off is
 * always possible from here. On is, too, when nothing has to be asked (All apps, paired);
 * otherwise the app opens and starts there.
 */
class LiveTile : TileService() {

    private var watching: Job? = null

    override fun onStartListening() {
        watching?.cancel()
        watching = AppState.scope.launch {
            combine(AppState.running, AppState.selected) { running, speaker -> running to speaker?.room }
                .collect { (running, room) -> show(running, room) }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
    }

    private fun show(running: Boolean, room: String?) {
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.subtitle = room ?: getString(R.string.status_no_speaker)
        tile.contentDescription = getString(if (running) R.string.power_stop else R.string.power_start)
        tile.updateTile()
    }

    override fun onClick() {
        when {
            AppState.running.value -> {
                AppState.log("Tile: stop")
                LiveService.stop(this)
            }
            AppState.selected.value != null && AppState.mode.value == CaptureMode.ALL_APPS && AppState.adbPaired.value -> {
                AppState.log("Tile: start")
                // Android may refuse a start from the background; then the app does it.
                runCatching { LiveService.startAllApps(this) }.onFailure {
                    AppState.log("Tile: start from here refused (${it.javaClass.simpleName}), opening the app")
                    openAndStart()
                }
            }
            else -> {
                AppState.log("Tile: opening the app to start")
                openAndStart()
            }
        }
    }

    private fun openAndStart() {
        startRequested = true
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /**
         * Set by the tile for the activity it opens. Within the app only: an extra on the
         * intent could come from any other app.
         */
        @Volatile
        var startRequested = false

        /** Android 13 can ask the user to add the tile; before that they add it by hand. */
        val canBeOffered = Build.VERSION.SDK_INT >= 33

        private fun component(context: Context) = ComponentName(context, LiveTile::class.java)

        fun offer(context: Context) {
            if (Build.VERSION.SDK_INT < 33) return
            context.getSystemService(StatusBarManager::class.java).requestAddTileService(
                component(context), context.getString(R.string.app_name),
                Icon.createWithResource(context, R.drawable.ic_stat_logo), context.mainExecutor
            ) { result -> AppState.log("Tile: asked to add it, result $result") }
        }

        /** Lets the tile show the new state the next time the quick settings open. */
        fun refresh(context: Context) {
            runCatching { requestListeningState(context, component(context)) }
        }
    }
}
