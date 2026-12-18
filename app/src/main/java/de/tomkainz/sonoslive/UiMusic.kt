package de.tomkainz.sonoslive

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Music that lies on the phone, played by the app itself: no pairing, no screen
// capture. A tap on a title plays it on the speakers and goes on down the list.

/** Minutes and seconds. */
internal fun clock(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun cover(track: Track?): android.graphics.Bitmap? {
    val context = LocalContext.current.applicationContext
    val picture by produceState<android.graphics.Bitmap?>(null, track?.albumId, track?.id) {
        value = track?.let { withContext(Dispatchers.IO) { MusicLibrary.cover(context, it) } }
    }
    return picture
}

/** What the player plays, with its controls and the place in the title; like the card on the start page. */
@Composable
internal fun PlayerCard(where: String, volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val queue by Player.queue.collectAsStateWithLifecycle()
    val index by Player.index.collectAsStateWithLifecycle()
    val playing by Player.playing.collectAsStateWithLifecycle()
    val shuffle by Player.shuffle.collectAsStateWithLifecycle()
    // Read only where it is drawn, see SeekBar.
    val position = Player.positionMs.collectAsStateWithLifecycle()
    val track = queue.getOrNull(index)
    val seekLabel = stringResource(R.string.player_seek)
    if (track == null) {
        // At a party that plays nothing but wishes, until the next one comes.
        NowCard(where, null, stringResource(R.string.party_title), stringResource(R.string.party_waiting), null, volume, muted, onSetVolume) {}
        return
    }
    val party by Jukebox.on.collectAsStateWithLifecycle()
    NowCard(
        where, cover(track), track.title, listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "), null,
        volume, muted, onSetVolume, playing,
        onSkip = { forward -> if (forward) Player.next() else Player.previous() }, canOpen = true,
        seek = { SeekBar(position, track.durationMs, seekLabel) { Player.seek(it) } }
    ) {
        Control(R.string.now_previous, true, Player::previous) { SkipGlyph(it, forward = false) }
        Control(if (playing) R.string.now_pause else R.string.now_play, true, { Player.toggle(context) }, filled = true) {
            if (playing) PauseGlyph(it, 34.dp) else PlayGlyph(it, 32.dp)
        }
        Control(R.string.now_next, index < queue.size - 1 || shuffle || party, Player::next) { SkipGlyph(it, forward = true) }
    }
}

/**
 * The place in the title: the time played, a bar to move it, the length. While the finger
 * moves the bar the title plays on; it jumps on letting go.
 *
 * All of it is drawn, nothing laid out anew as the title plays: a slider that moves by
 * itself reports "the page has changed" to screen readers and the like four times a second.
 */
@Composable
internal fun SeekBar(position: State<Long>, durationMs: Long, label: String, onSeek: (Long) -> Unit) {
    val c = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR, color = c.onSurfaceVariant)
    val length = durationMs.coerceAtLeast(1)
    // Larger letters need more room beside the bar.
    val aside = SEEK_SIDE * LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
    // Where the finger holds the bar, as a share of the title; null while it does not.
    var held by remember { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    val seek by rememberUpdatedState(onSeek)
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(horizontal = 16.dp)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                val by = when (event.key) {
                    Key.DirectionRight -> SEEK_STEP_MS
                    Key.DirectionLeft -> -SEEK_STEP_MS
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) seek((position.value + by).coerceIn(0, length))
                true
            }
            .focusable()
            .pointerInput(length, aside) {
                val side = aside.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun share(x: Float) = ((x - side) / (size.width - 2 * side).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    held = share(down.position.x)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            held = share(change.position.x)
                            change.consume()
                        }
                        held?.let { seek((it * length).toLong()) }
                    } finally {
                        held = null
                    }
                }
            }
            .clearAndSetSemantics { contentDescription = label }
            .drawBehind {
                val at = (held?.let { it * length } ?: position.value.toFloat()).coerceIn(0f, length.toFloat())
                val side = aside.toPx()
                val y = size.height / 2
                val played = measurer.measure(clock(at.toLong()), style)
                drawText(played, topLeft = Offset(0f, y - played.size.height / 2f))
                val whole = measurer.measure(clock(durationMs), style)
                drawText(whole, topLeft = Offset(size.width - whole.size.width, y - whole.size.height / 2f))
                val from = side
                val to = size.width - side
                val x = from + (to - from) * at / length
                // The same line and knob as LevelSlider.
                drawLine(c.surfaceContainerHighest, Offset(from, y), Offset(to, y), 4.dp.toPx(), StrokeCap.Round)
                drawLine(c.primary, Offset(from, y), Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
                if (focused) drawCircle(c.primary, 17.dp.toPx(), Offset(x, y), style = Stroke(3.dp.toPx()))
                drawCircle(c.primary, (if (held != null) 12.dp else 9.dp).toPx(), Offset(x, y))
            }
    )
}

/** Room at each end of the bar for a time. */
private val SEEK_SIDE = 50.dp

/** How far one press on a remote control moves. */
private const val SEEK_STEP_MS = 10_000L

/** The page "Music": the titles on the phone, to search and to play. */
@Composable
internal fun MusicPage(where: String, hasSpeaker: Boolean, volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit, modifier: Modifier, tabs: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val allowed by MusicLibrary.allowed.collectAsStateWithLifecycle()
    val all by MusicLibrary.tracks.collectAsStateWithLifecycle()
    val loading by MusicLibrary.loading.collectAsStateWithLifecycle()
    val queue by Player.queue.collectAsStateWithLifecycle()
    val index by Player.index.collectAsStateWithLifecycle()
    val shuffle by Player.shuffle.collectAsStateWithLifecycle()
    val playingId = queue.getOrNull(index)?.id
    var query by rememberSaveable { mutableStateOf("") }
    var byAlbum by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { MusicLibrary.refresh(context) }
    LaunchedEffect(Unit) { MusicLibrary.refresh(context) }

    val list = remember(all, query, byAlbum) {
        MusicLibrary.search(all, query).let { if (byAlbum) MusicLibrary.byAlbum(it) else it }
    }
    Column(modifier.padding(horizontal = MARGIN).padding(top = 4.dp)) {
        tabs()
        if (queue.isNotEmpty()) {
            PlayerCard(where, volume, muted, onSetVolume)
            Spacer(Modifier.height(10.dp))
        }
        if (allowed == false) {
            GlassCard(Modifier.fillMaxWidth(), ROW) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.music_access_title), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(stringResource(R.string.music_access_hint), style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                    Button(onClick = { ask.launch(MusicLibrary.permission) }) { Text(stringResource(R.string.music_access_allow)) }
                }
            }
            return@Column
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true, shape = RoundedCornerShape(14.dp),
            placeholder = { Text(stringResource(R.string.music_search)) }, modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.padding(top = 10.dp, bottom = 6.dp).sideways(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextPill(stringResource(R.string.music_titles), !byAlbum) { byAlbum = false }
            TextPill(stringResource(R.string.music_albums), byAlbum) { byAlbum = true }
            TextPill(stringResource(R.string.music_shuffle), shuffle) { Player.shuffle.value = !shuffle }
        }
        when {
            loading && all.isEmpty() -> Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = c.onSurface)
            }
            list.isEmpty() -> Text(
                stringResource(if (all.isEmpty()) R.string.music_none else R.string.music_no_match),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp)
            )
            else -> {
                if (!hasSpeaker) {
                    Text(stringResource(R.string.msg_pick_speaker), style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
                }
                val lines = rememberLazyListState()
                LazyColumn(
                    // Room to scroll the last title out of where the page dissolves.
                    Modifier.fillMaxWidth().weight(1f).dissolves {
                        if (lines.firstVisibleItemIndex > 0) 1f else lines.firstVisibleItemScrollOffset / TOP_FADE_PX
                    },
                    state = lines,
                    contentPadding = PaddingValues(bottom = DISSOLVE + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
                ) {
                    itemsIndexed(list, key = { _, t -> t.id }) { i, track ->
                        if (byAlbum && (i == 0 || list[i - 1].albumId != track.albumId)) {
                            Text(
                                track.album.ifBlank { stringResource(R.string.music_no_album) },
                                style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp)
                            )
                        }
                        TrackRow(track, playing = track.id == playingId) { Player.play(context, list, i) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, playing: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val picture = cover(track)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .then(if (playing) Modifier.glass(RoundedCornerShape(16.dp)) else Modifier.clip(RoundedCornerShape(16.dp)))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val shape = RoundedCornerShape(8.dp)
        if (picture != null) {
            Image(picture.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(shape))
        } else {
            Box(Modifier.size(44.dp).background(c.surfaceContainerHighest, shape), contentAlignment = Alignment.Center) {
                NoteGlyph(c.onSurfaceVariant)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)),
                color = c.onSurface, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val under = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")
            if (under.isNotBlank()) {
                Text(under, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(clock(track.durationMs), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR), color = c.onSurfaceVariant)
    }
}
