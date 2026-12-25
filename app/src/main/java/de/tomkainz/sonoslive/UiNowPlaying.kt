package de.tomkainz.sonoslive

import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * What plays and where, with its controls and the speaker's volume: the top of the
 * start page. The controls steer the app that plays on the phone, and work without
 * notification access; only the title and cover need it. When the speaker plays by
 * itself ([sonos]), they steer the speaker instead.
 */
@Composable
internal fun PlayCard(
    where: String, info: NowPlayingInfo?, hasAccess: Boolean, musicActive: Boolean,
    sonos: SonosPlaying?, sonosBusy: Boolean,
    volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val running by AppState.running.collectAsStateWithLifecycle()
    val mode by AppState.source.collectAsStateWithLifecycle()
    val lan by AppState.lan.collectAsStateWithLifecycle()
    val playing = sonos?.playing ?: info?.playing ?: musicActive
    val title = when {
        sonos != null -> when (sonos.source) {
            SonosPlaying.Source.TV -> stringResource(R.string.sonos_tv)
            SonosPlaying.Source.LINE_IN -> stringResource(R.string.sonos_line_in)
            else -> sonos.title.ifBlank { stringResource(R.string.source_sonos) }
        }
        info != null -> info.title
        // Without the access only this much is known: whether anything can be heard on the phone.
        !hasAccess && musicActive -> stringResource(R.string.now_phone)
        else -> stringResource(R.string.now_nothing)
    }
    val subtitle = when {
        sonos != null -> sonos.artist
        info != null -> info.artist
        running && !hasAccess && musicActive -> stringResource(if (mode == CaptureMode.STANDARD) R.string.mode_standard else R.string.mode_all_apps)
        running -> stringResource(R.string.now_hint_running)
        !lan -> stringResource(R.string.empty_no_wifi)
        AppState.selected.collectAsStateWithLifecycle().value == null -> stringResource(R.string.now_hint_speaker)
        else -> stringResource(R.string.now_hint_start)
    }
    val offered by AppState.titleOffer.collectAsStateWithLifecycle()
    val sonosQueue = sonos?.source == SonosPlaying.Source.MUSIC
    NowCard(
        where, if (sonos == null) info?.art else null, title, subtitle,
        onTitle = null,
        volume, muted, onSetVolume, playing,
        onSkip = when {
            sonos == null -> { forward -> if (forward) NowPlaying.next() else NowPlaying.previous() }
            sonosQueue && !sonosBusy -> { forward -> if (forward) SonosCenter.next() else SonosCenter.previous() }
            else -> null
        },
        canOpen = sonos != null || info != null,
        offer = if (sonos == null && !hasAccess && offered) ({ TitleOffer { NowPlaying.setAccess(context, true) } }) else null
    ) {
        if (sonos != null) {
            val queue = sonos.source == SonosPlaying.Source.MUSIC
            Control(R.string.now_previous, queue && !sonosBusy, SonosCenter::previous) { SkipGlyph(it, forward = false) }
            Control(if (playing) R.string.now_pause else R.string.now_play, !sonosBusy, SonosCenter::playPause, filled = true) {
                if (playing) PauseGlyph(it, 34.dp) else PlayGlyph(it, 32.dp)
            }
            Control(R.string.now_next, queue && !sonosBusy, SonosCenter::next) { SkipGlyph(it, forward = true) }
        } else {
            Control(R.string.now_previous, info?.canPrevious ?: true, NowPlaying::previous) { SkipGlyph(it, forward = false) }
            Control(if (playing) R.string.now_pause else R.string.now_play, true, NowPlaying::playPause, filled = true) {
                if (playing) PauseGlyph(it, 34.dp) else PlayGlyph(it, 32.dp)
            }
            Control(R.string.now_next, info?.canNext ?: true, NowPlaying::next) { SkipGlyph(it, forward = true) }
        }
    }
}

/**
 * Where it plays, what plays, its controls and the volume, each on a line of its own: a
 * title gets the whole width, and the controls lie in the middle, in reach of either thumb.
 */
@Composable
internal fun NowCard(
    where: String, art: android.graphics.Bitmap?, title: String, subtitle: String?, onTitle: (() -> Unit)?,
    volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit, playing: Boolean = false,
    onSkip: ((forward: Boolean) -> Unit)? = null, canOpen: Boolean = false,
    seek: @Composable () -> Unit = {}, offer: (@Composable () -> Unit)? = null, controls: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    // A tap on what plays opens the large view of it, unless the tap has something else to do here.
    val onTap = onTitle ?: { NowBigState.open = true }.takeIf { canOpen }
    val openLabel = stringResource(R.string.now_open)
    GlassCard(Modifier.fillMaxWidth(), CARD) {
        Column(Modifier.padding(top = 10.dp, bottom = 10.dp)) {
            Row(
                // Cut to a shape only where it can be tapped: the cover's light reaches beyond it.
                Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                    .then(
                        if (onTap != null) Modifier.clip(RoundedCornerShape(18.dp))
                            .clickable(role = Role.Button, onClickLabel = openLabel.takeIf { onTitle == null }, onClick = onTap)
                        else Modifier
                    )
                    .skips(onSkip)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverArt(art, playing)
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    WhereLine(where)
                    Text(title, style = type.titleLarge, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp, bottom = 1.dp))
                    subtitle?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = type.bodyMedium, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            seek()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally)
            ) { controls() }
            if (volume != null) VolumeControls(volume, muted, onSetVolume, Modifier.padding(horizontal = 6.dp))
            else if (AppState.selected.collectAsStateWithLifecycle().value != null) VolumePending(Modifier.padding(horizontal = 6.dp))
            offer?.invoke()
        }
    }
}

/**
 * Where it plays and how that goes, in small capitals on one line. If both do not fit, only how it
 * goes: the speaker's name stands at the top of the page anyway, and a second line would make the card jump.
 */
@Composable
internal fun WhereLine(where: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) {
    val style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.6.sp, fontWeight = FontWeight.Medium, textAlign = align)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        // Capitals only for the eye: read aloud, they could be spelled out.
        val full = where.replace(" · ", " • ").uppercase()
        val fits = remember(full, style, constraints.maxWidth) { measurer.measure(full, style, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth }
        Text(
            if (fits) full else full.substringAfterLast(" • "), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = style, modifier = Modifier.clearAndSetSemantics { contentDescription = where }
        )
    }
}

/** Titles and covers need an access that Android hands out by itself; this offers it, until it is given or not wanted. */
@Composable
private fun TitleOffer(onEnable: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val away = stringResource(R.string.now_offer_away)
    Column {
        Hairline(Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.now_enable_title), style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.weight(1f))
            SmallButton(stringResource(R.string.now_enable), onClick = onEnable)
            IconSpot({ AppState.dropTitleOffer() }, Modifier.semantics { contentDescription = away }) { Symbol(Sign.CROSS, c.onSurfaceVariant, 15.dp) }
        }
    }
}

/** The large view of what plays is open. Kept here so that every card can open it without being handed a way to. */
internal object NowBigState {
    var open by mutableStateOf(false)
}

/**
 * A swipe to the left over what plays is "next", one to the right "previous", as on a
 * record sleeve pushed aside. What is swiped follows the finger a little and comes back.
 */
@Composable
internal fun Modifier.skips(onSkip: ((forward: Boolean) -> Unit)?): Modifier {
    if (onSkip == null) return this
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val skip by rememberUpdatedState(onSkip)
    val haptic = LocalHapticFeedback.current
    return this
        .pointerInput(Unit) {
            val far = SKIP_AFTER.toPx()
            detectHorizontalDragGestures(
                onDragEnd = {
                    if (abs(offset.value) >= far) {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        skip(offset.value < 0)
                    }
                    scope.launch { offset.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 380f)) }
                },
                onDragCancel = { scope.launch { offset.animateTo(0f) } }
            ) { change, by ->
                change.consume()
                // Not as far as the finger: it shows that this moves, not that it can be carried away.
                scope.launch { offset.snapTo((offset.value + by * 0.7f).coerceIn(-far * 1.5f, far * 1.5f)) }
            }
        }
        .graphicsLayer {
            translationX = offset.value
            alpha = 1f - 0.45f * (abs(offset.value) / (SKIP_AFTER.toPx() * 1.5f))
        }
}

private val SKIP_AFTER = 56.dp

/** Stays in place when an app cannot skip, so the row does not jump between titles. */
@Composable
internal fun Control(
    label: Int, enabled: Boolean, onClick: () -> Unit, filled: Boolean = false, glyph: @Composable (Color) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val text = stringResource(label)
    Box(
        Modifier
            .size(if (filled) 66.dp else 56.dp)
            .then(if (filled) Modifier.buttonGlass() else Modifier.clip(CircleShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center
    ) {
        glyph(if (enabled) c.onSurface else c.onSurface.copy(alpha = 0.3f))
    }
}

private val COVER = 78.dp

/**
 * The cover, in the light of its own colour. It draws back a little while nothing plays, and
 * while the stream runs it moves slightly with the sound.
 */
@Composable
internal fun CoverArt(art: android.graphics.Bitmap?, playing: Boolean) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    if (art != null) {
        val near by animateFloatAsState(if (playing) 1f else 0.88f, spring(dampingRatio = 0.6f, stiffness = 260f), label = "cover")
        val glow by animateColorAsState(LocalCoverLight.current.colors.firstOrNull() ?: Color.Black, tween(900), label = "coverGlow")
        // Without glass there is no light around it either, and it keeps still.
        val flat = LocalGlass.current.flat
        val calm = flat || !animationsOn()
        val level by AppState.level.collectAsStateWithLifecycle()
        // Read only while drawing, so that the sound lays nothing out anew.
        val beat = animateFloatAsState(if (playing && !calm) level.coerceIn(0f, 1f) else 0f, tween(160), label = "beat")
        Image(
            art.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(COVER)
                .graphicsLayer { val s = near * (0.97f + 0.05f * beat.value); scaleX = s; scaleY = s }
                .dropShadow(shape) {
                    radius = 13.dp.toPx()
                    spread = (1.dp + 2.dp * beat.value).toPx()
                    color = glow
                    alpha = if (flat) 0f else 0.42f + 0.4f * beat.value
                }
                .clip(shape)
        )
    } else {
        val speaker by AppState.selected.collectAsStateWithLifecycle()
        SpeakerShot(speaker, Modifier.size(COVER), shape) { NoteGlyph(c.onSurfaceVariant, 30.dp) }
    }
}

/**
 * Instead of a cover, what it plays on: the speaker's photo as in a shop window, with light from
 * above and behind. [instead] if there is no speaker or no picture of it.
 */
@Composable
internal fun SpeakerShot(speaker: Speaker?, modifier: Modifier, shape: Shape, instead: @Composable () -> Unit) {
    val context = LocalContext.current
    val picture by produceState(speaker?.let { SpeakerImages.cached(it.model) }, speaker?.model) {
        value = speaker?.let { SpeakerImages.load(context, it) }
    }
    val glass = LocalGlass.current
    val light = when {
        glass.square -> Color.Transparent
        glass.dark -> Color.White.copy(alpha = 0.34f)
        else -> Color.White
    }
    Box(
        modifier.glass(shape).drawBehind {
            drawRect(Brush.radialGradient(listOf(light, light.copy(alpha = 0f)), Offset(size.width / 2, size.height * 0.42f), size.width * 0.62f))
        },
        contentAlignment = Alignment.Center
    ) {
        val shot = picture
        if (shot != null) Image(shot, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.8f))
        else instead()
    }
}

@Composable
internal fun NoteGlyph(color: Color, across: Dp = 25.dp) = Symbol(Sign.NOTES, color, across)

@Composable
internal fun PlayGlyph(color: Color, across: Dp = 24.dp) = Symbol(Sign.PLAY, color, across)

@Composable
internal fun PauseGlyph(color: Color, across: Dp = 24.dp) = Symbol(Sign.PAUSE, color, across)

@Composable
internal fun SkipGlyph(color: Color, forward: Boolean) = Symbol(if (forward) Sign.FORWARD else Sign.REWIND, color, 32.dp)
