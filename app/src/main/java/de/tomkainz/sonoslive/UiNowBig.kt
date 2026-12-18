package de.tomkainz.sonoslive

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

// The large view of what plays: the cover across the screen, the words as they are sung,
// and what comes next. A tap on the card of what plays opens it.

/** What plays, whoever plays it: the app's own player, an app on the phone, or the speaker by itself. */
private class Playing(
    val art: Bitmap?, val title: String, val artist: String, val album: String, val durationMs: Long, val playing: Boolean,
    /** Where in the title it is, in ms. Null: nobody says. */
    val position: (() -> Long?)?,
    val seek: ((Long) -> Unit)?,
    val previous: (() -> Unit)?, val toggle: () -> Unit, val next: (() -> Unit)?
)

@Composable
internal fun NowBig(
    where: String, info: NowPlayingInfo?, musicActive: Boolean, sonos: SonosPlaying?, sonosBusy: Boolean,
    running: Boolean, volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit, light: CoverLight, moves: Boolean
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val close = { NowBigState.open = false }
    BackHandler(onBack = close)

    val playerOn by Player.active.collectAsStateWithLifecycle()
    val queue by Player.queue.collectAsStateWithLifecycle()
    val index by Player.index.collectAsStateWithLifecycle()
    val playerPlays by Player.playing.collectAsStateWithLifecycle()
    val shuffle by Player.shuffle.collectAsStateWithLifecycle()
    val party by Jukebox.on.collectAsStateWithLifecycle()
    val playerPosition = Player.positionMs.collectAsStateWithLifecycle()
    val track = queue.getOrNull(index).takeIf { playerOn }
    val own = sonos?.takeIf { it.own(running) }

    val what = when {
        track != null -> Playing(
            cover(track), track.title, track.artist, track.album, track.durationMs, playerPlays,
            position = { Player.positionMs.value }, seek = { Player.seek(it) },
            previous = Player::previous, toggle = { Player.toggle(context) },
            next = Player::next.takeIf { index < queue.size - 1 || shuffle || party }
        )
        own != null -> Playing(
            null,
            when (own.source) {
                SonosPlaying.Source.TV -> stringResource(R.string.sonos_tv)
                SonosPlaying.Source.LINE_IN -> stringResource(R.string.sonos_line_in)
                else -> own.title.ifBlank { stringResource(R.string.source_sonos) }
            },
            own.artist, "", 0, own.playing, position = null, seek = null,
            previous = SonosCenter::previous.takeIf { own.source == SonosPlaying.Source.MUSIC && !sonosBusy },
            toggle = SonosCenter::playPause,
            next = SonosCenter::next.takeIf { own.source == SonosPlaying.Source.MUSIC && !sonosBusy }
        )
        info != null -> Playing(
            info.art, info.title, info.artist.orEmpty(), info.album.orEmpty(), info.durationMs, info.playing,
            position = NowPlaying::positionMs, seek = null,
            previous = NowPlaying::previous.takeIf { info.canPrevious }, toggle = NowPlaying::playPause,
            next = NowPlaying::next.takeIf { info.canNext }
        )
        else -> null
    }
    // Nothing plays any more: there is nothing to show large.
    if (what == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    // The speakers play what the stream carries a moment later; the words go by the speakers.
    val reserve by AppState.reserveMs.collectAsStateWithLifecycle()
    val late = if (running) reserve + SPEAKER_LATE_MS else 0L
    val upcoming = if (track != null) queue.drop(index + 1) else emptyList()
    var showQueue by rememberSaveable { mutableStateOf(false) }

    // A pane of its own, also for a screen reader: the page below it is not to be reached through it.
    val pane = stringResource(R.string.home_now)
    Box(Modifier.fillMaxSize().semantics { paneTitle = pane }.holdsFocus().pointerInput(Unit) {}) {
        Ground(light, moves)
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()
                .padding(horizontal = MARGIN),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // The way back stays where it is; what is below it scrolls, and dissolves under it instead of running into the clock.
            val scroll = rememberScrollState()
            val closeLabel = stringResource(R.string.close)
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                IconSpot(onClick = close, modifier = Modifier.semantics { contentDescription = closeLabel }) { ChevronGlyph(color = c.onBackground) }
                Text(
                    where.replace(" · ", " • ").uppercase(), color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
                    modifier = Modifier.weight(1f).clearAndSetSemantics { contentDescription = where }
                )
                Spacer(Modifier.size(48.dp))
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().fadesAtTop { scroll.value > 0 }.verticalScroll(scroll).padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            BigCover(what.art, what.playing, Modifier.padding(top = 10.dp).skips(
                { forward: Boolean -> (if (forward) what.next else what.previous)?.invoke(); Unit }
                    .takeIf { what.next != null || what.previous != null }
            ))

            Text(
                what.title, style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp, lineHeight = 31.sp), color = c.onSurface,
                maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 22.dp)
            )
            listOf(what.artist, what.album).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            }

            if (track != null) {
                Spacer(Modifier.height(8.dp))
                SeekBar(playerPosition, track.durationMs, stringResource(R.string.player_seek)) { Player.seek(it) }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally)
            ) {
                Control(R.string.now_previous, what.previous != null, { what.previous?.invoke() }) { SkipGlyph(it, forward = false) }
                Control(if (what.playing) R.string.now_pause else R.string.now_play, true, what.toggle, filled = true) {
                    if (what.playing) PauseGlyph(it, 34.dp) else PlayGlyph(it, 32.dp)
                }
                Control(R.string.now_next, what.next != null, { what.next?.invoke() }) { SkipGlyph(it, forward = true) }
            }
            if (volume != null) VolumeControls(volume, muted, onSetVolume)

            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                TextPill(stringResource(R.string.lyrics_tab), !showQueue || upcoming.isEmpty()) { showQueue = false }
                if (upcoming.isNotEmpty()) TextPill(stringResource(R.string.queue_tab), showQueue) { showQueue = true }
            }
            if (showQueue && upcoming.isNotEmpty()) QueueBlock(upcoming, shuffle) { Player.play(context, queue, index + 1 + it) }
            else LyricsBlock(what, late)
            }
        }
    }
}

/** What scrolls away at the top dissolves over a short stretch instead of ending at a line. */
private fun Modifier.fadesAtTop(on: () -> Boolean): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (on()) {
            val over = 26.dp.toPx()
            drawRect(
                Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black, startY = 0f, endY = over),
                size = size.copy(height = over), blendMode = BlendMode.DstIn
            )
        }
    }

/** How much later than the stream a speaker plays, apart from what it has in store: its own buffer, roughly. */
private const val SPEAKER_LATE_MS = 600L

/** The cover, large while it plays and drawn back while it rests, in the light of its own colour. */
@Composable
private fun BigCover(art: Bitmap?, playing: Boolean, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    val calm = !animationsOn()
    val near by animateFloatAsState(
        if (playing) 1f else 0.8f, if (calm) tween(0) else spring(dampingRatio = 0.62f, stiffness = 170f), label = "bigCover"
    )
    val flat = LocalGlass.current.flat
    val glow by animateColorAsState(LocalCoverLight.current.colors.firstOrNull() ?: Color.Black, tween(900), label = "bigGlow")
    val frame = modifier.fillMaxWidth(0.84f).widthIn(max = 360.dp).aspectRatio(1f).graphicsLayer {
        scaleX = near
        scaleY = near
    }
    if (art != null) {
        Image(
            art.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = frame
                .dropShadow(shape) {
                    radius = 30.dp.toPx()
                    spread = 2.dp.toPx()
                    color = glow
                    // The light goes down with the music.
                    alpha = if (flat) 0f else 0.25f + 0.4f * ((near - 0.8f) / 0.2f)
                }
                .clip(shape)
        )
    } else {
        Box(frame.glass(shape), contentAlignment = Alignment.Center) { NoteGlyph(c.onSurfaceVariant, 84.dp) }
    }
}

/** The words: with their times, the line that is sung stands out and the rest moves along. */
@Composable
private fun LyricsBlock(what: Playing, late: Long) {
    val c = MaterialTheme.colorScheme
    val enabled by Lyrics.enabled.collectAsStateWithLifecycle()
    val state by Lyrics.state.collectAsStateWithLifecycle()
    LaunchedEffect(what.title, what.artist, enabled) {
        if (enabled) Lyrics.want(what.title, what.artist, what.album, what.durationMs)
    }
    val quiet = MaterialTheme.typography.bodyMedium
    when (val found = if (enabled) state else Lyrics.State.Off) {
        Lyrics.State.Off -> GlassCard(Modifier.fillMaxWidth(), ROW) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Text(stringResource(R.string.lyrics_offer), style = quiet, color = c.onSurfaceVariant)
                TextButton(onClick = { Lyrics.setEnabled(true) }, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.lyrics_enable))
                }
            }
        }
        Lyrics.State.Loading -> Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = c.onSurface)
        }
        Lyrics.State.None -> Text(stringResource(R.string.lyrics_none), style = quiet, color = c.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp))
        is Lyrics.State.Found -> {
            val text = found.text
            val position = what.position
            if (text.timed && position != null) TimedLyrics(text, position, late, what.seek)
            else Text(text.plain, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp), color = c.onSurface,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
    }
}

@Composable
private fun TimedLyrics(text: LyricsText, position: () -> Long?, late: Long, seek: ((Long) -> Unit)?) {
    val c = MaterialTheme.colorScheme
    // Asked four times a second; the page is only laid out anew when another line is sung.
    val current by produceState(-1, text, late) {
        while (true) {
            value = position()?.let { text.lineAt(it - late) } ?: -1
            delay(250)
        }
    }
    val lines = rememberLazyListState()
    LaunchedEffect(current) {
        // The line that is sung stands a little below the top, with what was just sung still in sight.
        if (current >= 0 && !lines.isScrollInProgress) lines.animateScrollToItem((current - 2).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxWidth().height(330.dp), state = lines, horizontalAlignment = Alignment.CenterHorizontally) {
        itemsIndexed(text.lines) { at, line ->
            val sung = at == current
            Text(
                line.text.ifBlank { "♪" },
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, lineHeight = 27.sp),
                fontWeight = if (sung) FontWeight.Bold else FontWeight.Normal,
                color = if (sung) c.onSurface else c.onSurfaceVariant.copy(alpha = if (at < current) 0.55f else 0.85f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
                    .then(if (seek != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { seek(line.ms + late) } else Modifier)
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
        }
    }
}

/** What the player plays after this title; a tap goes there at once. */
@Composable
private fun QueueBlock(upcoming: List<Track>, shuffle: Boolean, onPlay: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (shuffle) Text(stringResource(R.string.queue_shuffle), style = MaterialTheme.typography.labelSmall,
            color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
        upcoming.take(QUEUE_SHOWN).forEachIndexed { at, track ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { onPlay(at) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${at + 1}", style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR),
                    color = c.onSurfaceVariant, modifier = Modifier.widthIn(min = 26.dp))
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(track.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp), color = c.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (track.artist.isNotBlank()) Text(track.artist, style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(clock(track.durationMs), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR), color = c.onSurfaceVariant)
            }
        }
        if (upcoming.size > QUEUE_SHOWN) Text(stringResource(R.string.queue_more, upcoming.size - QUEUE_SHOWN),
            style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(8.dp))
    }
}

private const val QUEUE_SHOWN = 30
