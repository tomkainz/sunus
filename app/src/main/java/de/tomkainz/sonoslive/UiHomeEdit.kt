package de.tomkainz.sonoslive

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.random.Random

// ---- The start page, made one's own ---------------------------------------

private val EDIT_ROW = 60.dp
private val EDIT_GAP = 8.dp

private fun blockName(block: HomeBlock) = when (block) {
    HomeBlock.NOW -> R.string.home_now
    HomeBlock.APPS -> R.string.home_apps
    HomeBlock.SOURCES -> R.string.home_sources
    HomeBlock.OUTPUTS -> R.string.home_outputs
    HomeBlock.SCENES -> R.string.scenes_title
    HomeBlock.SOUND -> R.string.section_sound
    HomeBlock.ANNOUNCE -> R.string.announce_title
    HomeBlock.SLEEP -> R.string.sleep_title
    HomeBlock.MUSIC -> R.string.music_title
    HomeBlock.PAGES -> R.string.home_pages
}

private fun blockHint(block: HomeBlock) = when (block) {
    HomeBlock.NOW -> R.string.home_now_hint
    HomeBlock.APPS -> R.string.home_apps_hint
    HomeBlock.SOURCES -> R.string.home_sources_hint
    HomeBlock.OUTPUTS -> R.string.home_outputs_hint
    HomeBlock.SCENES -> R.string.home_scenes_hint
    HomeBlock.SOUND -> R.string.home_sound_hint
    HomeBlock.ANNOUNCE -> R.string.home_announce_hint
    HomeBlock.SLEEP -> R.string.home_sleep_hint
    HomeBlock.MUSIC -> R.string.home_music_hint
    HomeBlock.PAGES -> R.string.home_pages_hint
}

/**
 * The parts of the start page as a list: those on it, to drag into another order or to
 * take off, and under them those that could be on it. Every change holds at once.
 */
@Composable
internal fun HomeEditor(shown: List<HomeBlock>, onDone: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val step = with(LocalDensity.current) { (EDIT_ROW + EDIT_GAP).toPx() }
    // The row under the finger and how far it has been dragged from its place.
    var dragged by remember { mutableStateOf<HomeBlock?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val shownNow by rememberUpdatedState(shown)
    val from = shown.indexOf(dragged)
    val target = if (from >= 0) HomeLayout.target(from, offset, step, shown.size) else -1

    Text(
        stringResource(R.string.home_edit), color = c.onBackground,
        style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.padding(start = 4.dp, top = 12.dp)
    )
    Text(
        stringResource(R.string.home_edit_hint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 14.dp)
    )

    Column(verticalArrangement = Arrangement.spacedBy(EDIT_GAP)) {
        shown.forEachIndexed { at, block ->
            key(block) {
                val name = stringResource(blockName(block))
                val held = block == dragged
                // The rows between where it was and where it hovers make room.
                val aside by animateFloatAsState(
                    if (from >= 0) HomeLayout.shift(at, from, target) * step else 0f,
                    if (from >= 0) spring(stiffness = 700f) else snap(), label = "aside"
                )
                val moveLabel = stringResource(R.string.home_edit_move, name)
                val upLabel = stringResource(R.string.home_edit_up)
                val downLabel = stringResource(R.string.home_edit_down)
                EditRow(
                    name, stringResource(blockHint(block)), held,
                    Modifier
                        .zIndex(if (held) 1f else 0f)
                        .graphicsLayer {
                            translationY = when {
                                held -> offset.coerceIn(-from * step, (shownNow.size - 1 - from) * step)
                                // Once it is let go the list itself has the new order: no row is held aside any more.
                                dragged != null -> aside
                                else -> 0f
                            }
                        },
                    handle = {
                        Box(
                            Modifier
                                .width(52.dp)
                                .fillMaxHeight()
                                .pointerInput(block, step) {
                                    detectDragGestures(
                                        onDragStart = {
                                            dragged = block
                                            offset = 0f
                                        },
                                        onDragEnd = {
                                            val list = shownNow
                                            val was = list.indexOf(block)
                                            if (was >= 0) AppState.setHome(HomeLayout.move(list, was, HomeLayout.target(was, offset, step, list.size)))
                                            dragged = null
                                            offset = 0f
                                        },
                                        onDragCancel = {
                                            dragged = null
                                            offset = 0f
                                        }
                                    ) { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                    }
                                }
                                .semantics {
                                    contentDescription = moveLabel
                                    // For those who do not drag: the same by two named actions.
                                    customActions = listOf(
                                        CustomAccessibilityAction(upLabel) {
                                            val was = shownNow.indexOf(block)
                                            AppState.setHome(HomeLayout.move(shownNow, was, was - 1))
                                            true
                                        },
                                        CustomAccessibilityAction(downLabel) {
                                            val was = shownNow.indexOf(block)
                                            AppState.setHome(HomeLayout.move(shownNow, was, was + 1))
                                            true
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) { MenuGlyph(c.onSurfaceVariant) }
                    }
                ) {
                    RoundSpot(stringResource(R.string.home_edit_remove, name), { AppState.setHome(shownNow - block) }) {
                        Box(Modifier.size(width = 12.dp, height = 2.dp).background(c.onSurface))
                    }
                }
            }
        }
    }

    val hidden = HomeLayout.hidden(shown)
    if (hidden.isNotEmpty()) {
        Text(
            stringResource(R.string.home_edit_more), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, top = 22.dp, bottom = 8.dp)
        )
        Column(verticalArrangement = Arrangement.spacedBy(EDIT_GAP)) {
            hidden.forEach { block ->
                key(block) {
                    val name = stringResource(blockName(block))
                    EditRow(name, stringResource(blockHint(block)), held = false, Modifier, handle = null) {
                        RoundSpot(stringResource(R.string.home_edit_add, name), { AppState.setHome(shownNow + block) }) {
                            PlusGlyph(c.onSurface)
                        }
                    }
                }
            }
        }
    }

    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { AppState.setHome(HomeLayout.DEFAULT) }, enabled = shown != HomeLayout.DEFAULT) {
            Text(stringResource(R.string.home_edit_reset))
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onDone) { Text(stringResource(R.string.apps_done)) }
    }
}

/** One part in the list. With a handle it is on the page, without one it could be. */
@Composable
private fun EditRow(
    name: String, hint: String, held: Boolean, modifier: Modifier,
    handle: (@Composable () -> Unit)?, action: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val on = handle != null
    Row(
        modifier
            .fillMaxWidth()
            .height(EDIT_ROW)
            // Lifted, it passes over the others: nothing may show through.
            .then(if (held) Modifier.solidGlass(ROW) else if (on) Modifier.glass(ROW) else Modifier.clip(ROW.here()).border(1.dp, c.outlineVariant, ROW.here())),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (handle != null) handle() else Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp), fontWeight = FontWeight.SemiBold,
                color = if (on) c.onSurface else c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(hint, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action()
        Spacer(Modifier.width(6.dp))
    }
}

/** A round button at the end of a row, big enough for a thumb. */
@Composable
private fun RoundSpot(label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(30.dp).border(1.dp, c.outline, CircleShape), contentAlignment = Alignment.Center) { content() }
    }
}

// ---- Parts that are not on the page as it comes ----------------------------

/** The sleep timer, set with one tap. */
@Composable
internal fun SleepBlock(secondsLeft: Int?, usable: Boolean, onMore: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val minutesLeft = secondsLeft?.takeIf { usable }?.let { (it + 59) / 60 }
    HomeSection(
        stringResource(R.string.sleep_title),
        minutesLeft?.let { stringResource(R.string.sleep_left, it) }, onMore
    ) {
        if (!usable) {
            Text(stringResource(R.string.home_sleep_idle), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp))
        } else {
            Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextPill(stringResource(R.string.off), minutesLeft == null) { SonosCenter.setSleep(null) }
                SLEEP_MINUTES.forEach { minutes ->
                    // The one that was chosen is the smallest one that still covers what is left.
                    val chosen = minutesLeft != null && SLEEP_MINUTES.firstOrNull { it >= minutesLeft } == minutes
                    TextPill(stringResource(R.string.home_sleep_minutes, minutes), chosen) { SonosCenter.setSleep(minutes) }
                }
            }
        }
    }
}

/** How many albums the start page shows; the rest is on the music page. */
private const val ALBUMS_SHOWN = 12

/** The music on the phone by album: a tap plays the album, the first tile everything in any order. */
@Composable
internal fun MusicBlock(onAll: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val allowed by MusicLibrary.allowed.collectAsStateWithLifecycle()
    val all by MusicLibrary.tracks.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { MusicLibrary.refresh(context) }
    LaunchedEffect(Unit) {
        if (MusicLibrary.allowed.value != true || MusicLibrary.tracks.value.isEmpty()) MusicLibrary.refresh(context)
    }
    val albums = remember(all) { MusicLibrary.byAlbum(all).groupBy { it.albumId }.values.take(ALBUMS_SHOWN) }
    HomeSection(stringResource(R.string.music_title), stringResource(R.string.outputs_all), onAll) {
        when {
            allowed != true -> LinkPill(stringResource(R.string.music_access_allow)) { ask.launch(MusicLibrary.permission) }
            all.isEmpty() -> Text(stringResource(R.string.music_none), style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            else -> Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val shuffle = stringResource(R.string.music_shuffle)
                AlbumTile(shuffle, shuffle, onClick = {
                    Player.shuffle.value = true
                    Player.play(context, all, Random.nextInt(all.size))
                }) {
                    Box(Modifier.size(ALBUM).background(c.primary, ALBUM_SHAPE), contentAlignment = Alignment.Center) {
                        NoteGlyph(c.onPrimary)
                    }
                }
                albums.forEach { tracks ->
                    val first = tracks.first()
                    val name = first.album.ifEmpty { stringResource(R.string.music_no_album) }
                    val picture = cover(first)
                    AlbumTile(name, listOf(name, first.artist).filter { it.isNotBlank() }.joinToString(", "),
                        onClick = { Player.play(context, tracks, 0) }) {
                        if (picture != null) {
                            Image(picture.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(ALBUM).clip(ALBUM_SHAPE))
                        } else {
                            Box(Modifier.size(ALBUM).background(c.surfaceContainerHighest, ALBUM_SHAPE), contentAlignment = Alignment.Center) {
                                NoteGlyph(c.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val ALBUM = 84.dp
private val ALBUM_SHAPE = RoundedCornerShape(12.dp)

@Composable
private fun AlbumTile(name: String, label: String, onClick: () -> Unit, picture: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(ALBUM)
            .clip(ALBUM_SHAPE)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        picture()
        Text(
            name, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = c.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
        )
    }
}
