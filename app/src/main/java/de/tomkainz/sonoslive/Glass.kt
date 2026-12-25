package de.tomkainz.sonoslive

import androidx.compose.runtime.remember
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.platform.LocalDensity
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// The look: clear glass over the blurred cover of what plays, or over a dark, softly lit ground.
// The glass itself has no colour. What is chosen or on is the pane that is filled with light.

/** Everything the glass is made of. [fill] and [edge] run from the top down: the light comes from above. */
@Immutable
internal class Glass(
    /** The ground, and the light that lies on it. */
    val ground: Color, val light: Color,
    val fill: List<Color>, val edge: List<Color>,
    /** What is chosen or on, and what is written on that. */
    val lit: List<Color>, val litEdge: List<Color>, val onLit: Color,
    /** Solid, for what lies over other content: there glass would let that shine through the text. */
    val solid: List<Color>,
    /** The round button: at rest, and while the stream runs. */
    val button: List<Color>, val onButton: Color, val buttonOn: List<Color>, val onButtonOn: Color,
    /** The light around the button. */
    val glow: Color,
    /** The empty part of a bar that fills up. */
    val track: Color,
    /** No glass at all: plain areas without edge, blur or light, and nothing takes on the cover's colour. */
    val flat: Boolean = false,
    /** A display made of dots: everything has corners and a line around it. */
    val square: Boolean = false,
    /** What controls lie in, a little deeper than the pane around them: the track of a choice, a field to type in. */
    val well: Color = track,
    /** More contrast was asked for: every part has a plain line around it. */
    val framed: Boolean = false,
    /** The ground at the very top, where the light falls in. */
    val sky: Color = ground
)

internal val DarkGlass = Glass(
    ground = Color(0xFF0B0C0E), light = Color(0xFF3A4048), sky = Color(0xFF1E2126),
    fill = listOf(Color.White.copy(alpha = 0.125f), Color.White.copy(alpha = 0.075f)),
    edge = listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.12f)),
    lit = listOf(Color(0xFFF4F5F7), Color(0xFFDCDFE4)),
    litEdge = listOf(Color.White, Color.White.copy(alpha = 0.3f)),
    onLit = Color(0xFF17181A),
    solid = listOf(Color(0xFF34373D), Color(0xFF25282C)),
    button = listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.11f)), onButton = Color.White,
    buttonOn = listOf(Color(0xFFFFFFFF), Color(0xFFD3D8DE)), onButtonOn = Color(0xFF17181A),
    glow = Color(0xFFC9D6E6), track = Color.White.copy(alpha = 0.15f), well = Color.Black.copy(alpha = 0.28f)
)

internal val LightGlass = Glass(
    ground = Color(0xFFE0E4E9), light = Color(0xFFFFFFFF), sky = Color(0xFFF3F5F7),
    fill = listOf(Color.White.copy(alpha = 0.86f), Color.White.copy(alpha = 0.66f)),
    edge = listOf(Color.White, Color.White.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.11f)),
    lit = listOf(Color(0xFF34373C), Color(0xFF1D1F22)),
    litEdge = listOf(Color.White.copy(alpha = 0.4f), Color.Transparent),
    onLit = Color.White,
    solid = listOf(Color(0xFFFFFFFF), Color(0xFFEFF1F4)),
    button = listOf(Color.White.copy(alpha = 0.92f), Color.White.copy(alpha = 0.62f)), onButton = Color(0xFF17181A),
    buttonOn = listOf(Color(0xFF2A2C30), Color(0xFF111214)), onButtonOn = Color.White,
    glow = Color(0xFF6C7785), track = Color.Black.copy(alpha = 0.10f), well = Color.Black.copy(alpha = 0.07f)
)

/** Black and white. The areas are thin veils over one colour, so that what lies on a card still stands out from it. */
internal val DarkFlat = Glass(
    ground = Color.Black, light = Color.Black,
    fill = flat(Color.White.copy(alpha = 0.12f)), edge = flat(Color.Transparent),
    lit = flat(Color.White), litEdge = flat(Color.Transparent), onLit = Color.Black,
    solid = flat(Color(0xFF2A2A2C)),
    button = flat(Color.White.copy(alpha = 0.18f)), onButton = Color.White,
    buttonOn = flat(Color.White), onButtonOn = Color.Black,
    glow = Color.Transparent, track = Color.White.copy(alpha = 0.2f), flat = true, well = Color.White.copy(alpha = 0.10f)
)

internal val LightFlat = Glass(
    ground = Color.White, light = Color.White,
    fill = flat(Color.Black.copy(alpha = 0.055f)), edge = flat(Color.Transparent),
    lit = flat(Color.Black), litEdge = flat(Color.Transparent), onLit = Color.White,
    solid = flat(Color(0xFFEDEDEF)),
    button = flat(Color.Black.copy(alpha = 0.08f)), onButton = Color.Black,
    buttonOn = flat(Color.Black), onButtonOn = Color.White,
    glow = Color.Transparent, track = Color.Black.copy(alpha = 0.13f), flat = true, well = Color.Black.copy(alpha = 0.07f)
)

private fun flat(color: Color) = listOf(color, color)

internal val LcdLight = Color(0xFFC3CFC2)
internal val LcdInk = Color(0xFF17201B)
internal val LcdDark = Color(0xFF131A16)
internal val LcdGlow = Color(0xFFC2D8C7)

/** The display of the old player, in its one colour. */
internal val LightLcd = lcd(LcdLight, LcdInk)
internal val DarkLcd = lcd(LcdDark, LcdGlow)

private fun lcd(ground: Color, ink: Color) = Glass(
    ground = ground, light = ground, fill = flat(Color.Transparent), edge = flat(ink),
    lit = flat(ink), litEdge = flat(ink), onLit = ground, solid = flat(ground),
    button = flat(ground), onButton = ink, buttonOn = flat(ink), onButtonOn = ground,
    glow = Color.Transparent, track = ink.copy(alpha = 0.2f), flat = true, square = true, well = ink.copy(alpha = 0.12f)
)

private val CORNERS = RoundedCornerShape(4.dp)

/** This shape, or on a display of dots the one with corners. */
@Composable
internal fun Shape.here(): Shape = if (LocalGlass.current.square) CORNERS else this

internal val Glass.dark: Boolean get() = ground.luminance() < 0.5f

/** For those who have asked the system for more contrast: nothing shines through, and every edge is plain. */
internal fun Glass.plain(dark: Boolean): Glass {
    val line = if (dark) Color(0xFFB9BDC3) else Color(0xFF55585D)
    val face = if (dark) Color(0xFF26282B) else Color.White
    return Glass(
        ground, ground, listOf(face, face), listOf(line, line),
        if (dark) listOf(Color.White, Color.White) else listOf(Color.Black, Color.Black), listOf(line, line), if (dark) Color.Black else Color.White,
        listOf(face, face), listOf(face, face), onButton, buttonOn, onButtonOn, glow, if (dark) Color(0xFF3C4046) else Color(0xFFD9DCE1), flat, square,
        well = if (dark) Color(0xFF3C4046) else Color(0xFFD9DCE1), framed = true
    )
}

/** The system's setting for contrast, since Android 14: 0 is the normal one, 1 the highest. */
internal fun wantsContrast(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 34 && (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= 0.5f

internal val LocalGlass = staticCompositionLocalOf { DarkGlass }

/** A pane of glass. [lit]: what it stands for is chosen or on. */
@Composable
internal fun Modifier.glass(shape: Shape, lit: Boolean = false): Modifier {
    val g = LocalGlass.current
    val form = shape.here()
    return clip(form).background(Brush.verticalGradient(if (lit) g.lit else g.fill))
        .border(if (g.square) 1.5.dp else 1.dp, Brush.verticalGradient(if (lit) g.litEdge else g.edge), form)
}

/** A round button that does the main thing: brighter than a pane, as if lit from above. */
@Composable
internal fun Modifier.buttonGlass(): Modifier = buttonGlass(LocalGlass.current)

internal fun Modifier.buttonGlass(g: Glass): Modifier =
    clip(CircleShape).background(Brush.verticalGradient(g.button)).border(1.dp, Brush.verticalGradient(g.edge), CircleShape)

/** The same, but nothing shows through: for what lies over the page. */
@Composable
internal fun Modifier.solidGlass(shape: Shape): Modifier {
    val g = LocalGlass.current
    val form = shape.here()
    return clip(form).background(Brush.verticalGradient(g.solid)).border(1.dp, Brush.verticalGradient(g.edge), form)
}

@Composable
internal fun GlassCard(modifier: Modifier = Modifier, shape: Shape = ROW, solid: Boolean = false, content: @Composable () -> Unit) {
    Box(if (solid) modifier.solidGlass(shape) else modifier.glass(shape), propagateMinConstraints = true) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}

/** Room at the end of a page, so that its last thing can be scrolled clear of the button. */
internal val DISSOLVE = 126.dp

/** Above the system's bar: here a page begins to dissolve downwards, and here it is gone. */
private val FADE_FROM = 92.dp
private val FADE_TO = 28.dp
private val HINT_ROOM = 112.dp

/** Around the middle of the button: so far nothing of the page is seen, and from here on all of it. */
private val CLEAR = 45.dp
private val CLEAR_OVER = 80.dp

/**
 * Lets what scrolls dissolve at the edges and around the button instead of painting a bar
 * over it: the ground is not one colour, so nothing could be painted that would match, and
 * through the button's glass only the ground shines. [top] says how much at the top, 0 to 1.
 * Until the hint above the button is gone (see PowerButton) it begins higher up. The keyboard covers the button, so above it nothing has to make way.
 */
@Composable
internal fun Modifier.dissolves(top: () -> Float): Modifier {
    val menuFound by AppState.menuFound.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val bar = WindowInsets.navigationBars
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val above = 44.dp.toPx()
        val fade = top().coerceIn(0f, 1f)
        // Eased, not straight: where a straight fade begins, the eye sees a line.
        if (fade > 0f) drawRect(
            Brush.verticalGradient(
                *Array(5) { val at = it / 4f; at to Color.Black.copy(alpha = 1f - fade * (1f - at * at)) }, startY = 0f, endY = above
            ),
            size = size.copy(height = above), blendMode = BlendMode.DstIn
        )
        val floor = size.height - (bar.getBottom(density) - keyboard.getBottom(density))
        val up = if (menuFound) 0f else HINT_ROOM.toPx()
        val begins = floor - FADE_FROM.toPx() - up
        if (begins in 0f..size.height) drawRect(
            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), begins, floor - FADE_TO.toPx() - up),
            topLeft = Offset(0f, begins), size = size.copy(height = size.height - begins), blendMode = BlendMode.DstIn
        )
        val button = Offset(size.width / 2, floor - BUTTON_MIDDLE.toPx())
        val far = CLEAR_OVER.toPx()
        if (button.y - far < size.height) drawCircle(
            Brush.radialGradient(0f to Color.Black, CLEAR / CLEAR_OVER to Color.Black, 1f to Color.Transparent, center = button, radius = far),
            far, button, blendMode = BlendMode.DstOut
        )
    }
}

/**
 * With a remote control or a keyboard, what has the focus is scrolled clear of the button and
 * of where the page dissolves. Otherwise it would be chosen without being seen, and from under
 * the button no key leads to the button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ClearOfButton(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val bar = WindowInsets.navigationBars
    val spec = remember(density) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = with(density) {
                val top = 24.dp.toPx()
                // The keyboard covers the button.
                val below = if (keyboard.getBottom(density) > 0) top else DISSOLVE.toPx() + bar.getBottom(density)
                val bottom = containerSize - below
                when {
                    offset < top || size > bottom - top -> offset - top
                    offset + size > bottom -> offset + size - bottom
                    else -> 0f
                }
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** Free room left and right of every page. */
internal val MARGIN = 22.dp

/**
 * A row that scrolls sideways runs out to the edges of the screen. Without this it would end
 * at the page's margin, and what scrolls by would be cut off there as if by a frame.
 */
internal fun Modifier.sideways(state: ScrollState): Modifier = layout { measurable, constraints ->
    val room = MARGIN.roundToPx()
    val placed = measurable.measure(constraints.offset(horizontal = 2 * room))
    layout((placed.width - 2 * room).coerceAtLeast(0), placed.height) { placed.place(-room, 0) }
}.horizontalScroll(state).padding(horizontal = MARGIN)

/** How far the page has to be scrolled until it dissolves at the top in full. */
internal const val TOP_FADE_PX = 60f
