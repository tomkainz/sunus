package de.tomkainz.sonoslive

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Nothing to see: what the widget starts. An activity, because only something in front may
 * start the stream on every version of Android and open another app. Not reachable from
 * outside; what other apps may do is in [AutomationActivity].
 */
class ActionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The home screen stays usable while a scene is on its way.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        // Turned or brought back: what was asked for is done already.
        if (savedInstanceState != null) return finish()
        val scene = intent?.getStringExtra(EXTRA_SCENE)?.let { id -> Scenes.all.value.firstOrNull { it.id == id } }
        when {
            intent?.action == ACTION_TOGGLE -> {
                AppState.log("Widget: ${if (AppState.running.value) "stop" else "start"}")
                if (AppState.running.value) LiveService.stop(this) else startPhone()
                finish()
            }
            scene != null -> {
                Toast.makeText(this, scene.name, Toast.LENGTH_SHORT).show()
                Scenes.apply(this, scene, startPhone = { runOnUiThread { startPhone() } }, open = { pkg -> runOnUiThread { Shortcuts.open(this, pkg) } })
                AppState.scope.launch {
                    withTimeoutOrNull(STAY_MS) { Scenes.running.first { it == null } }
                    runOnUiThread { finish() }
                }
            }
            else -> finish()
        }
    }

    /** Starts at once where nothing has to be asked; otherwise the app opens and asks. */
    private fun startPhone() {
        if (AppState.selected.value != null && AppState.mode.value == CaptureMode.ALL_APPS && AppState.adbPaired.value) {
            LiveService.startAllApps(this)
        } else {
            LiveTile.startRequested = true
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    companion object {
        private const val ACTION_TOGGLE = "de.tomkainz.sonoslive.TOGGLE"
        private const val ACTION_SCENE = "de.tomkainz.sonoslive.SCENE"
        private const val EXTRA_SCENE = "scene"
        private const val STAY_MS = 45_000L

        private fun intent(context: Context, action: String) = Intent(context, ActionActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        fun toggle(context: Context): PendingIntent =
            PendingIntent.getActivity(context, 20, intent(context, ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE)

        fun sceneIntent(context: Context, id: String): Intent =
            // The data tells one scene's intent from the next one's; extras alone do not.
            intent(context, ACTION_SCENE).setData(Uri.parse("sunus:scene/$id")).putExtra(EXTRA_SCENE, id)

        fun scene(context: Context, id: String): PendingIntent =
            PendingIntent.getActivity(context, 21, sceneIntent(context, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
