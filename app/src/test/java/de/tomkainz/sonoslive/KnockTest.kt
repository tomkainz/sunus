package de.tomkainz.sonoslive

import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sockets kept for [LiveStreamServer.endUnheard] share the stream's port and must not get in its way. */
class KnockTest {
    private fun answers(port: Int) = Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000); it.isConnected }

    @Test fun `takes connections, moves on when the port is taken, and gives it back`() {
        val first = LiveStreamServer(18290); val second = LiveStreamServer(18290)
        try {
            first.start(); second.start()
            assertEquals(18290, first.port); assertEquals(18291, second.port)
            assertTrue(answers(first.port)); assertTrue(answers(second.port))
            first.endUnheard()
            assertTrue(answers(first.port))
        } finally { first.stop(); second.stop() }
        // On a busy machine the thread that was waiting for connections lets go of the port a moment later.
        val port = (1..20).firstNotNullOfOrNull {
            val again = LiveStreamServer(18290)
            try { again.start(); assertTrue(answers(again.port)); again.port.takeIf { it == 18290 } } finally { again.stop(); Thread.sleep(50) }
        }
        assertEquals(18290, port)
    }
}
