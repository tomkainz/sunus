package de.tomkainz.sonoslive

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import de.tomkainz.sonoslive.sound.Overlay
import de.tomkainz.sonoslive.sound.Wav
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Text read aloud by the phone's own speech output, into a file instead of the phone's
 * speaker, so that it can go out as an announcement. Nothing leaves the phone for it,
 * unless the speech output the user has installed works that way.
 */
internal object Speech {

    const val MOST_LETTERS = 300

    /** [text] as sound at the stream's rate, one channel. Null if the phone has no speech output or it failed. */
    suspend fun render(context: Context, text: String): ShortArray? {
        val file = File(context.cacheDir, "say.wav")
        file.delete()
        val written = withTimeoutOrNull(30_000) { speak(context, text.take(MOST_LETTERS), file) } ?: false
        if (!written) return null
        val sound = runCatching { Wav.read(file.readBytes()) }.getOrNull()
        file.delete()
        if (sound == null) {
            AppState.log("Speech: the file is not a sound file that can be read")
            return null
        }
        AppState.log("Speech: ${sound.samples.size * 1000L / sound.rate} ms at ${sound.rate} Hz")
        return Wav.resample(sound, Overlay.RATE)
    }

    private suspend fun speak(context: Context, text: String, file: File): Boolean = suspendCancellableCoroutine { waiting ->
        var engine: TextToSpeech? = null
        fun done(ok: Boolean) {
            runCatching { engine?.shutdown() }
            if (waiting.isActive) waiting.resume(ok)
        }
        engine = TextToSpeech(context.applicationContext) { status ->
            val ready = engine
            if (status != TextToSpeech.SUCCESS || ready == null) {
                AppState.log("Speech: no speech output on this phone (status $status)")
                return@TextToSpeech done(false)
            }
            ready.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = done(true)

                @Deprecated("Android calls it on older versions")
                override fun onError(id: String?) = done(false)

                override fun onError(id: String?, code: Int) {
                    AppState.log("Speech: failed with $code")
                    done(false)
                }
            })
            // In the phone's language, if the speech output knows it; otherwise in the one it is set to.
            val known = ready.isLanguageAvailable(Locale.getDefault())
            if (known >= TextToSpeech.LANG_AVAILABLE) ready.language = Locale.getDefault()
            if (ready.synthesizeToFile(text, Bundle(), file, "say") != TextToSpeech.SUCCESS) done(false)
        }
        waiting.invokeOnCancellation { runCatching { engine?.shutdown() } }
    }
}
