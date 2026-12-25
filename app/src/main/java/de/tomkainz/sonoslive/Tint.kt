package de.tomkainz.sonoslive

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// The light of what plays: its cover, blurred, is the ground of the app and drifts slowly while
// it plays. Without a cover the app stays grey.

/** What a cover lends the app: its colours, the strongest first (none in black and white), and its blurred light. */
internal class CoverLight(val colors: List<Color>, val soft: ImageBitmap?) {
    companion object {
        val NONE = CoverLight(emptyList(), null)
    }
}

internal val LocalCoverLight = compositionLocalOf { CoverLight.NONE }

internal object Tint {
    /** Across the small copy the colours are counted on. */
    private const val SIDE = 32
    private const val HUES = 24

    /**
     * Up to three colours that make up a picture, the strongest first. [pixels] are ARGB. Greys
     * do not count; if there is hardly anything else the list is empty.
     */
    fun colors(pixels: IntArray): List<Color> {
        if (pixels.isEmpty()) return emptyList()
        val weight = FloatArray(HUES)
        val sums = Array(HUES) { FloatArray(3) }
        for (p in pixels) {
            if (p ushr 24 < 128) continue
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val high = max(r, max(g, b))
            val span = high - min(r, min(g, b))
            if (high < 0.12f || span / high < 0.2f) continue
            val hue = when (high) {
                r -> ((g - b) / span + 6f) % 6f
                g -> (b - r) / span + 2f
                else -> (r - g) / span + 4f
            }
            val bin = (hue / 6f * HUES).toInt().coerceIn(0, HUES - 1)
            // A strong colour counts for more than a pale or a dark one.
            val w = span
            weight[bin] += w
            sums[bin][0] += r * w
            sums[bin][1] += g * w
            sums[bin][2] += b * w
        }
        if (weight.sum() < pixels.size * 0.02f) return emptyList()
        val found = mutableListOf<Int>()
        for (bin in weight.indices.sortedByDescending { weight[it] }) {
            if (weight[bin] < weight[found.firstOrNull() ?: bin] * 0.08f || weight[bin] <= 0f) break
            // Neighbours on the colour circle look the same.
            if (found.any { val d = kotlin.math.abs(it - bin); min(d, HUES - d) < 2 }) continue
            found += bin
            if (found.size == 3) break
        }
        return found.map { Color(sums[it][0] / weight[it], sums[it][1] / weight[it], sums[it][2] / weight[it]) }
    }

    /** The same colour so deep (or, on the light ground, so pale) that everything written over it can still be read. */
    fun ground(color: Color, dark: Boolean): Color {
        // Steps towards black or white until it fits; the hue stays.
        var c = color
        repeat(40) {
            val l = c.luminance()
            c = if (dark) {
                if (l <= DEEPEST) return c
                lerp(c, Color.Black, 0.08f)
            } else {
                if (l >= PALEST) return c
                lerp(c, Color.White, 0.08f)
            }
        }
        return c
    }

    private const val DEEPEST = 0.036f
    private const val PALEST = 0.62f

    /** Across the blurred copy of a cover. Drawn as large as the screen there is nothing left to see but its light. */
    const val SOFT = 64

    /**
     * A picture as light for the ground: [SOFT] by [SOFT] ARGB pixels, more colourful, blurred, and as a
     * whole so deep (or pale) that text can be read over it, with its darker parts still darker.
     */
    fun soften(pixels: IntArray, dark: Boolean): IntArray {
        val n = SOFT
        val rgb = Array(3) { c -> FloatArray(n * n) { (pixels[it] shr (16 - 8 * c) and 0xFF) / 255f * (pixels[it] ushr 24) / 255f } }
        for (i in 0 until n * n) {
            val grey = 0.3f * rgb[0][i] + 0.59f * rgb[1][i] + 0.11f * rgb[2][i]
            for (c in rgb) c[i] = (grey + (c[i] - grey) * 1.25f).coerceIn(0f, 1f)
        }
        // Three times the mean of the neighbours is close to a true blur.
        for (c in rgb) repeat(3) { mean(c, n, across = true); mean(c, n, across = false) }
        fun at(i: Int, k: Float) = if (dark) Color(rgb[0][i] * k, rgb[1][i] * k, rgb[2][i] * k)
            else Color(1 - (1 - rgb[0][i]) * k, 1 - (1 - rgb[1][i]) * k, 1 - (1 - rgb[2][i]) * k)
        // All of it by the same measure, taken from the parts that stand out most; the rest of those is cut off.
        val order = (0 until n * n).sortedBy { at(it, 1f).luminance() }
        val worst = order[if (dark) (order.size * 0.9f).toInt() else (order.size * 0.1f).toInt()]
        var k = 1f
        while (k > 0.02f && at(worst, k).luminance().let { if (dark) it > DEEPEST else it < PALEST }) k *= 0.96f
        return IntArray(n * n) { ground(at(it, k), dark).toArgb() }
    }

    private fun mean(v: FloatArray, n: Int, across: Boolean) {
        val r = n / 24
        val line = FloatArray(n)
        for (row in 0 until n) {
            fun index(i: Int) = i.coerceIn(0, n - 1).let { if (across) row * n + it else it * n + row }
            for (i in 0 until n) {
                var sum = 0f
                for (d in -r..r) sum += v[index(i + d)]
                line[i] = sum / (2 * r + 1)
            }
            for (i in 0 until n) v[index(i)] = line[i]
        }
    }

    /** What a cover lends the app. */
    fun light(picture: Bitmap, dark: Boolean): CoverLight = runCatching {
        val small = Bitmap.createScaledBitmap(readable(picture), SOFT, SOFT, true)
        val pixels = IntArray(SOFT * SOFT).also { small.getPixels(it, 0, SOFT, 0, 0, SOFT, SOFT) }
        CoverLight(of(picture), Bitmap.createBitmap(soften(pixels, dark), SOFT, SOFT, Bitmap.Config.ARGB_8888).asImageBitmap())
    }.getOrDefault(CoverLight.NONE)

    /** The pixels of a bitmap that lies in the graphics memory cannot be read. */
    private fun readable(picture: Bitmap) =
        if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture

    fun of(picture: Bitmap): List<Color> = runCatching {
        val small = Bitmap.createScaledBitmap(readable(picture), SIDE, SIDE, true)
        IntArray(SIDE * SIDE).also { small.getPixels(it, 0, SIDE, 0, 0, SIDE, SIDE) }
    }.map(::colors).getOrDefault(emptyList())
}

/** Whether the system lets things move: not with "Remove animations" on. */
@Composable
internal fun animationsOn(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
}

/** The light of [picture], worked out beside the main thread. While a new one is looked at, the old one stays. */
@Composable
internal fun coverLight(picture: Bitmap?): CoverLight {
    val dark = LocalGlass.current.dark
    val light by produceState(CoverLight.NONE, picture, dark) {
        value = if (picture == null) CoverLight.NONE else withContext(Dispatchers.Default) { Tint.light(picture, dark) }
    }
    return light
}

/**
 * The ground of the app: the cover of what plays, blurred until only its light is left. Two
 * of it lie over each other and drift apart slowly while something plays ([moving]); otherwise
 * they stand still and cost nothing. Without a cover a soft grey light lies there instead.
 * Whoever has turned animations off in the system gets it without moving.
 */
@Composable
internal fun Ground(light: CoverLight, moving: Boolean, modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val dark = glass.dark
    // Without glass there is one plain colour, and nothing to work out.
    if (glass.flat) {
        Box(modifier.fillMaxSize().background(glass.ground))
        return
    }
    val moves = moving && animationsOn()
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moves) {
        if (moves) while (isActive) {
            // Waits for a picture of the screen first: with the app out of sight or the screen
            // off there is none, and nothing is worked out beside the stream. Then a pause,
            // slow as it is 25 pictures a second are smooth.
            withFrameMillis { time += 0.04f }
            delay(28)
        }
    }
    // [share] of a slow swing; [beat] in seconds.
    fun swing(beat: Float, shift: Float) = sin(time * 2f * PI.toFloat() / beat + shift)
    Box(modifier.fillMaxSize().background(glass.ground)) {
        // With more contrast asked for, the ground is one plain colour.
        Crossfade(light.soft.takeIf { glass.light != glass.ground }, animationSpec = tween(1400), label = "ground") { cover ->
            // A layer of its own, so that its moving draws nothing else anew.
            if (cover == null) Box(Modifier.fillMaxSize().graphicsLayer {}.drawWithCache {
                // Light that falls in from above and is gone halfway down: a room, not a picture.
                val fall = Brush.verticalGradient(0f to glass.sky, 0.5f to lerp(glass.sky, glass.ground, 0.8f), 1f to glass.ground)
                val reach = size.minDimension
                val lights = listOf(Offset(0.72f, 0.04f) to 1.05f, Offset(0.04f, 0.3f) to 0.8f).mapIndexed { i, (at, far) ->
                    val middle = Offset(size.width * at.x, size.height * at.y)
                    val strong = if (i == 0) 0.62f else 0.24f
                    // Eased towards its end, or the eye sees a ring where it stops.
                    middle to Brush.radialGradient(
                        *Array(7) { val out = it / 6f; out to glass.light.copy(alpha = strong * (1f - out) * (1f - out)) }, center = middle, radius = reach * far
                    )
                }
                onDrawBehind {
                    drawRect(fall)
                    lights.forEachIndexed { i, (middle, brush) ->
                        translate(swing(17f + 6 * i, i.toFloat()) * 0.12f * reach, swing(23f + 5 * i, 2f * i) * 0.05f * reach) { drawCircle(brush, reach * 1.05f, middle) }
                    }
                }
            }) else Box(Modifier.fillMaxSize().graphicsLayer {}.drawWithCache {
                // Wider than the screen, so that there is something to drift to.
                val wide = size.width * 1.7f
                val high = size.height * 1.2f
                val roomX = (wide - size.width) / 2
                val roomY = (high - size.height) / 2
                val into = IntSize(wide.toInt(), high.toInt())
                val shade = Brush.verticalGradient(
                    0.45f to glass.ground.copy(alpha = 0f), 1f to glass.ground.copy(alpha = if (dark) 0.55f else 0.35f)
                )
                onDrawBehind {
                    fun lay(x: Float, y: Float, alpha: Float) =
                        drawImage(cover, dstOffset = IntOffset((-roomX + x * roomX).toInt(), (-roomY + y * roomY).toInt()), dstSize = into, alpha = alpha)
                    lay(swing(29f, 0f) * 0.9f, swing(37f, 1f) * 0.9f, 1f)
                    scale(-1f, 1f) { lay(swing(23f, 2f) * 0.9f, swing(31f, 0.5f) * 0.9f, 0.32f) }
                    drawRect(shade)
                }
            })
        }
    }
}
