package de.tomkainz.sonoslive

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JukeboxServerTest {

    @Test
    fun `nothing without the secret`() {
        for (line in listOf("GET / HTTP/1.1", "GET /state HTTP/1.1", "GET /secre/state HTTP/1.1", "GET /secretx/ HTTP/1.1", "PUT /secret/ HTTP/1.1", "GET /secret/", "")) {
            assertNull(line, JukeboxServer.parse(line, "secret"))
        }
    }

    @Test
    fun `path and query`() {
        val r = JukeboxServer.parse("POST /secret/wish?id=12&q=a%20b%C3%BC%26&x HTTP/1.1", "secret")!!
        assertEquals("POST", r.method)
        assertEquals("wish", r.path)
        assertEquals(mapOf("id" to "12", "q" to "a bü&"), r.query)
        assertEquals("", JukeboxServer.parse("GET /secret/ HTTP/1.1", "secret")!!.path)
        assertNull(JukeboxServer.parse("GET /secret HTTP/1.1", "secret")!!.path)
        assertEquals("", JukeboxServer.parse("GET /secret/search?q=%zz HTTP/1.1", "secret")!!.query["q"])
    }

    @Test
    fun `only phones in the same home`() {
        for (near in listOf("192.168.1.5", "10.0.0.1", "172.16.3.3", "127.0.0.1", "169.254.1.1", "fe80::1", "fd12::1")) {
            assertTrue(near, JukeboxServer.isNear(InetAddress.getByName(near)))
        }
        for (far in listOf("8.8.8.8", "172.32.0.1", "2001:db8::1")) assertFalse(far, JukeboxServer.isNear(InetAddress.getByName(far)))
    }

    private fun get(url: String, method: String = "GET") = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        requestMethod = method
        instanceFollowRedirects = false
    }

    @Test
    fun `answers, refuses and keeps a pace`() {
        val server = JukeboxServer("abc", 18950) { method, path, query, _ ->
            if (path == "echo") JukeboxServer.Reply("text/plain", "$method ${query["q"]}".toByteArray()) else null
        }
        val port = server.start()
        try {
            val base = "http://127.0.0.1:$port"
            val ok = get("$base/abc/echo?q=hi", "POST")
            assertEquals(200, ok.responseCode)
            assertEquals("POST hi", ok.inputStream.readBytes().decodeToString())
            assertTrue(ok.getHeaderField("Content-Security-Policy").startsWith("default-src 'none'"))
            assertEquals(404, get("$base/abc/other").responseCode)
            assertEquals(404, get("$base/live.wav").responseCode)
            assertEquals("/abc/", get("$base/abc").getHeaderField("Location"))
            // A line without an end is not read for ever.
            Socket("127.0.0.1", port).use { s ->
                s.getOutputStream().write(ByteArray(9000) { 'a'.code.toByte() })
                s.soTimeout = 4000
                assertEquals(-1, runCatching { s.getInputStream().read() }.getOrDefault(-1))
            }
            val codes = (1..170).map { get("$base/abc/echo?q=1").responseCode }
            assertEquals(429, codes.last())
        } finally {
            server.stop()
        }
    }
}
