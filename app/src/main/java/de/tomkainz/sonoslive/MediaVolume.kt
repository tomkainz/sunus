package de.tomkainz.sonoslive

import android.content.Context
import android.media.AudioManager
import kotlin.math.roundToInt

/**
 * The phone's media volume as far as it concerns "All apps". Android applies it before the sound
 * is captured, so a low one makes the stream quiet and 0 makes it silent. It keeps one for every
 * output, though: while nothing is captured, what can be read is the volume of the phone's own
 * speaker, which has nothing to do with the stream. In the phone logs that one was at 50 to 70
 * of 160 before a start and the one that counts at 120 to 160 during it. So this only means
 * something while "All apps" is running.
 */
object MediaVolume {

    /** Whether the volume that can be read now is the one the stream goes through. */
    fun counts() = AppState.running.value && AppState.source.value == CaptureMode.ALL_APPS && AppState.audioFlowing.value

    /** Of 100. */
    fun percent(context: Context): Int = audio(context).let { percent(it.getStreamVolume(AudioManager.STREAM_MUSIC), it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) }

    fun percent(volume: Int, max: Int): Int = if (max <= 0) 100 else (volume * 100f / max).roundToInt()

    /**
     * Under half it is quieter than anyone would want: Android's steps are far from even. Not 0: a
     * Pixel said 0 all through a stream that was heard, so 0 only means something together with silence.
     */
    fun low(percent: Int) = percent in 1..49

    /** Full, so that the stream is as loud as the music itself; how loud it plays is up to the speaker. */
    fun full(context: Context) {
        val audio = audio(context)
        val before = percent(context)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0) }
        AppState.log("All apps: media volume of the capture from $before to ${percent(context)} %")
    }

    private fun audio(context: Context) = context.getSystemService(AudioManager::class.java)
}
