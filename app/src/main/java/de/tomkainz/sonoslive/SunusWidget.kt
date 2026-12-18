package de.tomkainz.sonoslive

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The widget for the home screen: what plays and where, the stream on and off, volume,
 * play, next, and the scenes. Small it is one line; with more room come the controls and
 * then the scenes. Starting something goes through [ActionActivity], because a start may
 * have to ask; the rest is done right here.
 */
class SunusWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (AppState.volume.value == null) AppState.refreshVolume()
        ids.forEach { show(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) =
        show(context, manager, id)

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_LOUDER -> step(STEP)
            ACTION_QUIETER -> step(-STEP)
            ACTION_PLAY -> if (Player.active.value) Player.toggle(context) else mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            ACTION_NEXT -> if (Player.active.value) Player.next() else mediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            else -> super.onReceive(context, intent)
        }
    }

    /** The app may only just have been woken for this tap: then the speaker is asked first how loud it is. */
    private fun step(by: Int) {
        val pending = goAsync()
        AppState.scope.launch {
            try {
                if (GroupVolume.now().any { it.volume == null }) {
                    AppState.refreshVolume()
                    AppState.refreshExtraVolumes()
                    // All of them, or the balance between the rooms would shift. One that does not answer is left out.
                    withTimeoutOrNull(5_000) { GroupVolume.members.first { all -> all.isNotEmpty() && all.all { it.volume != null } } }
                }
                GroupVolume.step(by)
                // The command goes out a moment later; until then the app must not be put to sleep again.
                delay(900)
            } finally {
                pending.finish()
            }
        }
    }

    private fun mediaKey(context: Context, code: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** How much of the widget fits. */
    private enum class Room { LINE, CONTROLS, ALL }

    companion object {
        private const val ACTION_LOUDER = "de.tomkainz.sonoslive.widget.LOUDER"
        private const val ACTION_QUIETER = "de.tomkainz.sonoslive.widget.QUIETER"
        private const val ACTION_PLAY = "de.tomkainz.sonoslive.widget.PLAY"
        private const val ACTION_NEXT = "de.tomkainz.sonoslive.widget.NEXT"
        private const val STEP = 4
        private const val COVER_PX = 160
        private val SCENES = intArrayOf(R.id.widget_scene_1, R.id.widget_scene_2, R.id.widget_scene_3, R.id.widget_scene_4)

        private fun ids(context: Context): IntArray = runCatching {
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, SunusWidget::class.java))
        }.getOrNull() ?: IntArray(0)

        fun present(context: Context) = ids(context).isNotEmpty()

        /** Keeps every widget on the home screen in step with the app, as long as the app lives. */
        @OptIn(FlowPreview::class)
        fun follow(context: Context) {
            val app = context.applicationContext
            AppState.scope.launch {
                combine(
                    combine(AppState.running, AppState.selected, AppState.extras, GroupVolume.members) { a, b, c, d -> listOf(a, b, c, d) },
                    combine(Player.active, Player.index, Player.playing, Player.queue) { a, b, c, d -> listOf(a, b, c, d) },
                    combine(NowPlaying.info, NowPlaying.musicActive, Scenes.all, AppState.source) { a, b, c, d -> listOf(a, b, c, d) }
                ) { a, b, c -> listOf(a, b, c) }.debounce(200).collect { update(app) }
            }
        }

        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            ids(context).forEach { show(context, manager, it) }
        }

        fun canBeOffered(context: Context) = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

        /** Asks the home screen to put the widget there. */
        fun offer(context: Context) {
            val done = runCatching {
                AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, SunusWidget::class.java), null, null)
            }.getOrDefault(false)
            AppState.log("Widget: offered, $done")
        }

        private fun show(context: Context, manager: AppWidgetManager, id: Int) {
            runCatching {
                val views = if (Build.VERSION.SDK_INT >= 31) {
                    // The home screen picks what fits, also while the widget is being resized.
                    RemoteViews(
                        mapOf(
                            SizeF(150f, 50f) to build(context, Room.LINE),
                            SizeF(240f, 124f) to build(context, Room.CONTROLS),
                            SizeF(240f, 182f) to build(context, Room.ALL)
                        )
                    )
                } else {
                    val height = manager.getAppWidgetOptions(id)?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
                    build(context, if (height >= 182) Room.ALL else if (height >= 124) Room.CONTROLS else Room.LINE)
                }
                manager.updateAppWidget(id, views)
            }.onFailure { AppState.log("Widget: ${it.javaClass.simpleName}: ${it.message}") }
        }

        private fun build(context: Context, room: Room): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget)
            val running = AppState.running.value
            val track = Player.current.takeIf { Player.active.value }
            val info = NowPlaying.info.value?.takeIf { it.title.isNotBlank() && (running || it.playing) }
            val names = listOfNotNull(AppState.selected.value?.room) + AppState.extras.value.map { it.room }
            val where = names.take(2).joinToString(" + ").ifEmpty { AppState.text(R.string.status_no_speaker) } +
                if (names.size > 2) " +${names.size - 2}" else ""
            val title = track?.title ?: info?.title
            views.setTextViewText(R.id.widget_title, title ?: where)
            views.setTextViewText(
                R.id.widget_sub,
                when {
                    title != null -> listOf(track?.artist ?: info?.artist.orEmpty(), where).filter { it.isNotBlank() }.joinToString(" · ")
                    running -> AppState.text(R.string.status_connected)
                    else -> AppState.text(R.string.status_ready)
                }
            )
            val cover = track?.let { MusicLibrary.cover(context, it) } ?: info?.art?.takeIf { track == null }
            if (cover != null) views.setImageViewBitmap(R.id.widget_cover, small(cover))
            else views.setImageViewResource(R.id.widget_cover, R.drawable.widget_note)

            views.setImageViewResource(R.id.widget_power, if (running) R.drawable.widget_stop else R.drawable.widget_start)
            views.setContentDescription(R.id.widget_power, AppState.text(if (running) R.string.power_stop else R.string.power_start))
            views.setOnClickPendingIntent(R.id.widget_power, ActionActivity.toggle(context))
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context))

            views.setViewVisibility(R.id.widget_controls, if (room == Room.LINE) View.GONE else View.VISIBLE)
            if (room != Room.LINE) {
                val playing = if (track != null) Player.playing.value else info?.playing ?: NowPlaying.musicActive.value
                views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.widget_pause else R.drawable.widget_play)
                views.setContentDescription(R.id.widget_play, AppState.text(if (playing) R.string.now_pause else R.string.now_play))
                views.setTextViewText(R.id.widget_volume, GroupVolume.level(GroupVolume.now().mapNotNull { it.volume })?.toString() ?: "–")
                views.setOnClickPendingIntent(R.id.widget_play, broadcast(context, ACTION_PLAY))
                views.setOnClickPendingIntent(R.id.widget_next, broadcast(context, ACTION_NEXT))
                views.setOnClickPendingIntent(R.id.widget_quieter, broadcast(context, ACTION_QUIETER))
                views.setOnClickPendingIntent(R.id.widget_louder, broadcast(context, ACTION_LOUDER))
            }

            val scenes = Scenes.all.value.take(SCENES.size)
            val withScenes = room == Room.ALL
            views.setViewVisibility(R.id.widget_scenes, if (withScenes && scenes.isNotEmpty()) View.VISIBLE else View.GONE)
            // Without a scene the row says what could be there, and leads to it.
            views.setViewVisibility(R.id.widget_no_scenes, if (withScenes && scenes.isEmpty()) View.VISIBLE else View.GONE)
            SCENES.forEachIndexed { i, view ->
                val scene = scenes.getOrNull(i)
                views.setViewVisibility(view, if (scene != null) View.VISIBLE else View.GONE)
                if (scene == null) return@forEachIndexed
                views.setTextViewText(view, scene.name)
                views.setOnClickPendingIntent(view, ActionActivity.scene(context, scene.id))
            }
            return views
        }

        /** Every picture travels to the home screen with each update: no larger than it is shown. */
        private fun small(picture: Bitmap): Bitmap {
            if (picture.width <= COVER_PX && picture.height <= COVER_PX) return picture
            val side = minOf(picture.width, picture.height)
            val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
            return Bitmap.createScaledBitmap(square, COVER_PX, COVER_PX, true)
        }

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 10, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE
        )

        private fun broadcast(context: Context, action: String) = PendingIntent.getBroadcast(
            context, 11, Intent(context, SunusWidget::class.java).setAction(action).setData(Uri.parse("sunus:$action")), PendingIntent.FLAG_IMMUTABLE
        )
    }
}
