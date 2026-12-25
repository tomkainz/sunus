package de.tomkainz.sonoslive

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.focusGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

// Parts that several pages share: the slider, the volume, rows of tabs, and signs.

/**
 * The app's slider: a line with a round knob, or with [amount] a thick bar that fills up and has
 * its amount written in it, for the volume. While the finger holds it, it shows where the finger is, whatever the speaker
 * says in the meantime. From a remote control left and right move it by [step]; up and
 * down are left alone, so that they lead on to the next control.
 */
@Composable
internal fun LevelSlider(
    value: Int, label: String, modifier: Modifier = Modifier, range: IntRange = 0..100, step: Int = 2, dimmed: Boolean = false,
    amount: ((Int) -> String)? = null, onChange: (Int) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val report by rememberUpdatedState(onChange)
    val now by rememberUpdatedState(value)
    var held by remember { mutableStateOf<Int?>(null) }
    var focused by remember { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val grown by animateFloatAsState(if (held != null) 1f else 0f, label = "grown")
    val glass = LocalGlass.current
    val measurer = rememberTextMeasurer()
    // The bar does not grow with the system's letters, so neither may the number in it beyond a point.
    val numberSize = with(LocalDensity.current) { minOf(13.sp.toPx(), 17.dp.toPx()).toSp() }
    val number = MaterialTheme.typography.labelSmall.copy(fontSize = numberSize, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val span = (range.last - range.first).coerceAtLeast(1)
    val bar = amount != null

    fun set(v: Int) {
        val to = v.coerceIn(range)
        if (to != (held ?: now)) report(to)
    }
    Canvas(
        modifier
            .height(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                val by = when (event.key) {
                    Key.DirectionRight -> if (rtl) -step else step
                    Key.DirectionLeft -> if (rtl) step else -step
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) set(now + by)
                true
            }
            .focusable()
            .pointerInput(range, rtl) {
                val edge = (if (bar) BAR / 2 else KNOB_ROOM).toPx()
                fun at(x: Float): Int {
                    val share = ((x - edge) / (size.width - 2 * edge).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    return range.first + ((if (rtl) 1 - share else share) * span).roundToInt()
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun move(x: Float) {
                        val to = at(x)
                        if (to != held) {
                            set(to)
                            held = to
                        }
                    }
                    try {
                        // Sideways it is meant for the slider; up or down the page scrolls and nothing changes.
                        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                            change.consume()
                            move(change.position.x)
                        }
                        if (drag != null) {
                            horizontalDrag(drag.id) {
                                it.consume()
                                move(it.position.x)
                            }
                        } else {
                            // Let go without having moved: a tap. Taken over by the page: not.
                            val last = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (last != null && !last.pressed && !last.isConsumed) move(last.position.x)
                        }
                    } finally {
                        held = null
                    }
                }
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat())
                setProgress { set(it.roundToInt()); true }
            }
    ) {
        val share = (((held ?: value) - range.first) / span.toFloat()).coerceIn(0f, 1f)
        if (amount != null) {
            val high = (BAR + 4.dp * grown).toPx()
            val box = Rect(0f, center.y - high / 2, size.width, center.y + high / 2)
            val round = CornerRadius(high / 2)
            val outline = Path().apply { addRoundRect(RoundRect(box, round)) }
            // Round at its end as well, with the finger in the middle of that.
            val filled = if (share == 0f) 0f else high + (size.width - high) * share
            if (focused) drawRoundRect(c.primary, box.topLeft - Offset(4.dp.toPx(), 4.dp.toPx()),
                Size(box.width + 8.dp.toPx(), box.height + 8.dp.toPx()), CornerRadius(high / 2 + 4.dp.toPx()), style = Stroke(3.dp.toPx()))
            clipPath(outline) {
                drawRect(glass.track, box.topLeft, box.size)
                drawRoundRect(Brush.linearGradient(glass.lit), Offset(if (rtl) size.width - filled else 0f, box.top), Size(filled, box.height), round, if (dimmed) 0.45f else 1f)
            }
            val text = measurer.measure(amount(held ?: value), number)
            val gap = 11.dp.toPx()
            // In the filled part if it has the room, otherwise behind it.
            val inside = filled > text.size.width + gap * 1.8f
            val along = if (inside) filled - gap - text.size.width else filled + gap
            drawText(text, if (inside && !dimmed) glass.onLit.copy(alpha = 0.78f) else c.onSurface,
                Offset(if (rtl) size.width - along - text.size.width else along, center.y - text.size.height / 2f))
            return@Canvas
        }
        val edge = KNOB_ROOM.toPx()
        val y = center.y
        val from = edge
        val to = size.width - edge
        val x = from + (to - from) * (if (rtl) 1 - share else share)
        val ink = if (dimmed) c.onSurfaceVariant else c.primary
        drawLine(c.surfaceContainerHighest, Offset(from, y), Offset(to, y), LINE.toPx(), StrokeCap.Round)
        drawLine(ink, Offset(if (rtl) to else from, y), Offset(x, y), LINE.toPx(), StrokeCap.Round)
        if (focused) drawCircle(c.primary, 17.dp.toPx(), Offset(x, y), style = Stroke(3.dp.toPx()))
        drawCircle(ink, (9.dp + 3.dp * grown).toPx(), Offset(x, y))
    }
}

private val KNOB_ROOM = 12.dp
private val LINE = 4.dp

/** How thick the volume is. */
private val BAR = 26.dp

/** A volume, its number in the bar. [name] stands above it where there are several. */
@Composable
internal fun VolumeLine(
    name: String?, volume: Int, label: String, modifier: Modifier = Modifier, dimmed: Boolean = false, range: IntRange = 0..100,
    onChange: (Int) -> Unit
) {
    Column(modifier) {
        if (name != null) {
            Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
        }
        LevelSlider(volume, label, Modifier.fillMaxWidth(), range, dimmed = dimmed, amount = { "$it%" }, onChange = onChange)
    }
}

/**
 * The volume of what plays. With one speaker it is that speaker's; with several, one slider
 * moves them all and keeps their balance, and the arrow shows each of them.
 */
@Composable
internal fun VolumeControls(volume: Int, muted: Boolean, onSetVolume: (Int) -> Unit, modifier: Modifier = Modifier) {
    val members by GroupVolume.members.collectAsStateWithLifecycle(emptyList())
    val known = members.filter { it.volume != null }
    val group = known.size > 1
    var open by rememberSaveable { mutableStateOf(false) }
    val muteLabel = stringResource(if (muted) R.string.volume_unmute else R.string.volume_mute)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconSpot(
                onClick = { AppState.setMuted(!muted) },
                modifier = Modifier.semantics { contentDescription = muteLabel }
            ) { VolumeGlyph(muted) }
            val shown = if (group) GroupVolume.level(known.mapNotNull { it.volume }) ?: volume else volume
            VolumeLine(
                null, shown, stringResource(if (group) R.string.volume_all else R.string.volume), Modifier.weight(1f), dimmed = muted
            ) { if (group) GroupVolume.setAll(known, it) else onSetVolume(it) }
            if (group) {
                val turn by animateFloatAsState(if (open) 180f else 0f, label = "each")
                val each = stringResource(if (open) R.string.volume_each_hide else R.string.volume_each)
                IconSpot(onClick = { open = !open }, modifier = Modifier.semantics { contentDescription = each }) {
                    ChevronGlyph(Modifier.rotate(turn))
                }
            } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                // Only the other end of the bar, nothing to tap.
                Symbol(Sign.LOUD, MaterialTheme.colorScheme.onSurfaceVariant, 22.dp)
            }
        }
        AnimatedVisibility(open && group, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 48.dp, top = 2.dp, end = 48.dp)) {
                known.forEach { member ->
                    VolumeLine(member.name, member.volume ?: 0, stringResource(R.string.volume_of, member.name), dimmed = muted) {
                        GroupVolume.set(member.udn, it)
                    }
                }
            }
        }
    }
}

/** The place of the volume until the speaker has said it: empty, but there, so that nothing jumps when it comes. */
@Composable
internal fun VolumePending(modifier: Modifier = Modifier) {
    val glass = LocalGlass.current
    val c = MaterialTheme.colorScheme
    Row(modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { VolumeGlyph(muted = false) }
        Box(Modifier.weight(1f).height(BAR).clip(CircleShape.here()).background(glass.track))
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Symbol(Sign.LOUD, c.onSurfaceVariant, 22.dp) }
    }
}

/** Pages that belong together, side by side under one name. */
@Composable
internal fun PageTabs(tabs: List<Pair<Page, Int>>, page: Page, modifier: Modifier = Modifier, onGo: (Page) -> Unit) {
    if (tabs.size < 2) return
    Segments(tabs, tabs.firstOrNull { it.first == page }, { stringResource(it.second) }, modifier.padding(top = 4.dp, bottom = 16.dp), role = Role.Tab) { onGo(it.first) }
}

/** A setting with its name, a word about it, and something to choose or press on the right. */
@Composable
internal fun ActionRow(title: String, hint: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RowText(title, hint, Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        action()
    }
}

// ---- Signs ------------------------------------------------------------------

@Composable
internal fun MicGlyph(color: Color, size: Dp = 25.dp) = Symbol(Sign.MICROPHONE, color, size)

/** Things laid upon each other: states that were put by. */
@Composable
internal fun SceneGlyph(color: Color) = Symbol(Sign.STACKED, color, 25.dp)

@Composable
internal fun EditGlyph(color: Color) = Symbol(Sign.PENCIL, color, 20.dp)

@Composable
internal fun UpGlyph(color: Color) = Symbol(Sign.UP, color, 20.dp)

@Composable
internal fun CloseGlyph(color: Color) = Symbol(Sign.CROSS, color, 18.dp)

/**
 * For what lies over the page: opened with a remote control or a keyboard, it takes the focus and
 * keeps it, so that nobody steers the page behind it. With a finger nothing changes.
 */
@Composable
internal fun Modifier.holdsFocus(): Modifier {
    val requester = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) { if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() } }
    return this
        .focusProperties { onExit = { if (input.inputMode == InputMode.Keyboard) cancelFocusChange() } }
        .focusRequester(requester)
        .focusGroup()
}
