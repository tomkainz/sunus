package de.tomkainz.sonoslive

import android.content.Context
import de.tomkainz.sonoslive.sound.Blend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

/**
 * Plays music that lies on the phone to the speakers, without recording anything: the
 * player reads the file itself, decodes it and feeds the sound into the stream where
 * otherwise the phone's captured sound goes. So it needs no pairing and no consent, and
 * everything behind the stream works as ever: every kind of speaker, several at once,
 * the equalizer, the volume keys.
 */
object Player {

    /** What is to be played, in this order. */
    val queue = MutableStateFlow<List<Track>>(emptyList())
    val index = MutableStateFlow(-1)
    val playing = MutableStateFlow(false)
    val positionMs = MutableStateFlow(0L)
    val shuffle = MutableStateFlow(false)

    /** The stream carries what the player plays. */
    val active = MutableStateFlow(false)

    /** How long one title is laid over the next, in ms. 0: one follows the other without a gap. */
    val fadeMs = MutableStateFlow(0)

    val current: Track? get() = queue.value.getOrNull(index.value)

    private lateinit var app: Context

    @Volatile
    private var server: LiveStreamServer? = null
    private var thread: Thread? = null

    /** Counts up whenever another title is to play: the loop that decodes notices and starts over. */
    @Volatile
    private var turn = 0

    @Volatile
    private var seekTo = -1L

    fun init(context: Context) {
        app = context.applicationContext
        fadeMs.value = prefs().getInt("playerFade", 0).coerceIn(0, FADE_CHOICES_MS.last())
        Levels.init(context)
    }

    private fun prefs() = app.getSharedPreferences("sonoslive", Context.MODE_PRIVATE)

    fun setFade(ms: Int) {
        fadeMs.value = ms.coerceIn(0, FADE_CHOICES_MS.last())
        prefs().edit().putInt("playerFade", fadeMs.value).apply()
        AppState.log("Player: titles ${if (ms > 0) "fade into each other over $ms ms" else "follow each other without a gap"}")
    }

    /** Plays [tracks] from the one at [at]; starts the stream if it does not carry the player yet. */
    fun play(context: Context, tracks: List<Track>, at: Int) {
        if (at !in tracks.indices) return
        if (!streamFor(context)) return
        queue.value = tracks
        index.value = at
        positionMs.value = 0
        seekTo = -1
        turn++
        through = false
        playing.value = true
        AppState.log("Player: title ${at + 1} of ${tracks.size}")
    }

    fun toggle(context: Context) {
        if (current == null) return
        if (!playing.value && !streamFor(context)) return
        playing.value = !playing.value
        AppState.log(if (playing.value) "Player: on" else "Player: paused")
    }

    /** Music from the phone in any order: for a scene, and for a party without wishes. False if there is none. */
    fun playAny(context: Context): Boolean {
        var all = MusicLibrary.tracks.value
        if (all.isEmpty()) all = MusicLibrary.load(context)
        if (all.isEmpty()) {
            AppState.message.value = AppState.text(if (MusicLibrary.isAllowed(context)) R.string.music_none else R.string.music_access_title)
            return false
        }
        shuffle.value = true
        play(context, all, all.indices.random())
        return true
    }

    /** Goes on where it was, after the stream had to start anew. */
    fun resume(context: Context) {
        if (current != null && streamFor(context)) playing.value = true
    }

    fun next() = step(1)

    /** Back to the start of the title, or to the one before if it has only just begun. */
    fun previous() {
        if (positionMs.value > RESTART_AFTER_MS || index.value <= 0) seek(0) else step(-1)
    }

    fun seek(ms: Long) {
        val track = current ?: return
        seekTo = ms.coerceIn(0, (track.durationMs - 500).coerceAtLeast(0))
        positionMs.value = seekTo
        AppState.log("Player: to ${seekTo / 1000} s of ${track.durationMs / 1000} s")
    }

    /** The list is through and nothing follows: a wish may start it again. */
    @Volatile
    private var through = false

    /** Opens a party: what plays goes on; otherwise any music, or silence until the first wish. */
    fun openParty(context: Context) {
        if (active.value && playing.value && current != null) return
        if (Jukebox.fill.value) {
            playAny(context)
            return
        }
        queue.value = emptyList()
        index.value = -1
        positionMs.value = 0
        through = true
        if (streamFor(context)) playing.value = true
    }

    /** Somebody wished for a title. It starts at once only if nothing plays and the host has not paused. */
    fun wishArrived() {
        if (active.value && through) step(1)
    }

    private fun go(track: Track) {
        // After the one that plays, so that "previous" leads back to it.
        val at = (index.value + 1).coerceIn(0, queue.value.size)
        queue.value = queue.value.toMutableList().also { it.add(at, track) }
        index.value = at
        positionMs.value = 0
        seekTo = -1
        turn++
        through = false
        playing.value = true
    }

    @Synchronized
    private fun step(by: Int) {
        if (by > 0) Jukebox.next()?.let {
            AppState.log("Player: a wish")
            return go(it)
        }
        val size = queue.value.size
        // A party goes on when the list is through, with any other music of the phone.
        if (by > 0 && Jukebox.on.value && Jukebox.fill.value && index.value + by >= size && !shuffle.value) {
            MusicLibrary.tracks.value.filter { it.id != current?.id }.randomOrNull()?.let { return go(it) }
        }
        if (size == 0) return
        val to = if (shuffle.value && size > 1 && by > 0) {
            // Any other than the one that plays.
            (index.value + 1 + (Math.random() * (size - 1)).toInt()) % size
        } else index.value + by
        if (to !in 0 until size) {
            // Past the last one: the list is through.
            AppState.log("Player: the list is through (step $by from ${index.value + 1} of $size)")
            // At a party it only waits for the next wish.
            through = true
            if (!Jukebox.on.value) playing.value = false
            positionMs.value = 0
            seekTo = 0
            if (Jukebox.on.value) {
                index.value = -1
                queue.value = emptyList()
                turn++
            }
            return
        }
        index.value = to
        positionMs.value = 0
        seekTo = -1
        turn++
        AppState.log("Player: on to title ${to + 1} of $size")
    }

    /** True if the stream carries the player, or has just been asked to. */
    private fun streamFor(context: Context): Boolean {
        if (active.value) return true
        if (AppState.selected.value == null) {
            AppState.message.value = AppState.text(R.string.msg_pick_speaker)
            return false
        }
        LiveService.startPlayer(context)
        return true
    }

    // ---- For the service ---------------------------------------------------

    /** From now on the player's sound goes into [srv]. */
    fun attach(srv: LiveStreamServer) {
        detach(keepPlaying = true)
        server = srv
        active.value = true
        thread = Thread({ run(srv) }, "player").apply {
            isDaemon = true
            start()
        }
    }

    fun detach(keepPlaying: Boolean = false) {
        val old = thread
        server = null
        thread = null
        active.value = false
        if (!keepPlaying) playing.value = false
        old?.interrupt()
        runCatching { old?.join(1500) }
    }

    // ---- The loop that decodes --------------------------------------------

    /** Keeps what is fed into the stream at the pace of a clock: the stream is live, it takes no more than a second per second. */
    private class Pace {
        private var due = System.nanoTime()

        fun after(frames: Int) {
            due += frames * 1_000_000_000L / LiveStreamServer.RATE
            val now = System.nanoTime()
            // Fell far behind (the phone slept, the file was slow): do not race to catch up.
            if (now - due > 300_000_000L) due = now
            val ahead = (due - now) / 1_000_000L
            if (ahead > 2) Thread.sleep(ahead)
        }
    }

    private fun run(srv: LiveStreamServer) {
        val pace = Pace()
        val silence = ByteArray(SLICE_BYTES)
        var failures = 0
        var idleSince = System.nanoTime()
        try {
            while (server === srv) {
                val track = current
                if (track == null || !playing.value) {
                    srv.offer(silence)
                    pace.after(SLICE_FRAMES)
                    if (System.nanoTime() - idleSince > if (Jukebox.on.value) PARTY_IDLE_STOP_NANOS else IDLE_STOP_NANOS) {
                        AppState.log("Player: nothing played for a while, stopping the stream")
                        LiveService.stop(app)
                        return
                    }
                    continue
                }
                loopTurn = turn
                val ended = try {
                    playOn(srv, track, pace, silence).also { if (it) failures = 0 }
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    val failed = current ?: track
                    AppState.log("Player: cannot play ${failed.title}: ${e.javaClass.simpleName}: ${e.message}")
                    AppState.message.value = AppState.text(R.string.player_cannot_play, failed.title)
                    failures++
                    true
                }
                idleSince = System.nanoTime()
                if (server !== srv) break
                // Every title in the list failed: stop, do not go round for ever.
                if (failures >= queue.value.size.coerceAtLeast(1)) {
                    playing.value = false
                    failures = 0
                } else if (ended && turn == loopTurn) step(1)
            }
        } catch (_: InterruptedException) {
            // Detached.
        }
    }

    /** The turn the loop is playing: it moves on by itself when one title runs into the next. */
    @Volatile
    private var loopTurn = 0

    /** Is there a title after this one? Then the change to it can begin before this one is through. */
    private fun hasNext(): Boolean {
        if (Jukebox.on.value && Jukebox.wishes.value.isNotEmpty()) return true
        val size = queue.value.size
        if (Jukebox.on.value && Jukebox.fill.value && !shuffle.value && index.value + 1 >= size) {
            return MusicLibrary.tracks.value.any { it.id != current?.id }
        }
        return if (shuffle.value) size > 1 else index.value + 1 < size
    }

    /**
     * Plays [first] and the titles after it, each running into the next: without a gap, or
     * with the two laid over each other for as long as [fadeMs] says. True if the last of
     * them played to its end; false if it was left early because another title was chosen
     * or the player was detached.
     */
    private fun playOn(srv: LiveStreamServer, first: Track, pace: Pace, silence: ByteArray): Boolean {
        var deck = Deck(app, first)
        // The title that comes, while the one that goes still plays: first being opened, then ready.
        var opening: Opening? = null
        var next: Deck? = null
        var tried = false
        var fadeFrames = 0L
        var faded = 0L
        var fading = false
        val slice = ByteArray(SLICE_BYTES)
        val other = ByteArray(SLICE_BYTES)
        var shown = -1L
        val alive = { server === srv && turn == loopTurn && seekTo < 0 }
        AppState.log("Player: ${first.title}: ${deck.describe}")
        Levels.want(first)
        levelAhead()
        try {
            while (true) {
                if (server !== srv || turn != loopTurn) return false
                val wanted = minOf(fadeMs.value.toLong(), deck.track.durationMs / 4)
                // The title that comes is open: from now on it can take over.
                opening?.takeIf { it.done }?.let { opened ->
                    opening = null
                    val ready = opened.take()
                    if (ready == null) {
                        // A title that cannot be opened is skipped when this one is through; this one plays to its end.
                        val e = opened.failure
                        AppState.log("Player: cannot play ${opened.track.title}: ${e?.javaClass?.simpleName}: ${e?.message}")
                        AppState.message.value = AppState.text(R.string.player_cannot_play, opened.track.title)
                    } else {
                        next = ready
                        // No longer than what is left of the title that goes: it is not to be cut short.
                        val left = (deck.track.durationMs - deck.positionMs).coerceAtLeast(0)
                        val fade = minOf(wanted, opened.track.durationMs / 4, left).let { if (it < SHORTEST_FADE_MS) 0 else it }
                        fadeFrames = fade * LiveStreamServer.RATE / 1000
                        faded = 0
                        fading = false
                        AppState.log(
                            "Player: ${opened.track.title}: ${ready.describe}, opened in ${opened.tookMs} ms, " +
                                if (fade > 0) "fading in over $fade ms" else "follows without a gap"
                        )
                    }
                }
                val to = seekTo
                if (to >= 0 && opening != null) {
                    // The title on show is still being opened: the place in it is looked up as soon as it is there.
                    srv.offer(silence)
                    pace.after(SLICE_FRAMES)
                    continue
                }
                if (to >= 0) {
                    seekTo = -1
                    // In the middle of a change the title that comes is the one on show, so it is the one moved in.
                    next?.let {
                        deck.release()
                        deck = it
                        next = null
                        tried = false
                        fading = false
                    }
                    deck.seek(to)
                }
                if (!playing.value) {
                    srv.offer(silence)
                    pace.after(SLICE_FRAMES)
                    continue
                }
                // Close to the end: bring in the next title, so that it is ready when this one is through.
                // It is opened on the side: finding its decoder must not hold up the sound that still plays.
                if (next == null && opening == null && !tried &&
                    deck.track.durationMs - deck.positionMs <= maxOf(wanted, LEAD_MS) + OPEN_MS && hasNext()
                ) {
                    tried = true
                    val before = loopTurn
                    step(1)
                    val upcoming = current
                    if (turn == before + 1 && upcoming != null && playing.value) {
                        loopTurn = turn
                        Levels.want(upcoming)
                        levelAhead()
                        opening = Opening(upcoming)
                    }
                }
                val coming = next
                var bytes = deck.fill(slice, 0, SLICE_BYTES, alive)
                if (bytes < SLICE_BYTES && !deck.ended) continue
                var send = slice
                if (coming != null && fadeFrames > 0 && !fading &&
                    deck.track.durationMs - deck.positionMs <= fadeFrames * 1000 / LiveStreamServer.RATE
                ) fading = true
                if (coming != null && fading) {
                    // Both play: one steps back as the other comes forward.
                    slice.fill(0, bytes, SLICE_BYTES)
                    val got = coming.fill(other, 0, SLICE_BYTES, alive)
                    if (got < SLICE_BYTES && !coming.ended) continue
                    other.fill(0, got, SLICE_BYTES)
                    val (out0, in0) = Blend.gains(faded.toFloat() / fadeFrames)
                    val (out1, in1) = Blend.gains((faded + SLICE_FRAMES).toFloat() / fadeFrames)
                    send = ByteArray(SLICE_BYTES)
                    Blend.mix(slice, out0, out1, other, in0, in1, send, SLICE_FRAMES)
                    faded += SLICE_FRAMES
                    bytes = SLICE_BYTES
                    if (faded >= fadeFrames || deck.ended) {
                        deck.release()
                        deck = coming
                        next = null
                        tried = false
                        fading = false
                    }
                } else if (bytes < SLICE_BYTES) {
                    // This title is through. The next one goes on in the same breath, if it is ready.
                    if (coming == null) {
                        if (bytes > 0) {
                            srv.offer(slice.copyOf(bytes))
                            pace.after(bytes / 4)
                        }
                        if (opening == null) return true
                        // Still being opened (slow storage): a moment of quiet rather than leaving the title out.
                        if (bytes == 0) {
                            srv.offer(silence)
                            pace.after(SLICE_FRAMES)
                        }
                        continue
                    }
                    val got = coming.fill(slice, bytes, SLICE_BYTES - bytes, alive)
                    if (bytes + got < SLICE_BYTES && !coming.ended) continue
                    bytes += got
                    deck.release()
                    deck = coming
                    next = null
                    tried = false
                    fading = false
                }
                if (bytes > 0) {
                    srv.offer(if (send === slice) slice.copyOf(bytes) else send)
                    pace.after(bytes / 4)
                }
                val at = (next ?: deck).positionMs
                if (seekTo < 0 && abs(at - shown) >= 250) {
                    shown = at
                    positionMs.value = at
                }
            }
        } finally {
            deck.release()
            next?.release()
            opening?.drop()
        }
    }

    /** The titles that come after this one are listened to ahead, so that each starts at its own loudness. */
    private fun levelAhead() {
        if (!Levels.enabled.value || shuffle.value) return
        val list = queue.value
        for (i in 1..LEVEL_AHEAD) list.getOrNull(index.value + i)?.let { Levels.want(it) }
    }

    /**
     * Opens a title away from the loop that feeds the stream: finding its decoder takes a
     * fifth of a second and more, and the sound of the title before must not stop for that.
     */
    private class Opening(val track: Track) {
        private var deck: Deck? = null
        private var dropped = false
        private val began = System.nanoTime()

        @Volatile var failure: Exception? = null
            private set
        @Volatile var tookMs = 0L
            private set
        @Volatile var done = false
            private set

        init {
            Thread({
                var opened: Deck? = null
                var failed: Exception? = null
                try {
                    opened = Deck(app, track)
                    opened.prime()
                } catch (e: Exception) {
                    runCatching { opened?.release() }
                    opened = null
                    failed = e
                }
                synchronized(this) {
                    if (dropped) opened?.release() else deck = opened
                    failure = failed
                    tookMs = (System.nanoTime() - began) / 1_000_000
                    done = true
                }
            }, "player-open").start()
        }

        /** The opened title, to be released by whoever takes it; null if it could not be opened ([failure]). Only once [done]. */
        @Synchronized
        fun take(): Deck? = deck.also { deck = null }

        /** Nobody waits for it any more. */
        @Synchronized
        fun drop() {
            dropped = true
            deck?.release()
            deck = null
        }
    }

    /** As the recording delivers them: 1024 frames, a good 21 ms. */
    private const val SLICE_FRAMES = 1024
    private const val SLICE_BYTES = SLICE_FRAMES * 4

    /** How long before the end of a title the next one is opened, so that it follows without a gap. */
    private const val LEAD_MS = 600L

    /** How much earlier than that the opening begins: it happens on the side and takes its time. */
    private const val OPEN_MS = 900L

    /** Below this laying two titles over each other is not worth it: they simply follow each other. */
    private const val SHORTEST_FADE_MS = 100L

    /** How many titles ahead [Levels] listens. */
    private const val LEVEL_AHEAD = 3

    /** The choices for [fadeMs]: without a gap, or laid over each other for so long. */
    val FADE_CHOICES_MS = listOf(0, 3000, 6000, 10000)
    private const val RESTART_AFTER_MS = 3_000L
    private const val IDLE_STOP_NANOS = 10 * 60 * 1_000_000_000L
    private const val PARTY_IDLE_STOP_NANOS = 60 * 60 * 1_000_000_000L
}
