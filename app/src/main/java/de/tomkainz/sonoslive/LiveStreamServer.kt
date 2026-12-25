package de.tomkainz.sonoslive

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * How the stream's end is announced over HTTP. Speakers disagree on what an endless
 * stream may look like: some hang up without a length, others after reaching one.
 */
enum class StreamFraming { NONE, LENGTH, CHUNKED }

/** Gets the audio without going through HTTP. Must not block: it runs on the audio clock. */
interface AudioSink {
    /**
     * [firstFrame] counts the stream's frames since it began. Sinks that must agree on
     * which sample sounds when (several AirPlay speakers) go by it.
     */
    fun write(pcm: ByteArray, firstFrame: Long)
    fun stats(): String
}

/** How one speaker wants the endless stream announced. */
class StreamShape(val framing: StreamFraming, val contentLength: Long, val contentType: String, val dlna: Boolean)

/** What to answer a request for the stream with. */
data class StreamPlan(
    val code: Int,
    val skip: Int = 0,
    val chunked: Boolean = false,
    val length: Long? = null,
    val contentRange: String? = null
)

/**
 * The live stream the speaker pulls: endless WAV (16-bit PCM) at /live.wav. For Sonos
 * without Content-Length; the connection only ends when the client disconnects.
 *
 * Built like sonos-stream.py from the Linux bridge, because that design has
 * proven itself with Sonos:
 * - Fan-out to any number of clients. The Sonos often opens the URL twice
 *   (probe, then playback), and both get the same stream.
 * - Every new client first gets the last [BURST_SECONDS] as a buffer.
 * - The stream stays on real time ([StreamTimeline]): audio that comes late is
 *   waited for, audio that never comes is replaced by silence of the same length.
 *   If no audio arrives at all for 1.5 s, silence goes out in real time, which
 *   keeps the Sonos connected even when nothing plays. A short stall of the ADB
 *   connection does not cut a hole into the music: the audio comes late, not lost.
 * - A client that cannot keep up loses old data instead of holding up the
 *   capture.
 */
class LiveStreamServer(private val preferredPort: Int = 8090) {

    companion object {
        const val RATE = 48000
        const val CHANNELS = 2
        const val BYTES_PER_SEC = RATE * CHANNELS * 2
        const val PATH = "/live.wav"
        private const val KNOCK_MS = 300
        private const val KNOCKS = 24
        const val PATH_L16 = "/live.l16"

        /**
         * A speaker that plays along fetches under a path of its own, "/o/<tag>/live.wav".
         * The address a request comes from does not always say who asks: a group member
         * fetches for its leader, a forwarded port hides everyone behind one address.
         */
        private val TAGGED = Regex("^/o/([A-Za-z0-9]+)(/.*)$")

        /** Just under 4 GiB, the most a WAV can say about itself: about 6.2 hours here. */
        const val WAV_LIMIT = 0xFFFFFFFEL
        const val HEADER_BYTES = 44

        private const val TICK_MS = 20L
        private const val TICK_BYTES = (BYTES_PER_SEC * TICK_MS / 1000).toInt()
        private const val BURST_SECONDS = 0.4
        /** A wait for audio this long goes into the log, with how far the stream is behind. */
        private const val GAP_LOG_MS = 300L
        private const val CLIENT_QUEUE = 256 // about 5 s, then data is dropped
        /** Several speakers at once, and some open the stream twice. */
        private const val MAX_STREAMS = 12

        /** The most a speaker's stream can be held back to line it up with the others. */
        const val MAX_DELAY_MS = 2000
        const val MAX_RESERVE_MS = 5000

        /** The silence that goes out first, in whole frames. */
        fun leadBytes(delayMs: Int, reserveMs: Int) =
            BYTES_PER_SEC / 1000 * (delayMs.coerceIn(0, MAX_DELAY_MS) + reserveMs.coerceIn(0, MAX_RESERVE_MS))
        private const val MAX_CONNECTIONS = 16

        /** The running server, so the log can say how it is doing. */
        @Volatile
        var active: LiveStreamServer? = null
            private set

        /** Did this phone end the connection (ECONNABORTED), and not the other side? */
        fun cutHere(e: Exception): Boolean = e.message?.contains("connection abort", ignoreCase = true) == true

        /** What a stream has sent against what real time asks for: under 100 means the network held it up. */
        fun clientFacts(seconds: Double, sent: Long, longestWriteMs: Long, dropped: Long): String {
            val share = if (seconds > 0) sent / (seconds * BYTES_PER_SEC) * 100 else 0.0
            return String.format(
                java.util.Locale.ROOT, "%.0f s, %.1f MB, %.1f%% of real time, longest write %d ms, %d chunks dropped",
                seconds, sent / 1_000_000.0, share, longestWriteMs, dropped
            )
        }

        /**
         * Answers [range] (the Range header, if any) for a stream that cannot seek. Only
         * the WAV header can be skipped: MPD asks for "bytes=44-" after probing it.
         */
        fun plan(framing: StreamFraming, limit: Long, range: String?, http11: Boolean, raw: Boolean): StreamPlan {
            val chunked = framing == StreamFraming.CHUNKED && http11
            val length = if (framing == StreamFraming.LENGTH) limit else null
            val start = range?.let { Regex("bytes=(\\d+)-").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L
            val total = length ?: 0xFFFFFFFFL
            return when {
                range == null -> StreamPlan(200, chunked = chunked, length = length)
                start == 0L && length == null -> StreamPlan(200, chunked = chunked)
                start == 0L -> StreamPlan(206, length = length, contentRange = "bytes 0-${total - 1}/$total")
                raw || start > HEADER_BYTES -> StreamPlan(416, contentRange = "bytes */$total")
                else -> StreamPlan(
                    206, skip = start.toInt(), chunked = chunked, length = length?.minus(start),
                    contentRange = "bytes $start-${total - 1}/$total"
                )
            }
        }

        /** Copies [data], swapping each sample to big-endian, as L16 wants it. */
        fun swapped(data: ByteArray): ByteArray {
            val out = ByteArray(data.size)
            var i = 0
            while (i + 1 < data.size) {
                out[i] = data[i + 1]
                out[i + 1] = data[i]
                i += 2
            }
            return out
        }

        fun wavHeader(): ByteArray {
            // Length fields at maximum: nobody knows how long the stream will run.
            val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(-1)
            b.put("WAVEfmt ".toByteArray()).putInt(16)
            b.putShort(1).putShort(CHANNELS.toShort()).putInt(RATE).putInt(BYTES_PER_SEC)
            b.putShort((CHANNELS * 2).toShort()).putShort(16)
            b.put("data".toByteArray()).putInt(-1)
            return b.array()
        }
    }

    @Volatile
    var port: Int = preferredPort
        private set

    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val connections = AtomicInteger()

    /**
     * Who may fetch the stream. Anyone on the same Wi-Fi could otherwise
     * listen in; the service limits it to the Sonos speakers.
     */
    @Volatile
    var allowPeer: (String) -> Boolean = { true }

    /** Set by the speaker's driver before it asks the speaker to fetch the stream. */
    @Volatile
    var framing = StreamFraming.NONE
    @Volatile
    var contentLength = WAV_LIMIT
    @Volatile
    var contentType = "audio/wav"

    /** Renderers that care look for these DLNA headers. */
    @Volatile
    var dlna = false

    /**
     * With several speakers, each has its own shape, by the address it fetches from. A
     * fetcher nobody announced (a group member, a forwarded port) gets the last one set.
     */
    private val shapes = java.util.concurrent.ConcurrentHashMap<String, StreamShape>()

    /**
     * [key] is the speaker's address, or the tag of its own path. [asDefault] is for the
     * main speaker: its shape is also what a fetcher nobody announced gets.
     */
    fun shape(
        key: String, framing: StreamFraming, contentLength: Long, contentType: String, dlna: Boolean,
        asDefault: Boolean = true
    ) {
        shapes[key] = StreamShape(framing, contentLength, contentType, dlna)
        if (!asDefault) return
        this.framing = framing
        this.contentLength = contentLength
        this.contentType = contentType
        this.dlna = dlna
    }

    /** Like [shape], for a speaker that takes the stream as it has always been: nobody else's shape reaches it. */
    fun plainShape(peer: String) {
        shapes[peer] = StreamShape(StreamFraming.NONE, WAV_LIMIT, "audio/wav", false)
    }

    private fun shapeFor(tag: String?, peer: String) =
        tag?.let { shapes[it] } ?: shapes[peer] ?: StreamShape(framing, contentLength, contentType, dlna)

    /** How long the stream under a tagged path is held back, in ms. */
    val tagDelays = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * How long to hold back the stream of the speaker at this address, in ms. Speakers of
     * different makes buffer differently; the one that plays first waits for the others.
     */
    @Volatile
    var delayMs: (String) -> Int = { 0 }

    /**
     * How much sound every listener gets ahead, in ms, as silence at the very start. The
     * speaker plays that much later and has that much in store when the Wi-Fi stalls.
     * Without it a speaker that connects before the first sound has nothing in store at all.
     */
    @Volatile
    var reserveMs: () -> Int = { 0 }

    /** When frame 0 went out, on the steady clock. Sinks share it as the start of the stream's time. */
    @Volatile
    var epochNanos = System.nanoTime()
        private set

    private var framesOut = 0L

    private val sinks = java.util.concurrent.CopyOnWriteArrayList<AudioSink>()

    /** The app's equalizer and room correction. Without one, or with nothing set, the stream goes out as captured. */
    @Volatile
    var processor: de.tomkainz.sonoslive.sound.SoundProcessor? = null

    /** Played instead of the captured audio while a room is measured; gone again when it has finished. */
    @Volatile
    var testSignal: de.tomkainz.sonoslive.sound.TestSignal? = null

    private val quiet = QuietWatch(System.nanoTime() / 1_000_000)

    /** For how long nothing that can be heard has gone out, in ms. */
    fun quietMs() = quiet.quietMs(nowMs())

    /** The source that feeds the stream is being changed; the pump picks this up. */
    @Volatile
    private var changing = false

    /** Another source takes over now. Until its first sound the speakers get silence, without a wait. */
    fun sourceChanges() {
        changing = true
    }

    /** Spoken over what the stream carries, which steps back for it. Gone again when it is through. */
    @Volatile
    var overlay: de.tomkainz.sonoslive.sound.Overlay? = null

    /** Gets what goes out to the speaker, on the audio clock. For the simulated room in the emulator. */
    @Volatile
    var tap: ((ByteArray) -> Unit)? = null

    /**
     * The selected speaker's connection broke off while the stream runs. True: Android itself ended it because
     * the network below it changed, so the speaker can get nothing more out of it. False:
     * the speaker hung up, which it also does when somebody pauses it.
     */
    @Volatile
    var onCut: ((here: Boolean) -> Unit)? = null

    /** Connections Android ended while the network was gone: the speaker may never have heard of the end. */
    private val unheard = ArrayList<InetSocketAddress>()

    /**
     * Lets the speakers know that connections which broke off here are over. A Sonos (Play:1, measured)
     * otherwise waits 10 s for more and does not even answer "stop" in that time; once it knows, it fetches
     * again within 0.1 s. The phone has forgotten the connection and cannot close it any more. But a new
     * connection from the same port to the same port at the speaker makes the speaker ask what that is about,
     * and the phone's answer (a reset) ends the old one there: RFC 9293, 3.5.1, half-open connections.
     */
    fun endUnheard() {
        val ends = synchronized(unheard) { unheard.toList().also { unheard.clear() } }
        for (its in ends) {
            val knock = synchronized(unheard) { knocks.removeLastOrNull() } ?: return
            val answer = try {
                knock.use { it.connect(its, KNOCK_MS) }
                "connected"
            } catch (e: Exception) {
                "${e.javaClass.simpleName}: ${e.message}"
            }
            AppState.log("${its.address.hostAddress}  told that the old connection is over ($answer)")
        }
    }

    /**
     * Sockets on the stream's own port for [endUnheard]. They have to be there before the server listens:
     * afterwards Android gives the port to nobody else.
     */
    private val knocks = ArrayList<Socket>()

    private fun reserveKnocks(port: Int) = synchronized(unheard) {
        dropKnocks()
        runCatching {
            repeat(KNOCKS) { knocks += Socket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }
        }
    }

    private fun dropKnocks() = synchronized(unheard) {
        knocks.forEach { runCatching { it.close() } }
        knocks.clear()
        unheard.clear()
    }

    fun addSink(sink: AudioSink) {
        sinks += sink
        publishClients()
    }

    fun removeSink(sink: AudioSink) {
        sinks -= sink
        publishClients()
    }

    /** Streams being fetched right now. */
    fun streamCount() = clients.size

    /** Is the selected speaker fetching the stream right now? */
    fun mainIsFetching() = synchronized(clients) { clients.any { it.main } }

    private fun publishClients() {
        AppState.clients.value = clients.size + sinks.size
    }

    /** Requests for the stream so far, allowed or not; for error reports. */
    val streamRequests = AtomicInteger()
    val refusedPeers: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    private val live = ArrayBlockingQueue<ByteArray>(512)
    private var remainder = ByteArray(0)

    private val clients = Collections.synchronizedSet(LinkedHashSet<Client>())
    private val history = ArrayDeque<ByteArray>()
    private var historyBytes = 0
    private val burstBytes = (BYTES_PER_SEC * BURST_SECONDS).toInt() / 4 * 4

    @Volatile
    var drops = 0L
        private set

    /** Waits for audio of [GAP_LOG_MS] and more, and the longest wait for audio. */
    @Volatile
    var gaps = 0L
        private set
    @Volatile
    var maxWaitMs = 0L
        private set

    /** From the [StreamTimeline]: silence put in, late audio dropped, how far behind real time. */
    @Volatile
    var silenceMs = 0L
        private set
    @Volatile
    var droppedLateMs = 0L
        private set
    @Volatile
    var behindMs = 0L
        private set

    /** [main]: fetches under the address the selected speaker was given, not under one made for a speaker that plays along. */
    private class Client(val socket: Socket, val peer: String, val main: Boolean) {
        val queue = ArrayBlockingQueue<ByteArray>(CLIENT_QUEUE)
        val startedAt = System.nanoTime()
        @Volatile
        var sent = 0L
        @Volatile
        var dropped = 0L
        /** The longest a single write took, since the last [stats] and overall. */
        @Volatile
        var longestWriteMs = 0L
        @Volatile
        var longestWriteEverMs = 0L

        val seconds get() = (System.nanoTime() - startedAt) / 1e9
    }

    /** One line for the log. Each call starts a new period for the longest write, so a stall can be dated. */
    fun stats(): String {
        val now = synchronized(clients) { clients.toList() }.joinToString("; ") {
            val line = "${it.peer} ${clientFacts(it.seconds, it.sent, it.longestWriteMs, it.dropped)}, " +
                "${it.queue.size} queued"
            it.longestWriteMs = 0
            line
        }
        val all = listOfNotNull(now.ifEmpty { null }) + sinks.map { it.stats() }
        return "${all.joinToString("; ").ifEmpty { "no client" }}. Gaps in the audio $gaps, " +
            "longest wait for audio $maxWaitMs ms, silence put in $silenceMs ms, " +
            "late audio dropped $droppedLateMs ms, $behindMs ms behind real time"
    }

    fun start() {
        if (running) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        var candidate = preferredPort
        while (true) {
            try {
                reserveKnocks(candidate)
                socket.bind(InetSocketAddress(candidate))
                port = candidate
                break
            } catch (e: IOException) {
                if (++candidate >= preferredPort + 20) {
                    runCatching { socket.close() }
                    dropKnocks()
                    throw IOException("No free port from $preferredPort")
                }
            }
        }
        serverSocket = socket
        epochNanos = System.nanoTime()
        running = true
        active = this
        thread("live-accept") { acceptLoop(socket) }
        thread("live-pump") { pumpLoop() }
    }

    fun stop() {
        if (active === this) active = null
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        dropKnocks()
        synchronized(clients) {
            clients.forEach { runCatching { it.socket.close() } }
            clients.clear()
        }
        sinks.clear()
        pool.shutdownNow()
        AppState.clients.value = 0
    }

    /**
     * New capture data. It may come in chunks of any size; the remainder that
     * does not make up a whole frame (4 bytes) is held back, otherwise the
     * stereo channels would drift apart.
     */
    fun offer(data: ByteArray, length: Int = data.size) {
        if (!running || length <= 0) return
        val joined = if (remainder.isEmpty()) data.copyOf(length) else remainder + data.copyOf(length)
        val aligned = joined.size / 4 * 4
        remainder = joined.copyOfRange(aligned, joined.size)
        if (aligned == 0) return
        val chunk = if (aligned == joined.size) joined else joined.copyOf(aligned)
        if (!live.offer(chunk)) {
            live.poll()
            live.offer(chunk)
        }
    }

    // ---- Clock ------------------------------------------------------------

    private fun pumpLoop() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
        val silence = ByteArray(TICK_BYTES)
        val timeline = StreamTimeline(RATE, nowMs())
        val clock = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.ROOT)
        var lastLevelUpdate = 0L
        var peak = 0
        var lastData = 0L
        var gone = false
        var trimming = false
        var waitedFrom = 0L
        while (running) {
            // Wakes at least every tick: the timeline decides when silence is due.
            val data = try {
                live.poll(TICK_MS, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                break
            }
            val now = nowMs()
            // From the first listener on the stream keeps time. What the speaker was given
            // in store would otherwise be used up before the first sound.
            if (clients.isNotEmpty()) timeline.begin(now)
            if (changing) {
                changing = false
                timeline.sourceChanges()
            }
            if (timeline.waiting && waitedFrom == 0L) waitedFrom = now
            if (data != null) {
                if (waitedFrom > 0) {
                    AppState.log("First sound ${now - waitedFrom} ms after the speaker connected or the source changed, silence until then")
                    waitedFrom = 0
                    // Waiting for a new source is not a gap in the old one.
                    lastData = 0
                }
                val wait = if (lastData > 0) now - lastData else 0
                if (lastData > 0) maxWaitMs = maxOf(maxWaitMs, wait)
                if (wait >= GAP_LOG_MS) {
                    gaps++
                    // Measured before this chunk counts. Late audio follows right after and
                    // makes up for it; what is still missing then gets silence ("Put in").
                    val behind = timeline.millis(timeline.behindFrames(now))
                    AppState.log("Audio gap: none for $wait ms from " +
                        "${clock.format(java.util.Date(System.currentTimeMillis() - wait))}, " +
                        "stream $behind ms behind real time" + if (gone) ", silence was fed in" else "")
                }
                gone = false
                lastData = now
                AppState.audioFlowing.value = true
                val frames = data.size / 4
                val keep = timeline.onAudio(frames, now)
                if (keep < frames && !trimming) {
                    AppState.log("Late audio: the stream ran ${timeline.millis(-timeline.behindFrames(now))} ms " +
                        "ahead of real time, dropping audio until it is back at 500 ms")
                }
                trimming = keep < frames
                if (keep > 0) {
                    val chunk = if (keep == frames) data else data.copyOf(keep * 4)
                    val loudest = peakOf(send(chunk))
                    quiet.heard(loudest, now)
                    peak = maxOf(peak, loudest)
                }
            }
            val due = timeline.silenceDue(now)
            if (due > 0) {
                if (timeline.waiting) {
                    AppState.audioFlowing.value = false
                } else if (!timeline.sourceGone(now)) {
                    AppState.log("Put in ${timeline.millis(due)} ms of silence for audio that did not come")
                } else if (!gone) {
                    gone = true
                    AppState.audioFlowing.value = false
                    if (lastData > 0) {
                        AppState.log("No audio for ${now - lastData} ms: silence fed in, " +
                            "${timeline.millis(due)} ms at once to catch up")
                    }
                }
                sendSilence(due, silence)
                peak = 0
            }
            behindMs = timeline.millis(timeline.behindFrames(now))
            silenceMs = timeline.millis(timeline.silenceFrames)
            droppedLateMs = timeline.millis(timeline.droppedFrames)
            if (now - lastLevelUpdate >= 100) {
                AppState.level.value = peak / 32768f
                peak = 0
                lastLevelUpdate = now
            }
        }
    }

    private fun nowMs() = System.nanoTime() / 1_000_000

    /** [frames] of silence, in chunks of one tick like the rest of the stream. */
    private fun sendSilence(frames: Long, tick: ByteArray) {
        var left = frames * 4
        while (left > 0) {
            val n = minOf(left, tick.size.toLong()).toInt()
            send(if (n == tick.size) tick else ByteArray(n))
            left -= n
        }
    }

    private fun peakOf(data: ByteArray): Int {
        var max = 0
        var i = 0
        // every 8th sample is enough for a level meter
        while (i + 1 < data.size) {
            val v = abs(((data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xFF)).toShort().toInt())
            if (v > max) max = v
            i += 16
        }
        return max
    }

    /**
     * The last stop before the speaker: the test signal takes the place of the audio
     * while a room is measured, and the equalizer works on what goes out. Returns what
     * went out. Never changes [captured]: the tick of silence is shared.
     */
    private fun send(captured: ByteArray): ByteArray {
        var pcm = captured
        var shaped = true
        testSignal?.let { test ->
            pcm = test.render(captured.size)
            shaped = test.throughEq
            if (test.finished) testSignal = null
        }
        // Before the equalizer: a voice is to sound as even in the room as the music.
        overlay?.let { over ->
            pcm = over.mix(pcm)
            if (over.finished) overlay = null
        }
        if (shaped) processor?.let { pcm = it.process(pcm) }
        tap?.invoke(pcm)
        broadcast(pcm)
        return pcm
    }

    private fun broadcast(data: ByteArray) {
        val targets: List<Client>
        // Buffer and client list under the same lock: a new client gets every
        // chunk exactly once, either in the buffer or live.
        synchronized(history) {
            history.addLast(data)
            historyBytes += data.size
            while (historyBytes > burstBytes && history.isNotEmpty()) {
                historyBytes -= history.removeFirst().size
            }
            synchronized(clients) { targets = clients.toList() }
        }
        for (c in targets) {
            if (!c.queue.offer(data)) {
                drops++
                c.dropped++
                c.queue.poll()
                c.queue.offer(data)
            }
        }
        val first = framesOut
        framesOut += data.size / 4
        for (sink in sinks) sink.write(data, first)
    }

    // ---- HTTP -------------------------------------------------------------

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (running) continue else break
            }
            // Bounded, so a flood of connections cannot exhaust threads and memory.
            if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                connections.decrementAndGet()
                runCatching { client.close() }
                continue
            }
            try {
                pool.execute {
                    try {
                        handle(client)
                    } finally {
                        connections.decrementAndGet()
                    }
                }
            } catch (e: Exception) {
                connections.decrementAndGet()
                runCatching { client.close() }
            }
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val asked = parts[1].substringBefore('?')
            val tagged = TAGGED.matchEntire(asked)
            val tag = tagged?.groupValues?.get(1)
            val path = tagged?.groupValues?.get(2) ?: asked
            val http11 = parts.getOrNull(2) != "HTTP/1.0"
            val headers = HashMap<String, String>()
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
                headers[header.substringBefore(':').trim().lowercase()] = header.substringAfter(':', "").trim()
            }
            val peer = socket.inetAddress?.hostAddress ?: "?"
            val range = headers["range"]
            AppState.log("$peer  $method $asked" + (range?.let { " ($it)" } ?: "") +
                (headers["user-agent"]?.let { ", $it" } ?: ""))

            when (path) {
                PATH, PATH_L16 -> {
                    streamRequests.incrementAndGet()
                    if (!allowPeer(peer)) {
                        refusedPeers += peer
                        AppState.log("$peer  refused (403): not a known speaker")
                        head(out, 403, "text/plain", 0)
                        return
                    }
                    if (clients.size >= MAX_STREAMS) {
                        head(out, 503, "text/plain", 0)
                        return
                    }
                    val raw = path == PATH_L16
                    val shape = shapeFor(tag, peer)
                    val plan = plan(shape.framing, shape.contentLength, range, http11, raw)
                    val extra = buildList {
                        plan.contentRange?.let { add("Content-Range: $it") }
                        if (plan.chunked) add("Transfer-Encoding: chunked")
                        if (shape.dlna) {
                            add("TransferMode.dlna.org: Streaming")
                            if (headers.containsKey("getcontentfeatures.dlna.org")) {
                                add("contentFeatures.dlna.org: DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
                            }
                        }
                    }
                    val type = if (raw) "audio/L16;rate=$RATE;channels=$CHANNELS" else shape.contentType
                    head(out, plan.code, type, if (plan.code == 416) 0 else plan.length, extra)
                    if (method == "HEAD" || plan.code == 416) return
                    stream(socket, out, peer, plan, raw, tag?.let { tagDelays[it] } ?: delayMs(peer), main = tag == null)
                }
                "/healthz" -> {
                    val body = ("{\"ok\":true,\"port\":$port,\"clients\":${clients.size}," +
                        "\"live\":${AppState.audioFlowing.value},\"drops\":$drops," +
                        "\"gaps\":$gaps,\"maxWaitMs\":$maxWaitMs,\"silenceMs\":$silenceMs," +
                        "\"droppedLateMs\":$droppedLateMs,\"behindMs\":$behindMs}").toByteArray()
                    head(out, 200, "application/json", body.size.toLong())
                    if (method != "HEAD") out.write(body)
                }
                else -> head(out, 404, "text/plain", 0)
            }
            out.flush()
        } catch (e: Exception) {
            // Aborts are normal: the Sonos disconnects on stop or source change.
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun stream(socket: Socket, out: OutputStream, peer: String, plan: StreamPlan, raw: Boolean, delayMs: Int, main: Boolean) {
        val client = Client(socket, peer, main)
        val limit = plan.length ?: Long.MAX_VALUE
        var written = 0L
        fun send(data: ByteArray, offset: Int = 0) {
            val bytes = if (raw) swapped(data) else data
            val n = bytes.size - offset
            if (n <= 0) return
            if (plan.chunked) {
                out.write("${n.toString(16)}\r\n".toByteArray())
                out.write(bytes, offset, n)
                out.write("\r\n".toByteArray())
            } else {
                out.write(bytes, offset, n)
            }
            written += n
        }
        val burst: List<ByteArray>
        synchronized(history) {
            burst = history.toList()
            clients.add(client)
        }
        publishClients()
        AppState.lastClient.value = peer
        var ending = "the stream was stopped"
        var cut = false
        var here = false
        try {
            // Every client joins mid-stream and needs its own header.
            if (!raw) send(wavHeader(), plan.skip)
            // Silence first: everything after it sounds that much later on this speaker,
            // and the speaker keeps that much in store.
            val delay = delayMs.coerceIn(0, MAX_DELAY_MS)
            val reserve = reserveMs().coerceIn(0, MAX_RESERVE_MS)
            if (delay + reserve > 0) {
                AppState.log("$peer  ${reserve} ms in store, held back by $delay ms")
                var left = leadBytes(delay, reserve)
                val quiet = ByteArray(TICK_BYTES)
                while (left > 0) {
                    val n = minOf(left, quiet.size)
                    send(if (n == quiet.size) quiet else ByteArray(n))
                    left -= n
                }
            }
            for (chunk in burst) {
                send(chunk)
                client.sent += chunk.size
            }
            while (running) {
                // What it was promised is what it gets; it comes back for more.
                if (written >= limit) {
                    ending = "the announced length was reached"
                    break
                }
                val data = client.queue.poll(30, TimeUnit.SECONDS)
                if (data == null) {
                    ending = "no audio for 30 s"
                    break
                }
                val before = System.nanoTime()
                send(data)
                val tookMs = (System.nanoTime() - before) / 1_000_000
                if (tookMs > client.longestWriteMs) client.longestWriteMs = tookMs
                if (tookMs > client.longestWriteEverMs) client.longestWriteEverMs = tookMs
                client.sent += data.size
            }
        } catch (e: Exception) {
            // "Broken pipe" or "reset": the speaker hung up. "timed out": the network was gone.
            // Our own stop closes the connection under it; that is not a fault.
            if (running) ending = "${e.javaClass.simpleName}: ${e.message}"
            cut = running && e is IOException
            here = cutHere(e)
            if (cut && here) runCatching {
                val its = client.socket.remoteSocketAddress as InetSocketAddress
                synchronized(unheard) { unheard += its }
            }
            throw e
        } finally {
            clients.remove(client)
            publishClients()
            AppState.log("$peer  stream ended, $ending. " +
                clientFacts(client.seconds, client.sent, client.longestWriteEverMs, client.dropped))
            // A speaker that plays along is looked after by its own driver.
            if (cut && main) onCut?.invoke(here)
        }
    }

    private fun head(out: OutputStream, code: Int, type: String, length: Long?, extra: List<String> = emptyList()) {
        val reason = when (code) {
            200 -> "OK"
            206 -> "Partial Content"
            416 -> "Range Not Satisfiable"
            403 -> "Forbidden"
            404 -> "Not Found"
            503 -> "Service Unavailable"
            else -> "OK"
        }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $type\r\n")
        if (length != null) sb.append("Content-Length: $length\r\n")
        sb.append("Cache-Control: no-cache, no-store\r\n")
        sb.append("Pragma: no-cache\r\n")
        sb.append("Connection: close\r\n")
        extra.forEach { sb.append(it).append("\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().removeSuffix("\r")
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }

    private fun thread(name: String, body: () -> Unit) {
        Thread(body, name).apply {
            isDaemon = true
            start()
        }
    }
}
