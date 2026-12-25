package de.tomkainz.sonoslive

import android.os.Build
import androidx.compose.ui.graphics.Brush
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

// The app's menu: the pages lie in an arc around the button. Holding the button
// brings them up, and the finger, still down, slides to one and lets go there. Letting go
// on the button leaves the menu open, to be tapped.

/** A page the menu leads to. */
internal class RadialItem(val page: Page, val label: String, val glyph: @Composable (Color) -> Unit)

internal class RadialMenuState {
    var open by mutableStateOf(false)

    /** The finger is still down from the hold that opened the menu. */
    var held by mutableStateOf(false)

    /** The item the finger points at, or -1. */
    var hover by mutableIntStateOf(-1)

    /** The volume is being dragged on the button. */
    var dragging by mutableStateOf(false)

    /** Opened from a remote control: the items take the focus. */
    var byKey by mutableStateOf(false)

    fun close() {
        open = false
        held = false
        hover = -1
    }
}

internal object Radial {
    /**
     * From the middle of the button to the middle of the outermost items, sideways, and
     * to the topmost ones, upwards. Up to six lie on a true half circle, each with room
     * for its name under it. More would cover one another there, so their arc is higher than wide.
     */
    fun reach(count: Int): Pair<Dp, Dp> = when {
        count <= 6 -> 144.dp to 144.dp
        count > 8 -> 160.dp to 300.dp
        count > 7 -> 150.dp to 232.dp
        else -> 134.dp to 200.dp
    }

    /** Across an item's circle: a little smaller where there are many. */
    fun bubble(count: Int): Dp = if (count > 8) 52.dp else 56.dp

    /** Where item [i] of [count] lies on the arc, in degrees: 180 is left of the button, 90 above it, 0 right of it. */
    fun angle(i: Int, count: Int): Float = if (count <= 1) 90f else 180f - i * 180f / (count - 1)

    /**
     * The item a finger points at that is [dx] right of and [dy] below the middle of the
     * button, or -1: on the button itself, far beyond the items, or clearly under them.
     * [reachX] and [reachY] are the arc's reach sideways and upwards.
     */
    fun pick(dx: Float, dy: Float, reachX: Float, reachY: Float, count: Int): Int {
        // Measured in reaches, the arc is a half circle of radius 1.
        val x = dx / reachX
        val y = dy / reachY
        val distance = hypot(x, y)
        if (count <= 0 || distance < 0.4f || distance > 1.8f) return -1
        var degrees = Math.toDegrees(atan2(-y, x).toDouble()).toFloat()
        // Below the button on the left comes out as -180 to -90: count on from 180 instead.
        if (degrees < -90f) degrees += 360f
        // A little under the level of the button still means the outermost items.
        if (degrees < -25f || degrees > 205f) return -1
        if (count == 1) return 0
        val step = 180f / (count - 1)
        return ((180f - degrees.coerceIn(0f, 180f)) / step).roundToInt().coerceIn(0, count - 1)
    }
}

/** How far the middle of the button is above the lower edge of the page (without the system's bar). */
internal val BUTTON_MIDDLE = 64.dp
private val MENU_GLASS = listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.14f))
private val CELL_WIDTH = 76.dp
private val CELL_HEIGHT = 80.dp

@Composable
internal fun RadialMenu(state: RadialMenuState, items: List<RadialItem>, current: Page, onGo: (Page) -> Unit) {
    val out by animateFloatAsState(if (state.open) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = 420f), label = "out")
    val fade by animateFloatAsState(if (state.open) 1f else 0f, tween(160), label = "fade")
    if (!state.open && fade <= 0.01f) return
    BackHandler(state.open) { state.close() }
    val (reachX, reachY) = Radial.reach(items.size)
    val bubble = Radial.bubble(items.size)
    val first = remember { FocusRequester() }
    // Of glass, it lies on the dark in either look and so always looks the same. Without glass it
    // is a page of its own in the colours of the others, and nothing of the page behind is seen.
    val own = LocalGlass.current
    val flat = own.flat
    val glass = if (flat) own else DarkGlass
    LaunchedEffect(state.open, state.byKey) { if (state.open && state.byKey) runCatching { first.requestFocus() } }
    Box(
        Modifier
            .fillMaxSize()
            // As long as the menu is open, a remote control stays in it.
            .focusProperties { onExit = { if (state.open) cancelFocusChange() } }
            .focusGroup()
            // Since Android 12 the page behind it is out of focus as well and need not be as dark.
            .background((if (flat) own.ground else Color(0xFF0E0F11)).copy(alpha = (if (flat) 1f else if (Build.VERSION.SDK_INT >= 31) 0.8f else 0.9f) * fade.coerceIn(0f, 1f)))
            // The finger has let go: a tap beside the items closes the menu. While it is still
            // down, the button follows it and nothing here must take the touch.
            .then(if (state.open && !state.held) Modifier.pointerInput(Unit) { detectTapGestures { state.close() } } else Modifier)
            .navigationBarsPadding()
    ) {
        // Above the items, where the hand does not cover it: what the finger points at.
        val pointed = items.getOrNull(state.hover)
        Text(
            pointed?.label ?: stringResource(R.string.radial_hint),
            style = (if (pointed != null) MaterialTheme.typography.headlineLarge to 38.dp else MaterialTheme.typography.titleMedium to 19.dp)
                .let { (type, most) -> type.copy(fontSize = capped(type.fontSize, most), lineHeight = TextUnit.Unspecified) },
            color = glass.onButton.copy(alpha = if (pointed != null) 1f else 0.8f), textAlign = TextAlign.Center, maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -(BUTTON_MIDDLE + reachY + bubble / 2 + 28.dp))
                .graphicsLayer { alpha = fade.coerceIn(0f, 1f) }
        )
        items.forEachIndexed { i, item ->
            val radians = Math.toRadians(Radial.angle(i, items.size).toDouble())
            val pointedAt = i == state.hover
            val here = item.page == current
            val grow by animateFloatAsState(if (pointedAt) 1.24f else 1f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "grow")
            val ink = if (pointedAt) glass.onButtonOn else glass.onButton
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    // The bubble's middle on the arc; the items come out of the button.
                    .offset(
                        x = reachX * (cos(radians) * out).toFloat(),
                        y = -(BUTTON_MIDDLE - (CELL_HEIGHT - bubble / 2)) - reachY * (sin(radians) * out).toFloat()
                    )
                    .size(CELL_WIDTH, CELL_HEIGHT)
                    .graphicsLayer { alpha = fade.coerceIn(0f, 1f) }
                    .then(if (here || (i == 0 && items.none { it.page == current })) Modifier.focusRequester(first) else Modifier)
                    // Not clipped: the item the finger points at grows beyond its cell.
                    // With a remote control, the item in focus looks like the one a finger points at.
                    .onFocusChanged { if (state.byKey && state.open && it.isFocused) state.hover = i }
                    .clickable(remember { MutableInteractionSource() }, if (state.byKey) null else LocalIndication.current, enabled = state.open && !state.held, role = Role.Button) {
                        state.close()
                        onGo(item.page)
                    }
                    .semantics(mergeDescendants = true) { contentDescription = item.label },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier
                        .size(bubble)
                        .graphicsLayer { scaleX = grow; scaleY = grow }
                        .background(Brush.linearGradient(if (pointedAt) glass.buttonOn else if (flat) glass.button else MENU_GLASS), CircleShape)
                        // No colour to tell by: the page that is open has a ring.
                        .then(when {
                            pointedAt -> Modifier
                            here -> Modifier.border(2.dp, glass.onButton, CircleShape)
                            flat -> Modifier
                            else -> Modifier.border(1.dp, Brush.linearGradient(DarkGlass.edge), CircleShape)
                        }),
                    contentAlignment = Alignment.Center
                ) { item.glyph(ink) }
                Text(
                    item.label, color = glass.onButton.copy(alpha = 0.9f), maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = capped(11.sp, 13.dp), lineHeight = TextUnit.Unspecified),
                    fontWeight = if (here || pointedAt) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.padding(top = 5.dp).wrapContentWidth(unbounded = true)
                )
            }
        }
    }
}
