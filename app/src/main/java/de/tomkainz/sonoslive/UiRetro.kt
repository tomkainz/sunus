package de.tomkainz.sonoslive

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.tomkainz.sonoslive.sound.EqPreset
import de.tomkainz.sonoslive.sound.SoundSettings
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// The start page of the retro look: a music player as they were around 2001, with a display in
// one colour and a wheel. Everything is done with the wheel: turning it chooses a line or, while
// something plays, sets the volume; its middle opens, its top goes back.

/** The way through the menus, from the main one to where one is. */
internal class RetroState(places: List<RetroPlace> = emptyList()) {
    private var way by mutableStateOf(places.ifEmpty { listOf(RetroPlace(RetroScreen.MAIN)) })

    val here get() = way.last()
    val deep get() = way.size > 1

    fun open(screen: RetroScreen, of: String = "", at: Int = 0) {
        way = way + RetroPlace(screen, of, at)
    }

    fun back() {
        if (deep) way = way.dropLast(1)
    }

    fun home() {
        way = way.take(1)
    }

    fun put(chosen: Int, top: Int) {
        if (here.chosen != chosen || here.top != top) way = way.dropLast(1) + here.copy(chosen = chosen, top = top)
    }

    companion object {
        val Saver = listSaver<RetroState, String>({ state -> state.way.map { it.write() } }, { RetroState(it.mapNotNull(RetroPlace::read)) })
    }
}

/** One line of a list. [leads]: to another list. [right]: how it is set. */
private class Line(val text: String, val leads: Boolean = false, val right: String? = null, val on: Boolean = false, val act: () -> Unit)

/** A list as the display needs it: long ones are made line by line. */
private class Lines(val count: Int, val at: (Int) -> Line) {
    constructor(list: List<Line>) : this(list.size, { list[it] })
}

/** What plays, wherever it comes from. */
private class RetroNow(
    val title: String?, val artist: String, val album: String, val art: Bitmap?, val playing: Boolean,
    val toggle: () -> Unit, val next: () -> Unit, val previous: () -> Unit
)

private val BATTERY = 64.dp

@Composable
internal fun RetroHome(
    state: RetroState, speaker: Speaker?, speakers: List<Speaker>, running: Boolean, status: String?,
    volume: Int?, nowPlaying: NowPlayingInfo?, nowPlayingOn: Boolean, musicActive: Boolean,
    sonos: SonosPlaying?, sound: SoundSettings,
    onStart: () -> Unit, onStop: () -> Unit, onSelect: (Speaker) -> Unit, onDiscover: () -> Unit,
    onPage: (Page) -> Unit, onEditScene: (Scene?) -> Unit, onRunScene: (Scene) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val apps by Shortcuts.apps.collectAsStateWithLifecycle()
    val scenes by Scenes.all.collectAsStateWithLifecycle()
    val tracks by MusicLibrary.tracks.collectAsStateWithLifecycle()
    val allowed by MusicLibrary.allowed.collectAsStateWithLifecycle()
    val skin by AppState.skin.collectAsStateWithLifecycle()
    val look by AppState.look.collectAsStateWithLifecycle()
    val queue by Player.queue.collectAsStateWithLifecycle()
    val index by Player.index.collectAsStateWithLifecycle()
    val playerOn by Player.active.collectAsStateWithLifecycle()
    val playerPlays by Player.playing.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val openApp = rememberAppOpener(running, speaker != null, onStart)
    LaunchedEffect(Unit) { MusicLibrary.refresh(context) }

    val own = sonos?.takeIf { it.own(running) }
    val track = if (playerOn) queue.getOrNull(index) else null
    val ownTitle = when (own?.source) {
        null -> null
        SonosPlaying.Source.TV -> stringResource(R.string.sonos_tv)
        SonosPlaying.Source.LINE_IN -> stringResource(R.string.sonos_line_in)
        else -> own.title.ifBlank { stringResource(R.string.source_sonos) }
    }
    val cover = cover(track)
    val now = when {
        track != null -> RetroNow(track.title, track.artist, track.album, cover, playerPlays, { Player.toggle(context) }, Player::next, Player::previous)
        own != null -> RetroNow(ownTitle, own.artist, "", null, own.playing, SonosCenter::playPause, SonosCenter::next, SonosCenter::previous)
        else -> RetroNow(
            nowPlaying?.title, nowPlaying?.artist.orEmpty(), "", nowPlaying?.art, nowPlaying?.playing ?: musicActive,
            NowPlaying::playPause, NowPlaying::next, NowPlaying::previous
        )
    }

    // ---- What the lists hold ----
    val here = state.here
    val power = {
        when {
            running -> onStop()
            speaker == null -> state.open(RetroScreen.SPEAKERS)
            else -> onStart()
        }
    }
    val titles = remember(tracks, here.screen, here.of) {
        when (here.screen) {
            RetroScreen.TITLES -> tracks
            RetroScreen.ARTIST -> MusicLibrary.byAlbum(tracks.filter { it.artist == here.of })
            RetroScreen.ALBUM -> MusicLibrary.byAlbum(tracks.filter { it.albumId.toString() == here.of })
            else -> emptyList()
        }
    }
    val artists = remember(tracks) { tracks.map { it.artist }.filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() } }
    val albums = remember(tracks) { tracks.filter { it.album.isNotBlank() }.distinctBy { it.albumId }.sortedBy { it.album.lowercase() } }
    val more = stringResource(R.string.retro_more)
    val on = stringResource(R.string.retro_on)
    // Flat with the equalizer off sounds the same as flat with it on.
    val preset = if (sound.on) EqPreset.of(sound.bands) else EqPreset.FLAT
    val lines: Lines = when (here.screen) {
        RetroScreen.MAIN -> Lines(listOf(
            Line(stringResource(if (running) R.string.power_stop else R.string.power_start), right = on.takeIf { running }, act = power),
            Line(stringResource(R.string.retro_now), true) { state.open(RetroScreen.NOW) },
            Line(stringResource(R.string.music_title), true) { state.open(RetroScreen.MUSIC) },
            Line(stringResource(R.string.section_speaker), true) { state.open(RetroScreen.SPEAKERS) },
            Line(stringResource(R.string.scenes_title), true) { state.open(RetroScreen.SCENES) },
            Line(stringResource(R.string.home_apps), true) { state.open(RetroScreen.APPS) },
            Line(stringResource(R.string.section_sound), true) { state.open(RetroScreen.SOUND, at = preset?.ordinal ?: 0) },
            Line(stringResource(R.string.retro_extras), true) { state.open(RetroScreen.EXTRAS) },
            Line(stringResource(R.string.settings_title), true) { state.open(RetroScreen.SETTINGS) }
        ))
        RetroScreen.NOW -> Lines(emptyList())
        RetroScreen.MUSIC -> Lines(
            if (allowed == false) listOf(Line(stringResource(R.string.music_access_allow), true) { onPage(Page.MUSIC) })
            else listOf(
                Line(stringResource(R.string.music_shuffle)) { if (Player.playAny(context)) state.open(RetroScreen.NOW) },
                Line(stringResource(R.string.music_titles), true) { state.open(RetroScreen.TITLES) },
                Line(stringResource(R.string.retro_artists), true) { state.open(RetroScreen.ARTISTS) },
                Line(stringResource(R.string.music_albums), true) { state.open(RetroScreen.ALBUMS) },
                Line(stringResource(R.string.retro_search), true) { onPage(Page.MUSIC) },
                Line(stringResource(R.string.party_title), true) { onPage(Page.PARTY) }
            )
        )
        RetroScreen.TITLES, RetroScreen.ARTIST, RetroScreen.ALBUM -> Lines(titles.size) { i ->
            Line(titles[i].title, on = titles[i].id == track?.id) {
                if (speaker == null) state.open(RetroScreen.SPEAKERS) else {
                    Player.shuffle.value = false
                    Player.play(context, titles, i)
                    state.open(RetroScreen.NOW)
                }
            }
        }
        RetroScreen.ARTISTS -> Lines(artists.size) { i -> Line(artists[i], true) { state.open(RetroScreen.ARTIST, artists[i]) } }
        RetroScreen.ALBUMS -> Lines(albums.size) { i -> Line(albums[i].album, true) { state.open(RetroScreen.ALBUM, albums[i].albumId.toString()) } }
        RetroScreen.SPEAKERS -> Lines(
            speakers.map { one ->
                val main = AppState.sameDevice(one, speaker)
                Line(one.room, on = main || AppState.isExtra(one)) { if (!main) onSelect(one) }
            } + Line(stringResource(R.string.action_search), act = onDiscover) + Line(more, true) { onPage(Page.SPEAKERS) }
        )
        RetroScreen.SCENES -> Lines(
            scenes.map { scene -> Line(scene.name) { onRunScene(scene) } } +
                Line(stringResource(R.string.scene_save_now)) { onEditScene(null) } + Line(more, true) { onPage(Page.SCENES) }
        )
        RetroScreen.APPS -> Lines(
            apps.map { pkg -> Line(remember(pkg) { Shortcuts.label(pkg) }) { openApp(pkg) } } + Line(stringResource(R.string.apps_add)) { picking = true }
        )
        RetroScreen.SOUND -> Lines(
            EqPreset.entries.map { one ->
                Line(stringResource(PRESET_NAMES.getValue(one)), on = one == preset) { Sound.update(sound.copy(on = true, bands = one.bands)) }
            } + Line(more, true) { onPage(Page.EQ) }
        )
        RetroScreen.EXTRAS -> Lines(listOf(
            Line(stringResource(R.string.announce_title), true) { onPage(Page.ANNOUNCE) },
            Line(stringResource(R.string.timer_title), true) { onPage(Page.SLEEP) },
            Line(stringResource(R.string.radial_room), true) { onPage(Page.ROOM) }
        ))
        RetroScreen.SETTINGS -> Lines(listOf(
            Line(stringResource(R.string.settings_look), true, stringResource(skin.title)) { state.open(RetroScreen.STYLE, at = skin.ordinal) },
            Line(stringResource(R.string.retro_case), right = stringResource(look.title)) {
                AppState.setLook(Look.entries[(look.ordinal + 1) % Look.entries.size], context)
            },
            Line(stringResource(R.string.retro_all_settings), true) { onPage(Page.SETTINGS) }
        ))
        RetroScreen.STYLE -> Lines(Skin.entries.map { one -> Line(stringResource(one.title), on = one == skin) {
            // Whoever comes back later begins at the main menu.
            if (one != Skin.RETRO) state.home()
            AppState.setSkin(one)
        } })
    }
    val heading = when (here.screen) {
        RetroScreen.MAIN -> speaker?.room ?: stringResource(R.string.app_name)
        RetroScreen.NOW -> stringResource(R.string.retro_now)
        RetroScreen.MUSIC -> stringResource(R.string.music_title)
        RetroScreen.TITLES -> stringResource(R.string.music_titles)
        RetroScreen.ARTISTS -> stringResource(R.string.retro_artists)
        RetroScreen.ARTIST -> here.of
        RetroScreen.ALBUMS -> stringResource(R.string.music_albums)
        RetroScreen.ALBUM -> titles.firstOrNull()?.album.orEmpty()
        RetroScreen.SPEAKERS -> stringResource(R.string.section_speaker)
        RetroScreen.SCENES -> stringResource(R.string.scenes_title)
        RetroScreen.APPS -> stringResource(R.string.home_apps)
        RetroScreen.SOUND -> stringResource(R.string.section_sound)
        RetroScreen.EXTRAS -> stringResource(R.string.retro_extras)
        RetroScreen.SETTINGS -> stringResource(R.string.settings_title)
        RetroScreen.STYLE -> stringResource(R.string.settings_look)
    }

    // ---- What the wheel does ----
    var rows by remember { mutableIntStateOf(8) }
    // While something plays, the bar shows the volume for a moment after a turn, or is moved through the title.
    var turnedAt by remember { mutableIntStateOf(0) }
    var showVolume by remember { mutableStateOf(false) }
    var seeking by remember { mutableStateOf(false) }
    LaunchedEffect(turnedAt) {
        if (turnedAt == 0) return@LaunchedEffect
        showVolume = true
        delay(1800)
        showVolume = false
    }
    LaunchedEffect(here.screen, track?.id) { seeking = false }
    val choose = { to: Int ->
        val at = to.coerceIn(0, (lines.count - 1).coerceAtLeast(0))
        state.put(at, listTop(here.top, at, rows, lines.count))
    }
    val chosen = here.chosen.coerceIn(0, (lines.count - 1).coerceAtLeast(0))
    val turn = { steps: Int ->
        if (here.screen == RetroScreen.NOW) {
            if (seeking && track != null) Player.seek((Player.positionMs.value + steps * 5_000L).coerceIn(0, track.durationMs))
            else if (AppState.stepVolume(steps * 2)) turnedAt++
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        } else if (chosen + steps.coerceIn(-chosen, (lines.count - 1 - chosen).coerceAtLeast(0)) != chosen) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            choose(chosen + steps)
        }
    }
    val press = { zone: WheelZone ->
        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
        when (zone) {
            WheelZone.CENTRE -> when {
                here.screen != RetroScreen.NOW -> if (lines.count > 0) lines.at(chosen).act()
                track != null -> seeking = !seeking
                now.title == null && !nowPlayingOn -> NowPlaying.setAccess(context, true)
                else -> now.toggle()
            }
            WheelZone.TOP -> state.back()
            WheelZone.LEFT -> now.previous()
            WheelZone.RIGHT -> now.next()
            WheelZone.BOTTOM -> now.toggle()
        }
    }
    val hold = { zone: WheelZone ->
        when (zone) {
            WheelZone.TOP -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                state.home()
            }
            WheelZone.BOTTOM -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                power()
            }
            else -> Unit
        }
    }
    BackHandler(enabled = state.deep) { state.back() }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val keys = Modifier.focusRequester(focus).onKeyEvent { event ->
        val playing = here.screen == RetroScreen.NOW
        val act: () -> Unit = when (event.key) {
            Key.DirectionUp -> ({ turn(if (playing) 1 else -1) })
            Key.DirectionDown -> ({ turn(if (playing) -1 else 1) })
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> ({ press(WheelZone.CENTRE) })
            Key.DirectionRight -> ({ if (playing) now.next() else if (lines.count > 0 && lines.at(chosen).leads) press(WheelZone.CENTRE) })
            Key.DirectionLeft -> ({ if (playing) now.previous() else state.back() })
            else -> return@onKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) act()
        true
    }.focusable()

    val dark = LocalGlass.current.dark
    val case = if (dark) Case.BLACK else Case.WHITE
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(case.body)).safeDrawingPadding().then(keys)) {
        val flat = maxWidth > maxHeight
        val wheel = if (flat) minOf(maxHeight - 48.dp, maxWidth * 0.42f, 340.dp) else minOf(maxWidth - 88.dp, maxHeight * 0.42f, 340.dp)
        val display: @Composable (Modifier) -> Unit = { modifier ->
            Display(case, heading, running, now.playing, modifier) {
                if (here.screen == RetroScreen.NOW) NowDisplay(
                    now, track, if (track != null) index + 1 to queue.size else null, status, volume.takeIf { speaker != null }, showVolume, seeking,
                    asks = now.title == null && !nowPlayingOn
                ) else ListDisplay(
                    lines, chosen, here.top, if (here.screen in MUSIC_LISTS && allowed != false) stringResource(R.string.music_none) else null,
                    onRows = { rows = it }, onTurn = turn
                ) { state.put(it, here.top); lines.at(it).act() }
            }
        }
        val steer: @Composable (Modifier) -> Unit = { modifier ->
            Wheel(
                case, wheel, modifier, lines.count, chosen,
                volume.takeIf { here.screen == RetroScreen.NOW && speaker != null }, choose, { AppState.stepVolume(it - (volume ?: it)) }, turn, press, hold
            )
        }
        if (flat) Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            display(Modifier.weight(1f).fillMaxHeight())
            Spacer(Modifier.width(32.dp))
            steer(Modifier)
        } else Column(Modifier.fillMaxSize().padding(horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            display(Modifier.padding(top = 14.dp).weight(1f).fillMaxWidth())
            steer(Modifier.padding(top = 34.dp, bottom = 30.dp))
        }
    }
    if (picking) AppPicker { picking = false }
}

private val MUSIC_LISTS = setOf(RetroScreen.TITLES, RetroScreen.ARTIST, RetroScreen.ARTISTS, RetroScreen.ALBUM, RetroScreen.ALBUMS)

// ---- The case -------------------------------------------------------------

/** The plastic: the body, the wheel with what is printed on it, and the rim of the display. */
private enum class Case(val body: List<Color>, val ring: List<Color>, val centre: List<Color>, val print: Color, val line: Color, val rim: Color) {
    WHITE(
        listOf(Color(0xFFF8F8F6), Color(0xFFE4E4E1)), listOf(Color(0xFFDCDCD9), Color(0xFFD0D0CD)), listOf(Color(0xFFEDEDEA), Color(0xFFF9F9F7)),
        Color(0xFF4E4E4C), Color(0x33000000), Color(0xFF8E918E)
    ),
    BLACK(
        listOf(Color(0xFF232325), Color(0xFF121213)), listOf(Color(0xFF39393C), Color(0xFF2E2E31)), listOf(Color(0xFF19191A), Color(0xFF232325)),
        Color(0xFFE2E2E0), Color(0x40FFFFFF), Color(0xFF000000)
    )
}

@Composable
private fun Wheel(
    case: Case, across: Dp, modifier: Modifier, count: Int, chosen: Int, volume: Int?,
    onChoose: (Int) -> Unit, onVolume: (Int) -> Unit, onTurn: (Int) -> Unit, onPress: (WheelZone) -> Unit, onHold: (WheelZone) -> Unit
) {
    // The gesture lives as long as the wheel: it must see these as they are now.
    val turnNow by rememberUpdatedState(onTurn)
    val pressNow by rememberUpdatedState(onPress)
    val holdNow by rememberUpdatedState(onHold)
    val countNow by rememberUpdatedState(count)
    var down by remember { mutableStateOf<WheelZone?>(null) }
    val wheelLabel = stringResource(if (volume != null) R.string.volume else R.string.retro_wheel)
    Box(
        modifier.size(across)
            .pointerInput(Unit) {
                val turning = WheelTurn()
                awaitEachGesture {
                    val first = awaitFirstDown()
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    val from = first.position - middle
                    val zone = wheelZone(from.x, from.y, size.width / 2f) ?: return@awaitEachGesture
                    first.consume()
                    down = zone
                    turning.begin(from.x, from.y, first.uptimeMillis)
                    var turned = false
                    var held = false
                    var left = viewConfiguration.longPressTimeoutMillis
                    try {
                        while (true) {
                            val event = if (turned || held) awaitPointerEvent() else withTimeoutOrNull(left.coerceAtLeast(1)) { awaitPointerEvent() }
                            if (event == null) {
                                held = true
                                holdNow(zone)
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == first.id } ?: break
                            val since = change.uptimeMillis - first.uptimeMillis
                            left = viewConfiguration.longPressTimeoutMillis - since
                            change.consume()
                            if (!change.pressed) {
                                // By the finger's own time: a phone that was busy may notice a hold late.
                                if (!turned && !held) if (left <= 0) holdNow(zone) else pressNow(zone)
                                break
                            }
                            if (zone == WheelZone.CENTRE || held) continue
                            val at = change.position - middle
                            // Too near the middle the angle means nothing.
                            if (at.getDistance() < size.width * 0.1f) continue
                            val steps = turning.move(at.x, at.y, change.uptimeMillis, countNow)
                            if (steps != 0) {
                                turned = true
                                down = null
                                turnNow(steps)
                            }
                        }
                    } finally {
                        down = null
                    }
                }
            }
            .semantics {
                contentDescription = wheelLabel
                if (volume != null) {
                    progressBarRangeInfo = ProgressBarRangeInfo(volume.toFloat(), 0f..100f, 19)
                    setProgress { onVolume(it.roundToInt()); true }
                } else if (count > 1) {
                    progressBarRangeInfo = ProgressBarRangeInfo(chosen.toFloat(), 0f..(count - 1).toFloat(), (count - 2).coerceAtLeast(0))
                    setProgress { onChoose(it.roundToInt()); true }
                }
            }
            .drawBehind {
                val r = size.minDimension / 2
                drawCircle(Brush.verticalGradient(case.ring), r)
                drawCircle(case.line, r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                // The side that is pressed gives way a little.
                val turn = when (down) {
                    WheelZone.TOP -> 225f
                    WheelZone.RIGHT -> 315f
                    WheelZone.BOTTOM -> 45f
                    WheelZone.LEFT -> 135f
                    else -> null
                }
                if (turn != null) drawArc(Color.Black.copy(alpha = 0.1f), turn, 90f, useCenter = true)
                val inner = r * WHEEL_CENTRE
                drawCircle(Brush.verticalGradient(case.centre, center.y - inner, center.y + inner), inner)
                drawCircle(case.line, inner, style = Stroke(1.dp.toPx()))
                if (down == WheelZone.CENTRE) drawCircle(Color.Black.copy(alpha = 0.1f), inner)
            }
    ) {
        val key = across * 0.27f
        @Composable
        fun part(zone: WheelZone, where: Alignment, label: Int, content: @Composable () -> Unit) {
            val name = stringResource(label)
            // Touched through the wheel itself; this is what a screen reader finds.
            Box(
                Modifier.align(where).size(key).clearAndSetSemantics {
                    contentDescription = name
                    role = Role.Button
                    onClick { onPress(zone); true }
                },
                contentAlignment = Alignment.Center
            ) { content() }
        }
        part(WheelZone.TOP, Alignment.TopCenter, R.string.retro_back) {
            // Printed on the case, as it was on all of them: the same in every language, and no larger with larger letters.
            Text("MENU", color = case.print, maxLines = 1, softWrap = false, style = TextStyle(fontFamily = DisplayFace, fontWeight = FontWeight.Bold, fontSize = fixed(across * 0.052f), letterSpacing = 1.sp))
        }
        part(WheelZone.LEFT, AbsoluteAlignment.CenterLeft, R.string.now_previous) { Symbol(Sign.REWIND, case.print, across * 0.085f) }
        part(WheelZone.RIGHT, AbsoluteAlignment.CenterRight, R.string.now_next) { Symbol(Sign.FORWARD, case.print, across * 0.085f) }
        part(WheelZone.BOTTOM, Alignment.BottomCenter, R.string.retro_play_pause) {
            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                Symbol(Sign.PLAY, case.print, across * 0.065f)
                Symbol(Sign.PAUSE, case.print, across * 0.065f)
            }
        }
        part(WheelZone.CENTRE, Alignment.Center, R.string.retro_open) {}
    }
}

/** Letters of one height, whatever size of text is set: for what is printed. */
@Composable
private fun fixed(size: Dp) = with(LocalDensity.current) { size.toSp() }

// ---- The display ----------------------------------------------------------

@Composable
private fun Display(case: Case, heading: String, running: Boolean, playing: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val glass = LocalGlass.current
    val ink = glass.onButton
    val shape = RoundedCornerShape(10.dp)
    val battery by batteryLevel()
    Column(
        modifier.clip(shape).background(glass.ground).border(2.dp, case.rim, shape)
            // The shade of the case on the display, which lies a little deeper.
            .drawBehind { drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.16f), Color.Transparent), 0f, 9.dp.toPx())) }
            .padding(2.dp)
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp * big()).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(BATTERY)) {
                // Plays, stands still, or the stream is off.
                Pixels(if (!running && !playing) STOPPED else if (playing) PLAYS else PAUSED, ink, 2.dp)
            }
            Text(
                heading, style = retroText(22), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
            )
            Box(Modifier.width(BATTERY), contentAlignment = Alignment.CenterEnd) {
                battery?.let { Canvas(Modifier.size(width = 30.dp, height = 14.dp)) { battery(it, ink) } }
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(ink))
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** How much larger than usual the letters are set, as far as the display can follow. */
@Composable
private fun big() = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

@Composable
private fun retroText(size: Int) = TextStyle(fontFamily = RetroFace, fontSize = (size * big() / LocalDensity.current.fontScale).sp, lineHeight = (size * 1.2f * big() / LocalDensity.current.fontScale).sp)

@Composable
private fun ListDisplay(
    lines: Lines, chosen: Int, top: Int, empty: String?, onRows: (Int) -> Unit, onTurn: (Int) -> Unit, onTap: (Int) -> Unit
) {
    val glass = LocalGlass.current
    val ink = glass.onButton
    if (lines.count == 0 && empty != null) {
        Text(empty, style = retroText(22), color = ink, modifier = Modifier.padding(20.dp))
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wanted = 44.dp * big()
        val rows = (maxHeight / wanted).toInt().coerceAtLeast(1)
        // The lines fill the display to the edge, so that none is cut.
        val high = if (lines.count >= rows) maxHeight / rows else wanted
        val rowsNow by rememberUpdatedState(onRows)
        val turnNow by rememberUpdatedState(onTurn)
        LaunchedEffect(rows) { rowsNow(rows) }
        val from = listTop(top, chosen, rows, lines.count)
        val scrolls = lines.count > rows
        val step = with(LocalDensity.current) { high.toPx() }
        Row(Modifier.fillMaxSize()) {
            Column(
                // Whoever pushes the list itself gets along, too.
                Modifier.weight(1f).pointerInput(step) {
                    var carried = 0f
                    detectVerticalDragGestures(onDragStart = { carried = 0f }) { change, by ->
                        change.consume()
                        carried -= by
                        val steps = (carried / step).toInt()
                        if (steps != 0) {
                            carried -= steps * step
                            turnNow(steps)
                        }
                    }
                }
            ) {
                for (i in from until minOf(from + rows, lines.count)) {
                    val line = lines.at(i)
                    val lit = i == chosen
                    val color = if (lit) glass.onLit else ink
                    Row(
                        Modifier.fillMaxWidth().height(high).background(if (lit) ink else Color.Transparent)
                            .clickable(role = Role.Button) { onTap(i) }
                            .semantics { if (line.on) selected = true }
                            .padding(start = 14.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            line.text, style = retroText(25), color = color, maxLines = 1, overflow = if (lit) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).then(if (lit) Modifier.basicMarquee(initialDelayMillis = 900) else Modifier)
                        )
                        line.right?.let { Text(it, style = retroText(20), color = color, maxLines = 1, modifier = Modifier.padding(start = 10.dp)) }
                        if (line.on) Pixels(CHECK, color, 2.dp, Modifier.padding(start = 10.dp))
                        if (line.leads) Pixels(LEADS, color, 2.dp, Modifier.padding(start = 10.dp))
                    }
                }
            }
            if (scrolls) Canvas(Modifier.fillMaxHeight().width(14.dp)) {
                val line = 2.dp.toPx()
                drawRect(ink, size = Size(line, size.height))
                val handle = (size.height * rows / lines.count).coerceAtLeast(18.dp.toPx())
                val gap = 3.dp.toPx()
                val y = (size.height - handle) * from / (lines.count - rows)
                drawRect(ink, Offset(line + gap, y + gap), Size(size.width - line - 2 * gap, handle - 2 * gap))
            }
        }
    }
}

@Composable
private fun NowDisplay(
    now: RetroNow, track: Track?, place: Pair<Int, Int>?, status: String?, volume: Int?, showVolume: Boolean, seeking: Boolean, asks: Boolean
) {
    val ink = LocalGlass.current.onButton
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(
            listOfNotNull(place?.let { stringResource(R.string.retro_place, it.first, it.second) }, status).joinToString(" · "),
            style = retroText(19), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            val picture = dotted(now.art)
            val text: @Composable (TextAlign) -> Unit = { align ->
                Column(horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
                    Text(
                        now.title ?: stringResource(if (asks) R.string.now_enable_title else R.string.now_nothing),
                        style = retroText(27), color = ink, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    val under = if (asks) stringResource(R.string.retro_press_centre) else now.artist
                    if (under.isNotBlank()) Text(under, style = retroText(22), color = ink, textAlign = align, maxLines = if (asks) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (now.album.isNotBlank()) Text(now.album, style = retroText(22), color = ink, textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            when {
                picture == null -> text(TextAlign.Center)
                // A high display has the cover over the title, a low one beside it.
                maxHeight > maxWidth * 0.85f -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DottedCover(picture, ink, Modifier.weight(1f, fill = false))
                    text(TextAlign.Center)
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    DottedCover(picture, ink, Modifier.weight(0.45f, fill = false))
                    Box(Modifier.weight(0.55f)) { text(TextAlign.Start) }
                }
            }
        }
        if (track != null && !showVolume) TitleBar(track.durationMs, seeking, ink)
        else if (volume != null) Row(Modifier.fillMaxWidth().height(34.dp * big()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val label = stringResource(R.string.volume)
            Pixels(SPEAKER, ink, 2.dp)
            Canvas(Modifier.weight(1f).height(14.dp).semantics { contentDescription = "$label $volume %" }) { bar(volume / 100f, ink, false) }
            Text("$volume%", style = retroText(20), color = ink, modifier = Modifier.width(46.dp * big()), textAlign = TextAlign.End)
        }
    }
}

/** The place in the title. Drawn apart, so that the rest of the display stays as it is while the title plays. */
@Composable
private fun TitleBar(duration: Long, seeking: Boolean, ink: Color) {
    val position by Player.positionMs.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        Canvas(Modifier.fillMaxWidth().height(14.dp)) { bar(position.toFloat() / duration.coerceAtLeast(1), ink, seeking) }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(position), style = retroText(19), color = ink)
            Text("-" + clock(duration - position), style = retroText(19), color = ink)
        }
    }
}

/** A frame that fills up, or, to be moved, with a knob at its place. */
private fun DrawScope.bar(part: Float, ink: Color, moved: Boolean) {
    val line = 2.dp.toPx()
    drawRect(ink, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), style = Stroke(line))
    val room = size.width - 4 * line
    val x = 2 * line + room * part.coerceIn(0f, 1f)
    if (moved) {
        // A knob as high as the frame, on a line.
        drawRect(ink, Offset(2 * line, size.height / 2 - line / 2), Size(room, line))
        drawRect(ink, Offset((x - 2.5f * line).coerceIn(0f, size.width - 5 * line), 0f), Size(5 * line, size.height))
    } else drawRect(ink, Offset(2 * line, 2 * line), Size(x - 2 * line, size.height - 4 * line))
}

private fun DrawScope.battery(level: Float, ink: Color) {
    val line = 2.dp.toPx()
    val body = size.width - line * 1.5f
    drawRect(ink, Offset(line / 2, line / 2), Size(body - line, size.height - line), style = Stroke(line))
    drawRect(ink, Offset(body, size.height * 0.3f), Size(line * 1.5f, size.height * 0.4f))
    drawRect(ink, Offset(2 * line, 2 * line), Size((body - 4 * line) * level, size.height - 4 * line))
}

@Composable
private fun batteryLevel() = LocalContext.current.applicationContext.let { context ->
    produceState<Float?>(null) {
        while (true) {
            value = level(context)
            delay(60_000)
        }
    }
}

/** How full the battery is; null where there is none, as in a TV. */
private fun level(context: Context): Float? {
    val state: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    if (!state.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) return null
    val whole = state.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
    return (state.getIntExtra(BatteryManager.EXTRA_LEVEL, whole).toFloat() / whole).coerceIn(0f, 1f)
}

/** Points along each side of the cover. */
private const val DOTS = 96

/** The cover in dots of the display's colour. */
@Composable
private fun dotted(art: Bitmap?): ImageBitmap? {
    val glass = LocalGlass.current
    val negative = glass.dark
    val ink = glass.onButton.toArgb()
    val picture by produceState<ImageBitmap?>(null, art, negative) {
        value = art?.let {
            withContext(Dispatchers.Default) {
                runCatching {
                    val side = minOf(it.width, it.height)
                    // A cover can lie in the memory of the graphics chip, where its points cannot be read.
                    val plain = if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                    val small = Bitmap.createBitmap(plain, (it.width - side) / 2, (it.height - side) / 2, side, side).halved(DOTS).scale(DOTS, DOTS)
                    val points = IntArray(DOTS * DOTS)
                    small.getPixels(points, 0, DOTS, 0, 0, DOTS, DOTS)
                    val light = FloatArray(points.size) { i ->
                        val p = points[i]
                        (0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)) / 255f
                    }
                    val set = dots(light, DOTS, negative)
                    createBitmap(DOTS, DOTS).apply { setPixels(IntArray(points.size) { i -> if (set[i]) ink else 0 }, 0, DOTS, 0, 0, DOTS, DOTS) }.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    return picture
}

/** By halves, so that no line of a large picture is left out. */
private fun Bitmap.halved(to: Int): Bitmap {
    var now = this
    while (now.width >= to * 2) now = now.scale(now.width / 2, now.height / 2)
    return now
}

/** Every dot as large as the others: the picture takes the largest whole size that fits. */
@Composable
private fun DottedCover(picture: ImageBitmap, ink: Color, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val line = with(density) { 2.dp.roundToPx() }
        val room = with(density) { minOf(maxWidth, maxHeight).toPx() } - 2 * line
        val dot = (room / DOTS).toInt().coerceAtLeast(1)
        val side = dot * DOTS + 2 * line
        Canvas(Modifier.size(with(density) { side.toDp() })) {
            drawImage(picture, dstOffset = IntOffset(line, line), dstSize = IntSize(dot * DOTS, dot * DOTS), filterQuality = FilterQuality.None)
            drawRect(ink, Offset(line / 2f, line / 2f), Size((side - line).toFloat(), (side - line).toFloat()), style = Stroke(line.toFloat()))
        }
    }
}

// ---- Signs in dots --------------------------------------------------------

private val LEADS = listOf("X....", "XX...", ".XX..", "..XX.", ".XX..", "XX...", "X....")
private val CHECK = listOf(".......X", "......XX", "X....XX.", "XX..XX..", ".XXXX...", "..XX....")
private val PLAYS = listOf("X......", "XXX....", "XXXXX..", "XXXXXXX", "XXXXX..", "XXX....", "X......")
private val PAUSED = listOf("XX.XX", "XX.XX", "XX.XX", "XX.XX", "XX.XX", "XX.XX", "XX.XX")
private val STOPPED = List(6) { "XXXXXX" }
private val SPEAKER = listOf("...X..X.", "..XX...X", "XXXX.X.X", "XXXX.X.X", "XXXX.X.X", "..XX...X", "...X..X.")

@Composable
private fun Pixels(rows: List<String>, color: Color, dot: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(dot * rows[0].length, dot * rows.size)) {
        // Whole pixels of the screen, or fine lines show between the dots.
        val d = dot.toPx().roundToInt().coerceAtLeast(1).toFloat()
        rows.forEachIndexed { y, row -> row.forEachIndexed { x, at -> if (at == 'X') drawRect(color, Offset(x * d, y * d), Size(d, d)) } }
    }
}
