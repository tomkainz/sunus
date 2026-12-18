package de.tomkainz.sonoslive

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {

    /** The worked example of the standard (annex I): "01234567" at 1-M. */
    @Test
    fun `check words as in the standard`() {
        val data = intArrayOf(0x10, 0x20, 0x0C, 0x56, 0x61, 0x80, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11)
        assertArrayEquals(intArrayOf(0xA5, 0x24, 0xD4, 0xC1, 0xED, 0x36, 0xC7, 0x87, 0x2C, 0x55), QrCode.remainder(data, 10))
    }

    @Test
    fun `as large as it has to be`() {
        assertEquals(21, QrCode.of("http://a.b/123")!!.size)
        assertEquals(29, QrCode.of("http://192.168.178.123:8095/abcdefgh/")!!.size)
        assertEquals(41, QrCode.of("x".repeat(106))!!.size)
        assertNull(QrCode.of("x".repeat(107)))
    }

    @Test
    fun `three corners`() {
        val code = QrCode.of("http://192.168.178.123:8095/abcdefgh/")!!
        val last = code.size - 1
        for ((x, y) in listOf(3 to 3, last - 3 to 3, 3 to last - 3)) {
            assertTrue(code[x, y] && code[x - 3, y] && code[x, y + 3] && !code[x - 2, y] && !code[x, y + 2])
        }
    }

    /** With SUNUS_QR_OUT set, the codes as pictures, for a reader that did not come from here. */
    @Test
    fun `pictures for a real reader`() {
        val out = System.getenv("SUNUS_QR_OUT") ?: return
        for ((n, text) in listOf("http://a.b/1", "http://10.0.2.16:8095/abcdefg/", "http://192.168.178.123:8095/abcdefgh/", "http://192.168.178.123:8095/" + "q".repeat(30), "y".repeat(80), "Z".repeat(106)).withIndex()) {
            val code = QrCode.of(text)!!
            val scale = 6
            val side = (code.size + 8) * scale
            val rows = (0 until side).joinToString("\n") { y ->
                (0 until side).joinToString(" ") { x ->
                    val cx = x / scale - 4
                    val cy = y / scale - 4
                    if (cx in 0 until code.size && cy in 0 until code.size && code[cx, cy]) "1" else "0"
                }
            }
            File(out, "qr$n.pbm").writeText("P1\n$side $side\n$rows\n")
            File(out, "qr$n.txt").writeText(text)
        }
    }
}
