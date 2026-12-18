package de.tomkainz.sonoslive

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

// What the retro player is made of, without drawing: its wheel, its lists, and the cover in dots of one colour.

/** Where on the wheel a finger is. */
internal enum class WheelZone { CENTRE, TOP, RIGHT, BOTTOM, LEFT }

/** How much of the wheel is the button in its middle. */
internal const val WHEEL_CENTRE = 0.38f

/** [x] and [y] from the middle of a wheel that reaches [radius] far; null beside it. */
internal fun wheelZone(x: Float, y: Float, radius: Float): WheelZone? {
    val far = hypot(x, y)
    return when {
        far > radius * 1.05f -> null
        far < radius * WHEEL_CENTRE -> WheelZone.CENTRE
        abs(x) > abs(y) -> if (x > 0) WheelZone.RIGHT else WheelZone.LEFT
        else -> if (y > 0) WheelZone.BOTTOM else WheelZone.TOP
    }
}

/** Turns a finger's way around the wheel into steps, clockwise ones positive. */
internal class WheelTurn(private val stepDegrees: Float = 18f) {
    private var last = 0f
    private var lastAt = 0L
    private var rest = 0f
    /** Degrees a millisecond, smoothed. */
    private var speed = 0f

    private fun angle(x: Float, y: Float) = (atan2(y, x) * 180 / PI).toFloat()

    fun begin(x: Float, y: Float, at: Long) {
        last = angle(x, y)
        lastAt = at
        rest = 0f
        speed = 0f
    }

    /** The steps since the last call. In a list of [count], a fast turn of a long one takes several at once. */
    fun move(x: Float, y: Float, at: Long, count: Int = 0): Int {
        val now = angle(x, y)
        var by = now - last
        // Past the left side the angle jumps from 180 to -180.
        if (by > 180) by -= 360 else if (by < -180) by += 360
        last = now
        val time = (at - lastAt).coerceAtLeast(1)
        lastAt = at
        speed += (abs(by) / time - speed) * 0.3f
        rest += by
        val steps = (rest / stepDegrees).toInt()
        rest -= steps * stepDegrees
        return steps * when {
            count < 40 || speed < 0.45f -> 1
            speed < 0.8f -> 4
            else -> (count / 50).coerceIn(8, 40)
        }
    }
}

/** The first line to show, so that [chosen] is among the [rows] seen, moving the list no more than it must. */
internal fun listTop(top: Int, chosen: Int, rows: Int, count: Int): Int =
    top.coerceIn((chosen - rows + 1).coerceAtLeast(0), chosen.coerceAtLeast(0)).coerceAtMost((count - rows).coerceAtLeast(0))

internal enum class RetroScreen { MAIN, NOW, MUSIC, TITLES, ARTISTS, ARTIST, ALBUMS, ALBUM, SPEAKERS, SCENES, APPS, SOUND, EXTRAS, SETTINGS, STYLE }

/** A list, or what plays: where in it one is, and for an artist or an album which. */
internal data class RetroPlace(val screen: RetroScreen, val of: String = "", val chosen: Int = 0, val top: Int = 0) {
    fun write() = "${screen.name}|$chosen|$top|$of"

    companion object {
        fun read(text: String): RetroPlace? {
            val parts = text.split('|', limit = 4)
            if (parts.size < 4) return null
            val screen = RetroScreen.entries.firstOrNull { it.name == parts[0] } ?: return null
            return RetroPlace(screen, parts[3], parts[1].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: 0)
        }
    }
}

/**
 * A picture in one colour: for each of its points whether there is ink. [light] is the
 * brightness from 0 to 1, row by row. What a dot gets wrong, its neighbours make up for
 * (Floyd and Steinberg), so that from afar the greys are right. With [negative] the ink is
 * the light, as on a display that shines on black.
 */
internal fun dots(light: FloatArray, wide: Int, negative: Boolean): BooleanArray {
    // Stretched, so that a dull cover uses the whole range as well; a few outliers do not count.
    val sorted = light.sortedArray()
    val low = sorted[(sorted.size * 0.03f).toInt()]
    val span = (sorted[(sorted.size * 0.97f).toInt().coerceAtMost(sorted.size - 1)] - low).coerceAtLeast(0.15f)
    val value = FloatArray(light.size) { ((light[it] - low) / span).coerceIn(0f, 1f) }
    val bright = BooleanArray(light.size)
    for (i in value.indices) {
        bright[i] = value[i] >= 0.5f
        val off = value[i] - if (bright[i]) 1f else 0f
        val x = i % wide
        fun pass(to: Int, share: Float) {
            if (to < value.size) value[to] += off * share
        }
        if (x < wide - 1) pass(i + 1, 7 / 16f)
        if (x > 0) pass(i + wide - 1, 3 / 16f)
        pass(i + wide, 5 / 16f)
        if (x < wide - 1) pass(i + wide + 1, 1 / 16f)
    }
    return BooleanArray(light.size) { bright[it] == negative }
}
