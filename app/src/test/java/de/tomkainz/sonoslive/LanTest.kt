package de.tomkainz.sonoslive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException

/** Which way leads to a speaker, and what a failure on it means. */
class LanTest {

    private fun ip(text: String) = Lan.address(text)!!

    @Test
    fun onlyNumbersCountAsAnAddress() {
        assertNotNull(Lan.address("192.168.1.32"))
        assertNull(Lan.address("sonos.local"))
        assertNull(Lan.address("192.168.1"))
        assertNull(Lan.address("192.168.1.256"))
        assertNull(Lan.address("192.168.1."))
        assertNull(Lan.address(""))
        assertNull(Lan.address("fe80::1"))
    }

    @Test
    fun aSpeakerInTheSameNetworkIsFoundThere() {
        assertTrue(Lan.holds(ip("192.168.1.20"), 24, ip("192.168.1.32")))
        assertFalse(Lan.holds(ip("192.168.1.20"), 24, ip("192.168.2.32")))
        // An address of mobile data or a VPN.
        assertFalse(Lan.holds(ip("100.64.0.7"), 10, ip("192.168.1.32")))
    }

    @Test
    fun theLengthOfTheNetworkCounts() {
        assertTrue(Lan.holds(ip("10.0.0.5"), 8, ip("10.200.3.4")))
        assertTrue(Lan.holds(ip("192.168.1.20"), 22, ip("192.168.3.32")))
        assertFalse(Lan.holds(ip("192.168.1.20"), 25, ip("192.168.1.200")))
        assertTrue(Lan.holds(ip("192.168.1.20"), 32, ip("192.168.1.20")))
        assertFalse(Lan.holds(ip("192.168.1.20"), 0, ip("8.8.8.8")))
    }

    @Test
    fun notReachedIsSomethingElseThanAnError() {
        assertTrue(Lan.unreachable(SocketTimeoutException("timeout")))
        assertTrue(Lan.unreachable(ConnectException("refused")))
        assertTrue(Lan.unreachable(NoRouteToHostException()))
        assertTrue(Lan.unreachable(SocketException("connect failed: ENETUNREACH (Network is unreachable)")))
        assertFalse(Lan.unreachable(IOException("HTTP 500")))
        assertFalse(Lan.unreachable(SocketException("Socket closed")))
    }

    @Test
    fun theCaptureIsLowOnlyWhenSomethingComesThrough() {
        assertEquals(50, MediaVolume.percent(80, 160))
        assertEquals(100, MediaVolume.percent(15, 15))
        assertEquals(100, MediaVolume.percent(0, 0))
        assertTrue(MediaVolume.low(MediaVolume.percent(50, 160)))
        assertFalse(MediaVolume.low(MediaVolume.percent(120, 160)))
        // A Pixel says 0 all through a stream that is heard.
        assertFalse(MediaVolume.low(0))
    }

    @Test
    fun theLogNamesWhatTheSpeakerWentTo() {
        assertEquals("x-sonos-http", SonosXml.scheme("x-sonos-http:track%3a1.mp3?sid=5"))
        assertEquals("x-rincon-mp3radio", SonosXml.scheme("x-rincon-mp3radio://stream.example.org/live"))
        assertEquals("", SonosXml.scheme(""))
    }
}
