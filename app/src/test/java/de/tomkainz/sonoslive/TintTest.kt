package de.tomkainz.sonoslive

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TintTest {
    private fun picture(vararg parts: Pair<Long, Int>) = parts.flatMap { (c, n) -> List(n) { c.toInt() } }.toIntArray()

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun theStrongestColourComesFirst() {
        val found = Tint.colors(picture(0xFFD01818 to 500, 0xFF1840C0 to 300, 0xFF202020 to 224))
        assertEquals(2, found.size)
        assertTrue(found[0].red > 0.7f && found[0].blue < 0.2f)
        assertTrue(found[1].blue > 0.7f)
    }

    @Test
    fun greyCoversStayGrey() {
        assertTrue(Tint.colors(picture(0xFF000000 to 400, 0xFF808080 to 300, 0xFFFFFFFF to 324)).isEmpty())
        // A speck of colour does not make a colourful cover.
        assertTrue(Tint.colors(picture(0xFF808080 to 1014, 0xFFFF0000 to 10)).isEmpty())
        assertTrue(Tint.colors(IntArray(0)).isEmpty())
        assertTrue(Tint.colors(picture(0x00FF0000L to 1024)).isEmpty())
    }

    @Test
    fun shadesOfOneColourCountOnce() {
        assertEquals(1, Tint.colors(picture(0xFFE02020 to 400, 0xFFA01818 to 400, 0xFFE03028 to 224)).size)
    }

    /** Text has to be readable on a pane of glass over any colour a cover can have. */
    @Test
    fun everyColourLeavesTheTextReadable() {
        for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51) {
            val c = Color(r, g, b)
            val deep = DarkGlass.fill.first().compositeOver(Tint.ground(c, dark = true))
            assertTrue("dark $r $g $b: ${contrast(Color(0xFFD0D3D8), deep)}", contrast(Color(0xFFD0D3D8), deep) >= 4.5f)
            val pale = LightGlass.fill.last().compositeOver(Tint.ground(c, dark = false))
            assertTrue("light $r $g $b", contrast(Color(0xFF505359), pale) >= 4.5f)
            // Also where no glass lies under it.
            assertTrue("bare dark", contrast(Color(0xFFD0D3D8), Tint.ground(c, dark = true)) >= 4.5f)
            assertTrue("bare light $r $g $b: ${contrast(Color(0xFF505359), Tint.ground(c, dark = false))}", contrast(Color(0xFF505359), Tint.ground(c, dark = false)) >= 4.5f)
        }
    }

    private fun soft(dark: Boolean, pixel: (Int, Int) -> Long): List<Color> =
        Tint.soften(IntArray(Tint.SOFT * Tint.SOFT) { pixel(it % Tint.SOFT, it / Tint.SOFT).toInt() }, dark).map { Color(it) }

    private val covers: List<(Int, Int) -> Long> = listOf(
        { _, _ -> 0xFFFFFFFF }, { _, _ -> 0xFF000000 }, { _, _ -> 0xFFFFE600 }, { _, _ -> 0xFF0020FF },
        { x, _ -> if (x < 32) 0xFFFFFFFF else 0xFF000000 },
        { x, y -> if (x in 28..34 && y in 28..34) 0xFFFFFFFF else 0xFFE0106A },
        { x, y -> 0xFF000000 or (x * 4L shl 16) or (y * 4L shl 8) or 0x80 }
    )

    /** The blurred cover lies under everything: on it and on the glass over it text has to be readable. */
    @Test
    fun everyBlurredCoverLeavesTheTextReadable() = covers.forEachIndexed { i, cover ->
        for (g in soft(true, cover)) {
            assertTrue("dark $i", contrast(Color(0xFFD0D3D8), g) >= 4.5f)
            assertTrue("dark glass $i", contrast(Color(0xFFD0D3D8), DarkGlass.fill.first().compositeOver(g)) >= 4.5f)
        }
        for (g in soft(false, cover)) {
            assertTrue("light $i: ${contrast(Color(0xFF505359), g)}", contrast(Color(0xFF505359), g) >= 4.5f)
            assertTrue("light glass $i", contrast(Color(0xFF505359), LightGlass.fill.last().compositeOver(g)) >= 4.5f)
        }
    }

    @Test
    fun theBlurredCoverKeepsItsColoursAndItsDarkParts() {
        val halves = soft(true) { x, _ -> if (x < 32) 0xFFE0106A else 0xFF0A3020 }
        val left = halves[32 * Tint.SOFT + 8]
        val right = halves[32 * Tint.SOFT + 56]
        assertTrue("pink $left", left.red > 2 * left.green)
        assertTrue("green $right", right.green > right.red)
        assertTrue(left.luminance() > 2 * right.luminance())
        // No edge is left in the middle.
        val row = (0 until Tint.SOFT).map { halves[32 * Tint.SOFT + it].red }
        assertTrue(row.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) < 0.2f * row.max() })
    }

    /** Black and white: the greys on the page, on a card, and on something that lies on a card. */
    @Test
    fun blackAndWhiteIsReadable() {
        for ((glass, soft) in listOf(DarkFlat to Color(0xFFB4B4B9), LightFlat to Color(0xFF5A5A5E))) {
            val card = glass.fill.first().compositeOver(glass.ground)
            val onCard = glass.fill.first().compositeOver(card)
            for (under in listOf(glass.ground, card, onCard, glass.solid.first())) assertTrue("${glass.dark}: ${contrast(soft, under)}", contrast(soft, under) >= 4.5f)
            assertTrue(contrast(glass.onLit, glass.lit.first()) >= 15f)
        }
    }

    /** The display of the retro player: what is written on it, and on its lit lines. */
    @Test
    fun theDisplayIsReadable() {
        for ((glass, soft) in listOf(LightLcd to Color(0xFF39443E), DarkLcd to Color(0xFFA3B7A9))) {
            assertTrue("${contrast(glass.onButton, glass.ground)}", contrast(glass.onButton, glass.ground) >= 7f)
            assertTrue("${contrast(soft, glass.ground)}", contrast(soft, glass.ground) >= 4.5f)
        }
        assertTrue(contrast(Color(0xFF7A1510), LcdLight) >= 4.5f)
    }
}
