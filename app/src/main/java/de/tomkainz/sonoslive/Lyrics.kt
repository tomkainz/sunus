package de.tomkainz.sonoslive

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** The words of a title. [lines] is empty if they are known without their times; then [plain] has them. */
data class LyricsText(val lines: List<Line>, val plain: String) {

    data class Line(val ms: Long, val text: String)

    val timed get() = lines.isNotEmpty()

    /** The line that is sung at [ms], or -1 before the first. */
    fun lineAt(ms: Long): Int {
        var low = 0
        var high = lines.size - 1
        var found = -1
        while (low <= high) {
            val middle = (low + high) / 2
            if (lines[middle].ms <= ms) {
                found = middle
                low = middle + 1
            } else high = middle - 1
        }
        return found
    }

    companion object {
        private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

        /**
         * Words in the LRC format: a time in square brackets, then the line. A line may carry
         * several times (a refrain); lines without a time, such as the title's name, are left out.
         */
        fun parseTimed(text: String): List<Line> {
            val out = ArrayList<Line>()
            for (row in text.lineSequence()) {
                val stamps = STAMP.findAll(row).toList()
                if (stamps.isEmpty()) continue
                // Only stamps at the start count; what follows them is the line.
                var end = 0
                val times = ArrayList<Long>()
                for (stamp in stamps) {
                    if (row.substring(end, stamp.range.first).isNotBlank()) break
                    val (minutes, seconds, fraction) = stamp.destructured
                    val part = when (fraction.length) {
                        0 -> 0L
                        1 -> fraction.toLong() * 100
                        2 -> fraction.toLong() * 10
                        else -> fraction.toLong()
                    }
                    times += minutes.toLong() * 60_000 + seconds.toLong() * 1000 + part
                    end = stamp.range.last + 1
                }
                val words = row.substring(end).trim()
                for (time in times) out += Line(time, words)
            }
            return out.sortedBy { it.ms }
        }

        /** From the answer of lrclib.net. Null if it holds no words, as for an instrumental. */
        fun fromAnswer(json: String): LyricsText? {
            val map = runCatching { MiniJson.parse(json) as? Map<*, *> }.getOrNull() ?: return null
            val timed = (map["syncedLyrics"] as? String).orEmpty()
            val plain = (map["plainLyrics"] as? String).orEmpty()
            val lines = parseTimed(timed)
            if (lines.isEmpty() && plain.isBlank()) return null
            return LyricsText(lines, plain.ifBlank { lines.joinToString("\n") { it.text } })
        }
    }
}

/**
 * The words to what plays, from lrclib.net, a free collection kept by its users. Asking
 * tells that site the title and the artist, so it is asked only if the user has switched
 * this on. What was found once is kept on the phone.
 */
object Lyrics {

    sealed interface State {
        data object Off : State
        data object Loading : State
        data object None : State
        data class Found(val text: LyricsText) : State
    }

    val enabled = MutableStateFlow(false)
    val state = MutableStateFlow<State>(State.Off)

    private lateinit var app: Context

    /** What [state] is about. */
    @Volatile
    private var shown = ""

    /** For tests: where to ask instead of the site. */
    @Volatile
    internal var fetch: (String) -> String? = ::download

    fun init(context: Context) {
        app = context.applicationContext
        enabled.value = prefs().getBoolean("lyrics", false)
    }

    private fun prefs() = app.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

    fun setEnabled(on: Boolean) {
        enabled.value = on
        prefs().edit().putBoolean("lyrics", on).apply()
        if (!on) {
            shown = ""
            state.value = State.Off
        }
    }

    /** The words for this title are wanted. Asks only once for each title. */
    fun want(title: String, artist: String, album: String = "", durationMs: Long = 0) {
        if (!enabled.value) {
            state.value = State.Off
            return
        }
        val name = title.trim()
        if (name.isEmpty()) {
            shown = ""
            state.value = State.None
            return
        }
        val key = key(name, artist)
        if (key == shown) return
        shown = key
        state.value = State.Loading
        AppState.scope.launch {
            val found = runCatching { lookUp(key, name, artist.trim(), album.trim(), durationMs) }
                .onFailure { AppState.log("Lyrics: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()
            // Another title may have begun while this one was asked for.
            if (shown == key) state.value = found?.let { State.Found(it) } ?: State.None
        }
    }

    private fun lookUp(key: String, title: String, artist: String, album: String, durationMs: Long): LyricsText? {
        val file = File(File(app.cacheDir, "lyrics").apply { mkdirs() }, "$key.json")
        if (file.exists()) {
            val kept = file.readText()
            return if (kept.isEmpty()) null else LyricsText.fromAnswer(kept)
        }
        val answer = fetch(address(title, artist, album, durationMs))
            // The exact title is not known there: the nearest hit of a search.
            ?: fetch(searchAddress(title, artist))?.let(::firstOf)
        val text = answer?.let { LyricsText.fromAnswer(it) }
        AppState.log("Lyrics: ${if (text == null) "none" else if (text.timed) "${text.lines.size} timed lines" else "plain text"} for \"$title\"")
        // Nothing found is kept, too: no need to ask again every time the title plays.
        runCatching { file.writeText(if (text == null) "" else answer.orEmpty()) }
        return text
    }

    internal fun key(title: String, artist: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("${title.lowercase()}\n${artist.trim().lowercase()}".toByteArray())
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    internal fun address(title: String, artist: String, album: String, durationMs: Long): String {
        fun part(name: String, value: String) = "$name=${URLEncoder.encode(value, "UTF-8")}"
        val parts = mutableListOf(part("track_name", title), part("artist_name", artist))
        if (album.isNotBlank()) parts += part("album_name", album)
        if (durationMs > 0) parts += part("duration", ((durationMs + 500) / 1000).toString())
        return "$SITE/api/get?${parts.joinToString("&")}"
    }

    internal fun searchAddress(title: String, artist: String): String =
        "$SITE/api/search?track_name=${URLEncoder.encode(title, "UTF-8")}" +
            if (artist.isBlank()) "" else "&artist_name=${URLEncoder.encode(artist, "UTF-8")}"

    /** The first hit of a search that has words, as if it had been asked for by itself. */
    internal fun firstOf(json: String): String? {
        val hits = runCatching { MiniJson.parse(json) as? List<*> }.getOrNull() ?: return null
        val hit = hits.filterIsInstance<Map<*, *>>().firstOrNull {
            !(it["syncedLyrics"] as? String).isNullOrBlank() || !(it["plainLyrics"] as? String).isNullOrBlank()
        } ?: return null
        return MiniJson.write(hit)
    }

    /** Null: the site does not know it (404). Anything else that goes wrong is thrown. */
    private fun download(address: String): String? {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            // Android's own would name the phone's model and build.
            connection.setRequestProperty("User-Agent", "LyricsClient/1.0 (Android)")
            if (connection.responseCode == 404) return null
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    private const val SITE = "https://lrclib.net"
}
