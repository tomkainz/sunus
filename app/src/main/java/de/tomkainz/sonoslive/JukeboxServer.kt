package de.tomkainz.sonoslive

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A very small web server for the guests' page. Everything lies below the secret in the
 * address; whoever does not know it gets the same "not found" for everything. Only phones
 * in the same network are answered, each at a limited pace, and nothing a request says is
 * ever used as a file name.
 */
class JukeboxServer(
    private val secret: String,
    private val preferredPort: Int = 8095,
    private val answer: (method: String, path: String, query: Map<String, String>, guest: String) -> Reply?
) {
    constructor(secret: String, answer: (String, String, Map<String, String>, String) -> Reply?) : this(secret, 8095, answer)

    class Reply(val type: String, val body: ByteArray, val cacheSeconds: Int = 0)

    private var socket: ServerSocket? = null

    // Few threads and a short queue: a flood of requests is turned away, the stream next door does not notice.
    private val pool = ThreadPoolExecutor(2, 6, 20, TimeUnit.SECONDS, ArrayBlockingQueue(40))

    private class Pace(var from: Long, var count: Int)
    private val paces = ConcurrentHashMap<String, Pace>()

    /** Starts to listen and says on which port. */
    fun start(): Int {
        val server = ServerSocket()
        server.reuseAddress = true
        var port = preferredPort
        while (true) {
            try {
                server.bind(InetSocketAddress(port))
                break
            } catch (e: IOException) {
                if (++port >= preferredPort + 20) {
                    server.close()
                    throw e
                }
            }
        }
        socket = server
        Thread({
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    continue
                }
                try {
                    pool.execute { handle(client) }
                } catch (e: Exception) {
                    runCatching { client.close() }
                }
            }
        }, "party-accept").apply {
            isDaemon = true
            start()
        }
        return port
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        try {
            client.use { s ->
                s.soTimeout = 5_000
                val peer = s.inetAddress
                if (!isNear(peer)) return
                val guest = peer.hostAddress ?: return
                val input = BufferedInputStream(s.getInputStream(), 2048)
                val line = readLine(input) ?: return
                // The rest of the head is read and left aside: the page sends nothing that matters in it.
                var left = 60
                while (left-- > 0) if (readLine(input).isNullOrEmpty()) break
                val out = s.getOutputStream()
                if (!inPace(guest)) return respond(out, 429, null, true)
                val request = parse(line, secret) ?: return respond(out, 404, null, true)
                // The address without the slash at its end: the page's own links would lead astray.
                if (request.path == null) return redirect(out)
                val method = if (request.method == "HEAD") "GET" else request.method
                val reply = answer(method, request.path, request.query, guest)
                respond(out, if (reply == null) 404 else 200, reply, request.method != "HEAD")
            }
        } catch (e: Exception) {
            // A phone that went to sleep or a page that was closed.
        }
    }

    private fun inPace(guest: String): Boolean {
        val now = System.nanoTime()
        if (paces.size > 1000) paces.clear()
        val pace = paces.getOrPut(guest) { Pace(now, 0) }
        synchronized(pace) {
            if (now - pace.from > 10_000_000_000L) {
                pace.from = now
                pace.count = 0
            }
            return ++pace.count <= MOST_IN_TEN_SECONDS
        }
    }

    private fun redirect(out: OutputStream) {
        out.write("HTTP/1.1 302 Found\r\nLocation: /$secret/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        out.flush()
    }

    private fun respond(out: OutputStream, code: Int, reply: Reply?, withBody: Boolean) {
        val reason = when (code) {
            200 -> "OK"
            429 -> "Too Many Requests"
            else -> "Not Found"
        }
        val body = reply?.body ?: ByteArray(0)
        val head = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: ${reply?.type ?: "text/plain"}\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: ${if ((reply?.cacheSeconds ?: 0) > 0) "private, max-age=${reply?.cacheSeconds}" else "no-store"}\r\n" +
            // The page is all there is: it loads nothing from elsewhere and is not shown inside another.
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; " +
            "img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        if (withBody) out.write(body)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val text = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (text.isEmpty()) null else text.toString()
            if (b == '\n'.code) return text.toString().removeSuffix("\r")
            text.append(b.toChar())
            if (text.length > 4096) throw IOException("line too long")
        }
    }

    /** [path] null: the secret alone, without the slash behind it. */
    class Request(val method: String, val path: String?, val query: Map<String, String>)

    companion object {
        private const val MOST_IN_TEN_SECONDS = 150

        /** Null for anything that does not begin with the secret. */
        fun parse(line: String, secret: String): Request? {
            val parts = line.split(' ')
            if (parts.size != 3 || parts[0] !in setOf("GET", "HEAD", "POST")) return null
            val target = parts[1].substringBefore('#')
            val path = target.substringBefore('?')
            if (path == "/$secret") return Request(parts[0], null, emptyMap())
            if (!path.startsWith("/$secret/")) return null
            val query = target.substringAfter('?', "").split('&').filter { '=' in it }.take(8).associate {
                it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
            }
            return Request(parts[0], path.removePrefix("/$secret/"), query)
        }

        /** In the same home: private, link-local and the phone itself. */
        fun isNear(address: InetAddress?): Boolean {
            if (address == null) return false
            if (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) return true
            // fc00::/7, the private addresses of IPv6.
            val bytes = address.address
            return bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
        }
    }
}
