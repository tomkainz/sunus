package de.tomkainz.sonoslive

import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * While the stream runs, the phone's volume keys set the speakers: the service holds a
 * media session that plays "elsewhere", and Android hands the keys to it instead of
 * changing the phone's own volume.
 *
 * Android gives the keys to the session that began to play last. The music app begins
 * after the stream, and again with every track it starts, so each time an app starts to
 * play, this session says once more that it plays.
 */
class VolumeKeys(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var watcher: Job? = null

    private val provider = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, AppState.volume.value ?: 0) {
        override fun onSetVolumeTo(volume: Int) = AppState.setVolume(volume)

        override fun onAdjustVolume(direction: Int) {
            // 0 is the key let go.
            if (direction != 0) AppState.stepVolume(direction.coerceIn(-1, 1) * STEP)
        }
    }

    private val players = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            handler.removeCallbacks(claim)
            handler.postDelayed(claim, CLAIM_AFTER_MS)
        }
    }

    private val claim = Runnable { session?.let { playing(it, false); playing(it, true) } }

    fun start() {
        if (session != null) return
        val created = MediaSession(context, "Sunus")
        // Play and pause belong to the music app, so the callback does nothing. It has to be
        // there all the same: without one the session drops what the volume keys send.
        created.setCallback(object : MediaSession.Callback() {}, handler)
        created.setPlaybackToRemote(provider)
        playing(created, true)
        created.isActive = true
        session = created
        watcher = AppState.scope.launch { AppState.volume.collect { v -> v?.let { provider.currentVolume = it } } }
        context.getSystemService(AudioManager::class.java).registerAudioPlaybackCallback(players, handler)
        AppState.log("Volume keys set the speaker")
    }

    fun stop() {
        val old = session ?: return
        session = null
        handler.removeCallbacks(claim)
        runCatching { context.getSystemService(AudioManager::class.java).unregisterAudioPlaybackCallback(players) }
        watcher?.cancel()
        watcher = null
        old.isActive = false
        old.release()
    }

    private fun playing(session: MediaSession, on: Boolean) {
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(if (on) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build()
        )
    }

    companion object {
        /** Per press of a key, of 100. */
        const val STEP = 2
        private const val CLAIM_AFTER_MS = 400L
    }
}
