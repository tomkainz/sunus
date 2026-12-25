package de.tomkainz.sonoslive

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.runtime.getValue
import android.os.Build
import android.content.Context
import android.app.UiModeManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.remember
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.launch

// Black and white, with a few cool greys between them. Fixed rather than taken from the
// wallpaper. Nothing is told by colour: what is chosen or switched on is the lit or heavy
// one. Only errors keep their red. The panes themselves are drawn by Glass.kt; these are
// the colours of what is written on them and of the parts that Material draws.
private val Light = lightColorScheme(
    primary = Color(0xFF1D1F22),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9DDE2),
    onPrimaryContainer = Color(0xFF17181A),
    secondary = Color(0xFF1D1F22),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD9DDE2),
    onSecondaryContainer = Color(0xFF17181A),
    tertiary = Color(0xFF1D1F22),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFE0E4E9),
    onBackground = Color(0xFF17181A),
    surface = Color(0xFFE0E4E9),
    onSurface = Color(0xFF17181A),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD9DDE2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F3F5),
    surfaceContainer = Color(0xFFF7F8FA),
    surfaceContainerHigh = Color(0xFFF7F8FA),
    surfaceContainerHighest = Color(0x1F20262E),
    surfaceVariant = Color(0xFFD9DDE2),
    onSurfaceVariant = Color(0xFF505359),
    outline = Color(0x8020262E),
    outlineVariant = Color(0x1A20262E),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFF6F7F9),
    onPrimary = Color(0xFF17181A),
    primaryContainer = Color(0xFF4A4E54),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFF6F7F9),
    onSecondary = Color(0xFF17181A),
    secondaryContainer = Color(0xFF3C3F44),
    onSecondaryContainer = Color(0xFFFFFFFF),
    tertiary = Color(0xFFF6F7F9),
    onTertiary = Color(0xFF17181A),
    background = Color(0xFF0B0C0E),
    onBackground = Color(0xFFF6F7F9),
    surface = Color(0xFF0B0C0E),
    onSurface = Color(0xFFF6F7F9),
    surfaceBright = Color(0xFF4A4E54),
    surfaceDim = Color(0xFF131416),
    surfaceContainerLowest = Color(0xFF131416),
    surfaceContainerLow = Color(0xFF222427),
    surfaceContainer = Color(0xFF36393E),
    surfaceContainerHigh = Color(0xFF303338),
    surfaceContainerHighest = Color(0x33FFFFFF),
    surfaceVariant = Color(0xFF3C3F44),
    onSurfaceVariant = Color(0xFFBCC1C9),
    outline = Color(0x8CFFFFFF),
    outlineVariant = Color(0x1CFFFFFF),
    error = Color(0xFFF09A8E),
    onError = Color(0xFF3B0906)
)

/** The same schemes without the cool tint, for black and white. */
private val PlainLight = Light.copy(
    primary = Color.Black, onBackground = Color.Black, onSurface = Color.Black, background = Color.White, surface = Color.White,
    onSurfaceVariant = Color(0xFF5A5A5E), secondary = Color.Black, tertiary = Color.Black,
    surfaceContainer = Color(0xFFF0F0F2), surfaceContainerHigh = Color(0xFFF0F0F2), surfaceContainerLow = Color(0xFFF6F6F7),
    surfaceContainerHighest = Color(0x21000000), outline = Color(0x80000000), outlineVariant = Color(0x24000000)
)

private val PlainDark = Dark.copy(
    primary = Color.White, onPrimary = Color.Black, onBackground = Color.White, onSurface = Color.White, background = Color.Black, surface = Color.Black,
    onSurfaceVariant = Color(0xFFB4B4B9), secondary = Color.White, tertiary = Color.White,
    surfaceBright = Color(0xFF48484A), surfaceContainer = Color(0xFF2A2A2C), surfaceContainerHigh = Color(0xFF2A2A2C), surfaceContainerLow = Color(0xFF1C1C1E)
)

/** The display of the old player: ink on a greenish grey, or shining on black. */
private val RetroLight = Light.copy(
    primary = LcdInk, onPrimary = LcdLight, primaryContainer = LcdInk, onPrimaryContainer = LcdLight,
    secondary = LcdInk, onSecondary = LcdLight, secondaryContainer = LcdInk, onSecondaryContainer = LcdLight, tertiary = LcdInk, onTertiary = LcdLight,
    background = LcdLight, onBackground = LcdInk, surface = LcdLight, onSurface = LcdInk, onSurfaceVariant = Color(0xFF39443E),
    surfaceBright = LcdLight, surfaceDim = LcdLight, surfaceContainerLowest = LcdLight, surfaceContainerLow = LcdLight, surfaceContainer = LcdLight,
    surfaceContainerHigh = LcdLight, surfaceContainerHighest = LcdInk.copy(alpha = 0.2f), surfaceVariant = LcdLight,
    outline = LcdInk, outlineVariant = LcdInk.copy(alpha = 0.6f), error = Color(0xFF7A1510), onError = LcdLight
)

private val RetroDark = Dark.copy(
    primary = LcdGlow, onPrimary = LcdDark, primaryContainer = LcdGlow, onPrimaryContainer = LcdDark,
    secondary = LcdGlow, onSecondary = LcdDark, secondaryContainer = LcdGlow, onSecondaryContainer = LcdDark, tertiary = LcdGlow, onTertiary = LcdDark,
    background = LcdDark, onBackground = LcdGlow, surface = LcdDark, onSurface = LcdGlow, onSurfaceVariant = Color(0xFFA3B7A9),
    surfaceBright = LcdDark, surfaceDim = LcdDark, surfaceContainerLowest = LcdDark, surfaceContainerLow = LcdDark, surfaceContainer = LcdDark,
    surfaceContainerHigh = LcdDark, surfaceContainerHighest = LcdGlow.copy(alpha = 0.22f), surfaceVariant = LcdDark,
    outline = LcdGlow, outlineVariant = LcdGlow.copy(alpha = 0.6f)
)

/** Inter, cut for small text and for headings. Characters it lacks come from the phone's own fonts. */
@OptIn(ExperimentalTextApi::class)
private fun inter(cut: Float) = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
    Font(R.font.inter, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight), FontVariation.Setting("opsz", cut)))
})

private val TextFace = inter(14f)
internal val DisplayFace = inter(28f)

/** Jersey 10, in dots like the display of an old player. It has one weight, which also stands for the heavier ones: made heavy, it would blur. */
internal val RetroFace = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { Font(R.font.jersey, it) })

// Few sizes, hierarchy from weight and brightness. The styles Material's own parts use get the same face.
private fun typography(text: FontFamily, display: FontFamily) = Typography().run {
    copy(
        headlineLarge = TextStyle(fontFamily = display, fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        headlineMedium = TextStyle(fontFamily = display, fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = TextStyle(fontFamily = display, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleMedium = TextStyle(fontFamily = text, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp),
        bodyMedium = TextStyle(fontFamily = text, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.1).sp),
        titleSmall = TextStyle(fontFamily = text, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp),
        labelSmall = TextStyle(fontFamily = text, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(fontFamily = text, letterSpacing = (-0.1).sp),
        bodySmall = bodySmall.copy(fontFamily = text, letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(fontFamily = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        labelMedium = labelMedium.copy(fontFamily = text, letterSpacing = 0.sp)
    )
}

private val AppTypography = typography(TextFace, DisplayFace)
private val RetroTypography = typography(RetroFace, RetroFace)

/** Dark is how the app is meant to look; whoever wants it light, or as the phone is, can say so in the settings. */
enum class Look { DARK, LIGHT, SYSTEM }

/**
 * What the app is made of: glass over the cover's light, plain black and white with the apps'
 * icons in their own colours, or a music player as they once were, with its display and its wheel.
 */
enum class Skin { GLASS, PLAIN, RETRO }

internal val Skin.title get() = when (this) {
    Skin.GLASS -> R.string.skin_glass
    Skin.PLAIN -> R.string.skin_plain
    Skin.RETRO -> R.string.skin_retro
}

internal val Look.title get() = when (this) {
    Look.DARK -> R.string.look_dark
    Look.LIGHT -> R.string.look_light
    Look.SYSTEM -> R.string.look_system
}

/** Tells the system too (since Android 12), for the splash screen and the bars. */
internal fun Look.tellSystem(context: Context) {
    if (Build.VERSION.SDK_INT >= 31) context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
        when (this) {
            Look.DARK -> UiModeManager.MODE_NIGHT_YES
            Look.LIGHT -> UiModeManager.MODE_NIGHT_NO
            Look.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }
    )
}

@Composable
internal fun looksDark(): Boolean {
    val look by AppState.look.collectAsStateWithLifecycle()
    return when (look) {
        Look.DARK -> true
        Look.LIGHT -> false
        Look.SYSTEM -> isSystemInDarkTheme()
    }
}

/**
 * What shows a touch, and for a remote control or a keyboard where one is: a clear ring,
 * since the pale veil that comes with the ripple cannot be told from across a room. With a
 * finger nothing has the focus, so on a phone it never shows.
 */
private data class FocusRing(private val ripple: IndicationNodeFactory, private val ring: Color, private val rim: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : DelegatingNode() {
        init {
            delegate(RingNode(interactionSource, ring, rim))
            delegate(ripple.create(interactionSource))
        }
    }
}

private class RingNode(private val source: InteractionSource, private val ring: Color, private val rim: Color) : Modifier.Node(), DrawModifierNode {
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect {
                val now = when (it) {
                    is FocusInteraction.Focus -> true
                    is FocusInteraction.Unfocus -> false
                    else -> focused
                }
                if (now != focused) {
                    focused = now
                    invalidateDraw()
                }
            }
        }
    }

    /** Only the ring: the content is drawn by the ripple beside this. */
    override fun ContentDrawScope.draw() {
        if (!focused) return
        // Round things get a round ring, rows one with the corners of a row.
        val square = abs(size.width - size.height) < 1.dp.toPx() && size.width <= 100.dp.toPx()
        val round = if (square || (size.minDimension <= 80.dp.toPx() && size.height <= 64.dp.toPx())) size.minDimension / 2 else 20.dp.toPx()
        fun line(inset: Float, width: Float, color: Color) = drawRoundRect(
            color, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset),
            CornerRadius((round - inset).coerceAtLeast(0f)), Stroke(width)
        )
        // Two lines, so that it shows on black and on white.
        line(1.5.dp.toPx(), 3.dp.toPx(), ring)
        line(4.dp.toPx(), 2.dp.toPx(), rim)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SonosLiveTheme(content: @Composable () -> Unit) {
    val dark = looksDark()
    val context = LocalContext.current
    val contrast = remember(LocalConfiguration.current) { wantsContrast(context) }
    val skin by AppState.skin.collectAsStateWithLifecycle()
    val base = when (skin) {
        Skin.GLASS -> if (dark) Dark else Light
        Skin.PLAIN -> if (dark) PlainDark else PlainLight
        Skin.RETRO -> if (dark) RetroDark else RetroLight
    }
    val scheme = if (contrast) base.copy(onSurfaceVariant = base.onSurface, outlineVariant = base.outline) else base
    val glass = when (skin) {
        Skin.GLASS -> if (dark) DarkGlass else LightGlass
        Skin.PLAIN -> if (dark) DarkFlat else LightFlat
        Skin.RETRO -> if (dark) DarkLcd else LightLcd
    }.let { if (contrast) it.plain(dark) else it }
    MaterialTheme(colorScheme = scheme, typography = if (skin == Skin.RETRO) RetroTypography else AppTypography) {
        CompositionLocalProvider(
            LocalGlass provides glass,
            // What lies on the page itself, outside of any card: without this, touches on it would be drawn in black.
            LocalContentColor provides scheme.onBackground,
            LocalIndication provides FocusRing(ripple(), scheme.primary, scheme.background),
            // Buttons and switches bring their own ripple; its veil is made strong enough to see.
            LocalRippleConfiguration provides RippleConfiguration(rippleAlpha = RippleAlpha(0.16f, 0.3f, 0.08f, 0.1f)),
            content = content
        )
    }
}
