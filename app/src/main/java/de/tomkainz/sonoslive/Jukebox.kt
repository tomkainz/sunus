package de.tomkainz.sonoslive

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The party jukebox: guests in the same Wi-Fi open a page in their browser, look through
 * the music on this phone and wish for titles, which the player plays next.
 *
 * Off until the host starts a party, and over with it. The page has a server of its own,
 * apart from the stream's: guests get at titles and covers, never at the stream, the files
 * or a setting. The address holds a secret that is new for every party, so only who has seen
 * the code can use it.
 */
object Jukebox {

    /** A wish with its title, for the screen. */
    class Shown(val wish: Wish, val track: Track)

    val on = MutableStateFlow(false)
    val wishes = MutableStateFlow<List<Shown>>(emptyList())
    val address = MutableStateFlow<String?>(null)

    /** How many phones have opened the page. */
    val guests = MutableStateFlow(0)

    /** How many wishes of one guest may wait at a time; 0 for any number. */
    val limit = MutableStateFlow(3)

    /** Without wishes the player goes on with any music of the phone. */
    val fill = MutableStateFlow(true)

    val LIMITS = listOf(1, 3, 5, 0)

    private val list = WishList()
    private var server: JukeboxServer? = null
    private val seen = ConcurrentHashMap.newKeySet<String>()
    private lateinit var app: Context

    fun init(context: Context) {
        app = context.applicationContext
        limit.value = prefs().getInt("partyLimit", 3).takeIf { it in LIMITS } ?: 3
        fill.value = prefs().getBoolean("partyFill", true)
    }

    private fun prefs() = app.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

    fun setLimit(value: Int) {
        limit.value = value
        prefs().edit().putInt("partyLimit", value).apply()
    }

    fun setFill(value: Boolean) {
        fill.value = value
        prefs().edit().putBoolean("partyFill", value).apply()
    }

    /** Opens the party: the page for the guests, and the player to play what they wish for. */
    fun start(context: Context) {
        if (on.value) return
        if (AppState.selected.value == null) {
            AppState.message.value = AppState.text(R.string.msg_pick_speaker)
            return
        }
        AppState.scope.launch {
            val ip = Net.localIp(app, AppState.selected.value?.ip)
            if (ip == null) {
                AppState.message.value = AppState.text(R.string.party_err_wifi)
                return@launch
            }
            if (MusicLibrary.load(app).isEmpty()) {
                AppState.message.value = AppState.text(R.string.music_none)
                return@launch
            }
            val secret = secret()
            val fresh = JukeboxServer(secret, ::answer)
            val port = runCatching { fresh.start() }.onFailure { AppState.log("Party: no server: $it") }.getOrNull()
            if (port == null) {
                AppState.message.value = AppState.text(R.string.party_err_server)
                return@launch
            }
            list.clear()
            seen.clear()
            guests.value = 0
            server = fresh
            publish()
            address.value = "http://$ip:$port/$secret/"
            on.value = true
            AppState.log("Party: open on port $port, ${MusicLibrary.tracks.value.size} titles, ${limit.value} wishes a guest")
            Player.openParty(context.applicationContext)
        }
    }

    /** The stream ended or carries something else: nobody could hear a wish any more. */
    fun stop() {
        val old = server
        server = null
        old?.stop()
        if (on.value) AppState.log("Party: over, ${seen.size} guest(s)")
        on.value = false
        address.value = null
        list.clear()
        wishes.value = emptyList()
    }

    fun remove(id: Long) {
        list.remove(id)
        publish()
    }

    fun front(id: Long) {
        list.front(id)
        publish()
    }

    /** For the player: the title that is to play now. Null: no wishes. */
    fun next(): Track? {
        if (!on.value) return null
        while (true) {
            val wish = list.next() ?: return null
            publish()
            return track(wish.id) ?: continue
        }
    }

    private fun track(id: Long) = MusicLibrary.tracks.value.firstOrNull { it.id == id }

    private fun publish() {
        val tracks = MusicLibrary.tracks.value.associateBy { it.id }
        wishes.value = list.list.mapNotNull { wish -> tracks[wish.id]?.let { Shown(wish, it) } }
    }

    private fun secret(): String {
        val random = SecureRandom()
        // Without letters and digits that are taken for one another, should somebody type it.
        val signs = "abcdefghjkmnpqrstuvwxyz23456789"
        return String(CharArray(8) { signs[random.nextInt(signs.length)] })
    }

    // ---- What the page asks --------------------------------------------------

    /** Answers the request for [path] (below the secret) from the phone at [guest]. Null: there is no such thing. */
    private fun answer(method: String, path: String, query: Map<String, String>, guest: String): JukeboxServer.Reply? {
        val id = query["id"]?.toLongOrNull()
        return when {
            method == "GET" && path == "" -> {
                if (seen.size < 500 && seen.add(guest)) {
                    guests.value = seen.size
                    AppState.log("Party: guest ${seen.size}")
                }
                val page = app.resources.openRawResource(R.raw.jukebox).use { it.readBytes() }
                JukeboxServer.Reply("text/html; charset=utf-8", page)
            }
            method == "GET" && path == "state" -> json(state(guest))
            method == "GET" && path == "search" -> {
                val all = MusicLibrary.tracks.value
                val found = MusicLibrary.search(all, query["q"].orEmpty().take(80))
                json(mapOf("total" to found.size, "titles" to found.take(RESULTS).map { shown(it) }))
            }
            method == "GET" && path == "cover" -> {
                val track = id?.let { track(it) } ?: return null
                val picture = MusicLibrary.cover(app, track) ?: return null
                val out = ByteArrayOutputStream()
                picture.compress(Bitmap.CompressFormat.JPEG, 80, out)
                JukeboxServer.Reply("image/jpeg", out.toByteArray(), cacheSeconds = 3600)
            }
            method == "POST" && path == "wish" -> {
                if (id == null || track(id) == null) return null
                val playing = Player.current?.id == id && Player.playing.value
                val answer = if (playing) WishList.Answer.ALREADY else list.add(id, guest, limit.value)
                if (answer == WishList.Answer.ADDED || answer == WishList.Answer.VOTED) {
                    publish()
                    Player.wishArrived()
                }
                json(mapOf("answer" to answer.name, "limit" to limit.value) + state(guest))
            }
            method == "POST" && path == "vote" -> {
                if (id == null) return null
                list.vote(id, guest)
                publish()
                json(state(guest))
            }
            else -> null
        }
    }

    private fun state(guest: String): Map<String, Any?> = mapOf(
        "now" to Player.current?.takeIf { Player.active.value && Player.playing.value }?.let {
            shown(it) + mapOf("at" to Player.positionMs.value / 1000)
        },
        "wishes" to wishes.value.map { s ->
            // Votes as a number, and whether one's own is among them: whose they are is nobody's business.
            shown(s.track) + mapOf("votes" to s.wish.votes.size, "mine" to (guest in s.wish.votes))
        }
    )

    private fun shown(t: Track): Map<String, Any?> =
        mapOf("id" to t.id.toString(), "title" to t.title, "artist" to t.artist, "seconds" to t.durationMs / 1000)

    private fun json(value: Any) = JukeboxServer.Reply("application/json; charset=utf-8", MiniJson.write(value).toByteArray())

    private const val RESULTS = 60
}
