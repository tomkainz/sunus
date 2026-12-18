package de.tomkainz.sonoslive

import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.blur
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import kotlin.math.abs
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** On a television, a tablet or a phone on its side the page stays a column in the middle instead of stretching. */
private val ReadingWidth = Modifier.wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 640.dp).fillMaxWidth()

/** The corners of a row and of the larger cards. */
internal val ROW = RoundedCornerShape(20.dp)
internal val CARD = RoundedCornerShape(24.dp)

@Composable
fun SonosLiveApp(
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDiscover: () -> Unit,
    onSelect: (Speaker) -> Unit,
    onAddManual: (String) -> Unit,
    onSetVolume: (Int) -> Unit,
    onStartPairing: () -> Unit,
    onMeasureRoom: (RoomTuning.Step) -> Unit,
    onCaptureExplained: () -> Unit
) {
    val speakers by AppState.speakers.collectAsStateWithLifecycle()
    val selected by AppState.selected.collectAsStateWithLifecycle()
    val searching by AppState.searching.collectAsStateWithLifecycle()
    val mode by AppState.mode.collectAsStateWithLifecycle()
    val running by AppState.running.collectAsStateWithLifecycle()
    val status by AppState.status.collectAsStateWithLifecycle()
    val message by AppState.message.collectAsStateWithLifecycle()
    val audioFlowing by AppState.audioFlowing.collectAsStateWithLifecycle()
    val level by AppState.level.collectAsStateWithLifecycle()
    val volume by AppState.volume.collectAsStateWithLifecycle()
    val muted by AppState.muted.collectAsStateWithLifecycle()
    val extras by AppState.extras.collectAsStateWithLifecycle()
    val extraStates by AppState.extraStates.collectAsStateWithLifecycle()
    val extraVolumes by AppState.extraVolumes.collectAsStateWithLifecycle()
    val delays by AppState.delays.collectAsStateWithLifecycle()
    val eq by AppState.eq.collectAsStateWithLifecycle()
    val requestPairing by AppState.requestPairing.collectAsStateWithLifecycle()
    val explainCapture by AppState.explainCapture.collectAsStateWithLifecycle()
    val nowPlaying by NowPlaying.info.collectAsStateWithLifecycle()
    val nowPlayingOn by NowPlaying.enabled.collectAsStateWithLifecycle()
    val musicActive by NowPlaying.musicActive.collectAsStateWithLifecycle()
    val clients by AppState.clients.collectAsStateWithLifecycle()
    val sound by Sound.settings.collectAsStateWithLifecycle()
    val roomCurves by Sound.curves.collectAsStateWithLifecycle()
    val tuning by RoomTuning.state.collectAsStateWithLifecycle()
    val sonosRooms by SonosCenter.rooms.collectAsStateWithLifecycle()
    val sonosVolumes by SonosCenter.volumes.collectAsStateWithLifecycle()
    val sonosPlaying by SonosCenter.playing.collectAsStateWithLifecycle()
    val sonosInputs by SonosCenter.inputs.collectAsStateWithLifecycle()
    val sonosAlarms by SonosCenter.alarms.collectAsStateWithLifecycle()
    val sonosLevels by SonosCenter.levels.collectAsStateWithLifecycle()
    val sonosBusy by SonosCenter.busy.collectAsStateWithLifecycle()
    val sleepLeft by SonosCenter.sleepLeft.collectAsStateWithLifecycle()
    val source by AppState.source.collectAsStateWithLifecycle()

    val c = MaterialTheme.colorScheme
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    // Each page keeps its place while another one is shown.
    val scrolls = Page.entries.map { rememberScrollState() }
    // The pages are reached from the button: holding it brings them up in a half circle.
    val menu = remember { RadialMenuState() }
    var showLicenses by remember { mutableStateOf(false) }
    val skin by AppState.skin.collectAsStateWithLifecycle()
    val retro = rememberSaveable(saver = RetroState.Saver) { RetroState() }
    val homeLayout by AppState.home.collectAsStateWithLifecycle()
    // The start page as a list of its parts, to arrange them.
    var editingHome by rememberSaveable { mutableStateOf(false) }
    // Equalizer, room tuning and the speaker's own tone are one place, "Sound"; it opens where it was left.
    var soundPage by rememberSaveable { mutableStateOf(Page.EQ) }
    LaunchedEffect(page) {
        if (page != Page.HOME) editingHome = false
        if (page in SOUND_PAGES) soundPage = page
    }
    val announcing = source == CaptureMode.ANNOUNCE
    val context = LocalContext.current
    // A scene to change, or with none a new one. Null: no dialog.
    var sceneDialog by remember { mutableStateOf<SceneEdit?>(null) }
    val editScene = { scene: Scene? ->
        if (selected == null) page = Page.SPEAKERS else sceneDialog = SceneEdit(scene)
    }
    val runScene = { scene: Scene -> Scenes.apply(context, scene, onStart) { Shortcuts.open(context, it) } }
    val powerFocus = remember { FocusRequester() }
    val content = remember { FocusRequester() }
    LaunchedEffect(menu.open) {
        // Opened from a remote control, the menu gives the focus back to the button.
        if (!menu.open && menu.byKey) {
            menu.byKey = false
            runCatching { powerFocus.requestFocus() }
        }
    }
    LaunchedEffect(editingHome) { if (editingHome) scrolls[Page.HOME.ordinal].scrollTo(0) }
    // Empty id: a new alarm. Null: no dialog.
    var editAlarm by remember { mutableStateOf<SonosAlarm?>(null) }
    var newAlarm by remember { mutableStateOf(false) }

    val speaker = selected
    val isSonos = speaker?.protocol == SpeakerProtocol.SONOS
    val sonosReady = isSonos && sonosRooms.isNotEmpty()
    BackHandler(enabled = page != Page.HOME && !menu.open) { page = Page.HOME }
    BackHandler(enabled = page == Page.HOME && editingHome && !menu.open) { editingHome = false }
    val everyPlace = listOf(
        RadialItem(Page.HOME, stringResource(R.string.menu_home)) { HomeGlyph(it) },
        RadialItem(Page.MUSIC, stringResource(R.string.music_title)) { NoteGlyph(it) },
        RadialItem(Page.SPEAKERS, stringResource(R.string.section_speaker)) { SpeakerGlyph(it) },
        RadialItem(Page.SCENES, stringResource(R.string.scenes_title)) { SceneGlyph(it) },
        RadialItem(Page.EQ, stringResource(R.string.section_sound)) { BandsGlyph(it) },
        RadialItem(Page.ANNOUNCE, stringResource(R.string.announce_title)) { MicGlyph(it) },
        RadialItem(Page.SLEEP, stringResource(R.string.timer_title)) { MoonGlyph(it) },
        RadialItem(Page.SETTINGS, stringResource(R.string.settings_title)) { GearGlyph(it) }
    )
    // The menu is a half circle of six. Home is where back leads anyway, and the announcement lies beside the speakers.
    val places = everyPlace.filter { it.page != Page.HOME && it.page != Page.ANNOUNCE }
    // Pages that belong together share one place in the menu and lie side by side under it.
    val tabs = when (placeOf(page)) {
        Page.MUSIC -> listOf(Page.MUSIC to R.string.music_tab, Page.PARTY to R.string.party_title)
        Page.SPEAKERS -> listOfNotNull(Page.SPEAKERS to R.string.section_speaker, (Page.ROOMS to R.string.rooms_title).takeIf { sonosReady && sonosRooms.size > 1 }, Page.ANNOUNCE to R.string.announce_title)
        Page.EQ -> listOfNotNull(Page.EQ to R.string.eq_title, Page.ROOM to R.string.radial_room, (Page.SPEAKER_SOUND to R.string.radial_speaker_sound).takeIf { eq != null })
        Page.SLEEP -> listOfNotNull(Page.SLEEP to R.string.radial_sleep, (Page.ALARMS to R.string.alarm_title).takeIf { sonosReady })
        else -> emptyList()
    }

    // From the menu "Sound" leads to the part of it that was open last, if the speaker still has it.
    val fromMenu = { to: Page ->
        page = if (to == Page.EQ) soundPage.takeUnless { it == Page.SPEAKER_SOUND && eq == null } ?: Page.EQ else to
    }

    // What plays lends the app its colours: the player's title, or the app's whose sound it is.
    val playerQueue by Player.queue.collectAsStateWithLifecycle()
    val playerIndex by Player.index.collectAsStateWithLifecycle()
    val playerOn by Player.active.collectAsStateWithLifecycle()
    val playerPlays by Player.playing.collectAsStateWithLifecycle()
    val speakersOwn = isSonos && sonosPlaying?.own(running) == true
    val ownCover = cover(if (playerOn) playerQueue.getOrNull(playerIndex) else null)
    val glass = LocalGlass.current
    val light = coverLight(if (glass.flat) null else if (playerOn) ownCover else nowPlaying?.art.takeIf { !speakersOwn })
    val moves = if (playerOn) playerPlays else !speakersOwn && nowPlaying?.playing == true

    CompositionLocalProvider(LocalCoverLight provides light) {
        Box(Modifier.fillMaxSize()) {
            Ground(light, moves)
            // In the retro look the start page is a whole player, with its own way through everything.
            val player = skin == Skin.RETRO && page == Page.HOME
            if (player) RetroHome(
                retro, speaker, speakers, running,
                if (announcing) status else statusText(running, status, audioFlowing, clients, speaker, searching),
                volume, nowPlaying, nowPlayingOn, musicActive, sonosPlaying.takeIf { isSonos }, sound,
                onStart, onStop, onSelect, onDiscover, onPage = { page = it }, editScene, runScene
            ) else {
            // The open menu lies over the page like a pane of frosted glass (since Android 12; before that only darker).
            val frost by animateDpAsState(if (menu.open && !glass.flat) 18.dp else 0.dp, tween(180), label = "frost")
            // With the keyboard up the page gets shorter; the bar stays where it is.
            Column(Modifier.fillMaxSize().then(if (frost > 0.dp) Modifier.blur(frost) else Modifier).imePadding()) {
                TopBar(
                    title = when (placeOf(page)) {
                        Page.MUSIC -> stringResource(R.string.music_title)
                        Page.SPEAKERS -> stringResource(R.string.section_speaker)
                        Page.SCENES -> stringResource(R.string.scenes_title)
                        Page.EQ -> stringResource(R.string.section_sound)
                        Page.SLEEP -> stringResource(if (tabs.size > 1) R.string.timer_title else R.string.sleep_title)
                        Page.SETTINGS -> stringResource(R.string.settings_title)
                        else -> null
                    },
                    speaker = speaker?.room,
                    onBack = { page = Page.HOME },
                    onSpeaker = { page = Page.SPEAKERS },
                    onSettings = { page = if (page == Page.SETTINGS) Page.HOME else Page.SETTINGS },
                    onMenu = {
                        menu.hover = -1
                        menu.open = true
                    }
                )
                val statusLine = if (announcing) status else statusText(running, status, audioFlowing, clients, speaker, searching)
                ClearOfButton {
                if (page == Page.MUSIC) MusicPage(
                    listOfNotNull(speaker?.room, statusLine).joinToString(" · "), speaker != null,
                    volume.takeIf { speaker != null }, muted, onSetVolume,
                    Modifier.weight(1f).then(ReadingWidth).focusRequester(content).focusRestorer().focusGroup()
                ) { PageTabs(tabs, page) { page = it } }
                else Box(Modifier.weight(1f)) { Column(
                    Modifier
                        .fillMaxSize()
                        .dissolves { scrolls[page.ordinal].value / TOP_FADE_PX }
                        .focusRequester(content).focusRestorer().focusGroup()
                        .verticalScroll(scrolls[page.ordinal])
                        .then(ReadingWidth)
                        .padding(horizontal = MARGIN)
                        // Room to scroll the last thing clear of the button.
                        .navigationBarsPadding()
                        .padding(top = 4.dp, bottom = DISSOLVE + 4.dp)
                ) {
                    // A page from the menu shows one card, so the card is open.
                    CompositionLocalProvider(LocalCardsOpen provides true) {
                        PageTabs(tabs, page) { page = it }
                        when (page) {
                            Page.HOME -> HomePage(
                                homeLayout, editingHome, { editingHome = it },
                                speaker, extras, extraStates, speakers, running,
                                statusLine,
                                volume, muted, onSetVolume, nowPlaying, nowPlayingOn, musicActive,
                                sonosPlaying.takeIf { isSonos }, sonosInputs, sonosBusy, sound, sleepLeft, everyPlace,
                                onStart, onPage = { page = it }, editScene, runScene
                            )

                            // Has its own place above: its list scrolls by itself.
                            Page.MUSIC -> Unit

                            Page.SPEAKERS -> SpeakersPage(
                                speakers, speaker, extras, extraStates, extraVolumes, delays, searching, running,
                                audioFlowing, level, volume, muted, onDiscover, onSelect, onAddManual, onSetVolume
                            )

                            Page.PARTY -> PartyPage()

                            Page.SCENES -> ScenesPage(editScene, runScene)

                            Page.ANNOUNCE -> AnnouncePage(speaker, extras) { page = Page.SPEAKERS }

                            Page.EQ -> LiveEqCard(sound)

                            Page.ROOM ->
                                if (speaker == null) EmptyNote(stringResource(R.string.msg_pick_speaker))
                                else RoomCard(sound, roomCurves, tuning, live = running && clients > 0, onMeasureRoom)

                            Page.SPEAKER_SOUND -> eq?.let { EqCard(it, sonosLevels) }
                                ?: EmptyNote(stringResource(R.string.speaker_sound_none))

                            Page.ROOMS ->
                                if (speaker != null && sonosReady && sonosRooms.size > 1) {
                                    RoomsCard(sonosRooms, speaker.udn, sonosVolumes, sonosBusy)
                                } else EmptyNote(stringResource(R.string.rooms_none))

                            Page.SLEEP ->
                                // The stream's own timer works with every speaker; without a stream it is the Sonos's.
                                if (speaker != null && (isSonos || running)) SleepCard(sleepLeft, running)
                                else EmptyNote(stringResource(R.string.control_empty))

                            Page.ALARMS ->
                                if (sonosReady) {
                                    AlarmsCard(sonosAlarms, sonosRooms, sonosBusy) {
                                        editAlarm = it
                                        newAlarm = it == null
                                    }
                                } else EmptyNote(stringResource(R.string.alarms_none))

                            Page.SETTINGS -> SettingsPage(mode, running, speaker, editHome = skin != Skin.RETRO, onEditHome = {
                                editingHome = true
                                page = Page.HOME
                            }) { showLicenses = true }
                        }
                    }
                } }
                } }

            // Under the button, over the page: the menu the button brings up.
            RadialMenu(menu, places, placeOf(page), fromMenu)

            // The one thing that acts, within reach on every page: on and off. No bar, only the button.
            PowerButton(
                running, speaker != null, audioFlowing, level, volume.takeIf { speaker != null },
                onStart, onStop, menu, places.size, onPick = { fromMenu(places[it].page) }, onNoSpeaker = { page = Page.SPEAKERS },
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = BUTTON_MIDDLE - 36.dp).size(width = 132.dp, height = 72.dp)
                    // Up leads back to where one was on the page, not past all of it to the title.
                    .focusProperties { up = content }, powerFocus
            )

            }

            // Over everything, the button included: what plays, large.
            if (NowBigState.open) NowBig(
                listOfNotNull(speaker?.room, if (announcing) status else statusText(running, status, audioFlowing, clients, speaker, searching)).joinToString(" · "),
                nowPlaying, musicActive, sonosPlaying.takeIf { isSonos }, sonosBusy, running,
                volume.takeIf { speaker != null }, muted, onSetVolume, light, moves
            )

            message?.let {
                // On the player it lies on the display: over the wheel, it would stop that from turning.
                Snackbar(it, if (player) Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 68.dp)
                else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = DISSOLVE))
            }

            if (requestPairing) PairingDialog(onStartPairing)
            if (explainCapture) CaptureExplain(onCaptureExplained)
            if (showLicenses) LicensesScreen { showLicenses = false }
            sceneDialog?.let { edit ->
                BackHandler { sceneDialog = null }
                SceneDialog(edit.scene, sonosInputs.takeIf { isSonos }.orEmpty()) { sceneDialog = null }
            }
            if (editAlarm != null || newAlarm) {
                BackHandler { editAlarm = null; newAlarm = false }
                AlarmDialog(editAlarm, speaker?.udn ?: "") {
                    editAlarm = null
                    newAlarm = false
                }
            }
        }
    }
}

/** The pages that make up "Sound". */
private val SOUND_PAGES = setOf(Page.EQ, Page.ROOM, Page.SPEAKER_SOUND)

/** The place in the menu a page belongs to. */
private fun placeOf(page: Page) = when (page) {
    Page.PARTY -> Page.MUSIC
    Page.ROOMS, Page.ANNOUNCE -> Page.SPEAKERS
    in SOUND_PAGES -> Page.EQ
    Page.ALARMS -> Page.SLEEP
    else -> page
}

/** The dialog for a scene is open; without one it is for a new one. */
private class SceneEdit(val scene: Scene?)

/** Every speaker found: which one is the main one, which play along, and how each is set. */
@Composable
private fun SpeakersPage(
    speakers: List<Speaker>, selected: Speaker?, extras: List<Speaker>, extraStates: Map<String, OutputState>,
    extraVolumes: Map<String, Int>, delays: Map<String, Int>, searching: Boolean, running: Boolean,
    audioFlowing: Boolean, level: Float, volume: Int?, muted: Boolean,
    onDiscover: () -> Unit, onSelect: (Speaker) -> Unit, onAddManual: (String) -> Unit, onSetVolume: (Int) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val leader = ExtraOutputs.sonosLeader(selected, extras)
    val others = speakers.filterNot { AppState.sameDevice(it, selected) }
    val rooms by SonosCenter.rooms.collectAsStateWithLifecycle()
    val roomVolumes by SonosCenter.volumes.collectAsStateWithLifecycle()
    if (selected != null) {
        // What concerns all of them at once.
        val members by GroupVolume.members.collectAsStateWithLifecycle(emptyList())
        val several = members.count { it.volume != null } > 1
        val canPause = running || rooms.isNotEmpty()
        if (several || canPause) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (several) LinkPill(stringResource(R.string.speakers_level), Sign.SLIDERS) { GroupVolume.equalize() }
            if (canPause) LinkPill(stringResource(R.string.speakers_pause_all), Sign.PAUSE) { SonosCenter.pauseAll(context) }
        }
    }
    if (selected != null && others.isNotEmpty()) {
        GlassCard(Modifier.fillMaxWidth(), ROW) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                SwitchRow(stringResource(R.string.along_all_label), stringResource(R.string.along_all_hint),
                    others.all { row -> extras.any { AppState.sameDevice(it, row) } }) { AppState.setAllAlong(it) }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    SpeakerRows(
        speakers, selected, extras, extraStates, extraVolumes, delays, searching, running, audioFlowing, level, onDiscover, onSelect,
        volume, muted, onSetVolume, rooms, roomVolumes
    )
    // Only speakers that get a stream of their own can be apart: a Sonos group keeps its own time.
    val ownStreams = extras.any { !ExtraOutputs.follows(it, leader) }
    selected?.takeIf { ownStreams }?.let { main ->
        Spacer(Modifier.height(10.dp))
        GlassCard(Modifier.fillMaxWidth(), ROW) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                DelayRow(main.room, delays[main.udn] ?: 0) { AppState.setDelay(main, it) }
                Text(
                    stringResource(R.string.along_hint), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }

    SectionGap()
    GlassCard(Modifier.fillMaxWidth().clip(ROW.here()).clickable(enabled = !searching, role = Role.Button, onClick = onDiscover), ROW) {
        Row(Modifier.padding(horizontal = 16.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (searching) R.string.status_searching else R.string.action_search),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.weight(1f)
            )
            if (searching) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = c.onSurface)
            else SearchGlyph(c.onSurface)
        }
    }
    Spacer(Modifier.height(10.dp))
    var ip by remember { mutableStateOf("") }
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.more_ip), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = ip, onValueChange = { ip = it }, placeholder = { Text("192.168.x.x") },
                    singleLine = true, shape = RoundedCornerShape(14.dp),
                    // Digits and dots, and a colon for a port.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { onAddManual(ip); ip = "" }) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

/**
 * The speakers, one under the other. A tap takes one in or out; the first one taken is the main
 * speaker, whose name stands at the top. Each one that plays has its volume in its row.
 */
@Composable
private fun SpeakerRows(
    speakers: List<Speaker>, selected: Speaker?, extras: List<Speaker>, extraStates: Map<String, OutputState>,
    extraVolumes: Map<String, Int>, delays: Map<String, Int>, searching: Boolean, running: Boolean,
    audioFlowing: Boolean, level: Float, onDiscover: () -> Unit, onSelect: (Speaker) -> Unit,
    volume: Int? = null, muted: Boolean = false, onSetVolume: (Int) -> Unit = {},
    rooms: List<SonosRoom> = emptyList(), roomVolumes: Map<String, Int> = emptyMap()
) {
    val leader = ExtraOutputs.sonosLeader(selected, extras)
    if (speakers.isEmpty()) {
        EmptySpeaker(searching, onDiscover)
    } else {
        speakers.forEachIndexed { i, sp ->
            if (i > 0) Spacer(Modifier.height(10.dp))
            val isSelected = sp.udn == selected?.udn || sp.alternatives.any { it.udn == selected?.udn }
            // As chosen, with the settings kept under its own name.
            val along = extras.firstOrNull { AppState.sameDevice(it, sp) }.takeIf { !isSelected }
            SpeakerRow(
                sp, isSelected, live = isSelected && running, audioFlowing, level,
                along = along?.let {
                    Along(
                        speaker = it,
                        state = extraStates[it.udn].takeIf { running },
                        volume = extraVolumes[it.udn],
                        delayMs = delays[it.udn] ?: 0,
                        inTimeWith = leader?.room?.takeIf { _ -> ExtraOutputs.follows(it, leader) }
                    )
                },
                onToggle = if (selected != null && !isSelected) ({ AppState.toggleExtra(along ?: sp) }) else null,
                // The main speaker's own volume; a Sonos that is not taken can still be set, it may play by itself.
                volume = if (isSelected) volume else roomVolumes[sp.udn].takeIf { along == null },
                muted = isSelected && muted,
                onVolume = when {
                    isSelected -> onSetVolume
                    along == null -> rooms.firstOrNull { it.udn == sp.udn }?.let { room -> { v: Int -> SonosCenter.setVolume(room, v) } }
                    else -> null
                },
                onClick = when {
                    selected == null -> ({ onSelect(sp) })
                    !isSelected -> ({ AppState.toggleExtra(along ?: sp) })
                    // The main speaker steps out, if another is there to take over and nothing is streaming.
                    extras.isNotEmpty() && !running -> ({ AppState.handOver() })
                    else -> null
                }
            )
        }
    }
}

@Composable
private fun statusText(
    running: Boolean, status: String, audioFlowing: Boolean, clients: Int, selected: Speaker?, searching: Boolean
): String = when {
    // The live statuses start with "Live" in every language. Connected means
    // the speaker really fetches the stream, not just that the app sent it there.
    running && status.startsWith("Live") -> stringResource(
        when {
            clients == 0 -> R.string.status_waiting_speaker
            audioFlowing -> R.string.status_connected
            else -> R.string.status_connected_silent
        }
    )
    running -> status
    searching -> stringResource(R.string.status_searching)
    selected == null -> stringResource(R.string.status_no_speaker)
    else -> stringResource(R.string.status_ready)
}

// ---- Speakers -----------------------------------------------------------

/** A speaker that plays along with the selected one, and how it is set. */
private class Along(
    val speaker: Speaker,
    /** Null while no stream runs. */
    val state: OutputState?,
    val volume: Int?,
    val delayMs: Int,
    /** The Sonos it plays in a group with: the system keeps the two in time, nothing to set. */
    val inTimeWith: String?
)

@Composable
private fun SpeakerRow(
    sp: Speaker, selected: Boolean, live: Boolean, audioFlowing: Boolean, level: Float,
    along: Along? = null, onToggle: (() -> Unit)? = null,
    volume: Int? = null, muted: Boolean = false, onVolume: ((Int) -> Unit)? = null, onClick: (() -> Unit)?
) {
    val c = MaterialTheme.colorScheme
    val toggleLabel = stringResource(if (along != null) R.string.along_remove else R.string.along_add, sp.room)
    val muteLabel = stringResource(if (muted) R.string.volume_unmute else R.string.volume_mute)
    // Who plays is a pane of glass, who could play only its outline.
    Box(
        Modifier.fillMaxWidth()
            .then(if (selected || along != null) Modifier.glass(ROW) else Modifier.clip(ROW.here()).border(1.dp, c.outlineVariant, ROW.here()))
            .then(if (onClick != null) Modifier.clickable(onClickLabel = toggleLabel.takeIf { onToggle != null }, onClick = onClick) else Modifier)
    ) {
      Column {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SpeakerPicture(sp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(sp.room, style = MaterialTheme.typography.titleMedium, color = c.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    sp.model.removePrefix("Sonos ") +
                        listOfNotNull(
                            sp.protocol.label?.takeUnless { it in sp.model },
                            "Alpha".takeIf { sp.protocol.alpha }
                        ).joinToString("") { " · $it" },
                    style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (along != null) {
                    Text(
                        stringResource(when (along.state) {
                            OutputState.STARTING -> R.string.along_state_starting
                            OutputState.FAILED -> R.string.along_state_failed
                            OutputState.LEFT -> R.string.along_state_left
                            else -> R.string.along_state_playing
                        }),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (along.state == OutputState.FAILED) c.error else c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            when {
                live -> LiveBars(audioFlowing, level)
                // As wide as the button beside it, so that the ticks stand in one line.
                selected -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CheckGlyph() }
                onToggle != null -> IconSpot(onClick = onToggle, modifier = Modifier.semantics { contentDescription = toggleLabel }) {
                    if (along != null) CheckGlyph() else PlusGlyph()
                }
            }
        }
        if (along == null && volume != null && onVolume != null) {
            Row(Modifier.padding(start = if (selected) 4.dp else 16.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Mute belongs to what plays: the main speaker and all that go with it.
                if (selected) IconSpot(onClick = { AppState.setMuted(!muted) }, modifier = Modifier.semantics { contentDescription = muteLabel }) { VolumeGlyph(muted) }
                else VolumeGlyph(muted = false)
                VolumeLine(
                    null, volume, stringResource(R.string.volume_of, sp.room),
                    Modifier.weight(1f).padding(start = if (selected) 0.dp else 10.dp), dimmed = muted, onChange = onVolume
                )
            }
        }
        if (along != null) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                along.volume?.let { volume ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VolumeGlyph(muted = false)
                        VolumeLine(null, volume, stringResource(R.string.volume_of, sp.room), Modifier.weight(1f).padding(start = 10.dp)) {
                            GroupVolume.set(along.speaker.udn, it)
                        }
                    }
                }
                if (along.inTimeWith != null) {
                    Text(stringResource(R.string.along_in_time, along.inTimeWith),
                        style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                } else {
                    DelayRow(null, along.delayMs) { AppState.setDelay(along.speaker, it) }
                }
            }
        }
      }
    }
}

/** How long a speaker is held back, in steps of 10 ms: the slider for the rough place, the buttons for the exact one. */
@Composable
private fun DelayRow(name: String?, delayMs: Int, onChange: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val less = stringResource(R.string.delay_less)
    val more = stringResource(R.string.delay_more)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.delay_label) + (name?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            TextButton(onClick = { onChange(delayMs - 10) }, enabled = delayMs > 0,
                modifier = Modifier.semantics { contentDescription = less }) { Text("−") }
            Text(stringResource(R.string.delay_value, delayMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR),
                color = c.onSurface, modifier = Modifier.width(56.dp), textAlign = TextAlign.Center)
            TextButton(onClick = { onChange(delayMs + 10) }, enabled = delayMs < LiveStreamServer.MAX_DELAY_MS,
                modifier = Modifier.semantics { contentDescription = more }) { Text("+") }
        }
        LevelSlider(
            delayMs, stringResource(R.string.delay_label), Modifier.fillMaxWidth(), range = 0..LiveStreamServer.MAX_DELAY_MS, step = 10
        ) { onChange(it / 10 * 10) }
    }
}

@Composable
private fun EmptySpeaker(searching: Boolean, onDiscover: () -> Unit) {
    val c = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth().clip(ROW.here()).clickable(onClick = onDiscover), ROW) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(if (searching) R.string.empty_searching else R.string.empty_none),
                style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            if (!searching) {
                Text(stringResource(R.string.empty_hint), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Small heading above a group of rows. */
@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
}

@Composable
private fun SectionGap() {
    Spacer(Modifier.height(24.dp))
}

/** Says why an area has nothing to show. */
@Composable
private fun EmptyNote(text: String) {
    val c = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    }
}

// ---- Mode as a slim toggle ----------------------------------------------

@Composable
private fun ModeToggle(mode: CaptureMode, enabled: Boolean) {
    val c = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(3.dp)) {
            Pill(stringResource(R.string.mode_all_apps), mode == CaptureMode.ALL_APPS,
                enabled && AppState.allAppsSupported, Modifier.weight(1f)) {
                AppState.setMode(CaptureMode.ALL_APPS)
            }
            Pill(stringResource(R.string.mode_standard), mode == CaptureMode.STANDARD, enabled, Modifier.weight(1f)) {
                AppState.setMode(CaptureMode.STANDARD)
            }
        }
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .height(40.dp)
            .background(if (selected) c.surfaceContainerHighest else Color.Transparent, shape)
            .clip(shape)
            .selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                selected -> c.onSurface
                enabled -> c.onSurfaceVariant
                else -> c.onSurfaceVariant.copy(alpha = 0.5f)
            })
    }
}

// ---- The button ---------------------------------------------------------

/** Across the round button. */
private val BUTTON = 70.dp

/**
 * The round button at the bottom of every page, the only thing there that acts and the
 * only thing that glows. A tap starts or stops the stream: a power sign starts it, a square
 * stops it, and while it runs a ring around the button moves with the level. Dragging it
 * sideways sets the volume. Holding it brings up the pages of the app in an arc around
 * it: the finger slides to one and lets go. It gives way under the finger and springs back.
 */
@Composable
private fun PowerButton(
    running: Boolean, canStart: Boolean, audioFlowing: Boolean, level: Float, volume: Int?,
    onStart: () -> Unit, onStop: () -> Unit, menu: RadialMenuState, places: Int,
    onPick: (Int) -> Unit, onNoSpeaker: () -> Unit, modifier: Modifier, focus: FocusRequester
) {
    val c = MaterialTheme.colorScheme
    val active = canStart || running
    // Under the open menu it is dark in either theme.
    val own = LocalGlass.current
    val glass = if (menu.open && !own.flat) DarkGlass else own
    // The cover's colour, if there is one, so light that it still shines.
    val tint = LocalCoverLight.current.colors.firstOrNull()
    val glow by animateColorAsState(tint?.let { lerp(it, Color.White, 0.25f) } ?: glass.glow, tween(1400), label = "glow")
    val sign = when {
        running -> glass.onButtonOn
        active -> glass.onButton
        else -> c.onSurfaceVariant
    }
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.93f else 1f, spring(dampingRatio = 0.55f, stiffness = 500f), label = "press")
    val lvl by animateFloatAsState(if (running && audioFlowing) level.coerceIn(0f, 1f) else 0f,
        tween(140), label = "ring")
    val label = stringResource(if (running) R.string.power_stop else R.string.power_start)
    val holdLabel = stringResource(R.string.power_hold)
    val menuFound by AppState.menuFound.collectAsStateWithLifecycle()

    val stepPx = with(LocalDensity.current) { 5.dp.toPx() }
    val (reachX, reachY) = with(LocalDensity.current) { Radial.reach(places).let { it.first.toPx() to it.second.toPx() } }
    // The gesture below lives as long as the button: it must see these as they are now.
    val toggle by rememberUpdatedState {
        when {
            menu.open -> menu.close()
            // Nothing to start on yet: the tap leads to the speakers.
            !active -> onNoSpeaker()
            else -> {
                haptic.performHapticFeedback(if (running) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                if (running) onStop() else onStart()
            }
        }
    }
    val pick by rememberUpdatedState(onPick)
    // The items can change while the finger is down (a speaker's own pages come once it has
    // answered). That must not end the gesture, so it is not started anew for them.
    val placesNow by rememberUpdatedState(places)
    val reachNow by rememberUpdatedState(reachX to reachY)
    val canSetVolume by rememberUpdatedState(volume != null)
    var focused by remember { mutableStateOf(false) }
    var keyDown by remember { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxHeight()
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) keyDown = false }
            // From a remote control or a keyboard: a press is the tap, holding it brings up the menu.
            .onKeyEvent { event ->
                val enter = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
                if (!enter) return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    if (event.nativeKeyEvent.repeatCount == 0) keyDown = true
                    else if (keyDown && event.nativeKeyEvent.isLongPress) {
                        keyDown = false
                        AppState.noteMenuFound()
                        menu.hover = -1
                        menu.held = false
                        menu.byKey = true
                        menu.open = true
                    }
                } else if (keyDown) {
                    keyDown = false
                    toggle()
                }
                true
            }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    pressed = true
                    var last = down.position
                    try {
                    // Until the finger has rested long enough, it is a tap or the start of a drag.
                    val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var what: String? = null
                        while (what == null) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            what = when {
                                change == null -> "lost"
                                // Held long enough by its own time, but the phone was too busy to notice: no tap, or it would stop the stream.
                                !change.pressed -> if (change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) "tap" else "held, late"
                                else -> {
                                    val moved = change.position - down.position
                                    last = change.position
                                    when {
                                        abs(moved.x) > slop && abs(moved.x) > abs(moved.y) -> "drag"
                                        moved.getDistance() > slop * 2 -> "moved"
                                        else -> null
                                    }
                                }
                            }
                        }
                        what
                    }
                    // In the log, so that a tap that went astray can be told from a choice.
                    if (early != "tap") AppState.log("Button: ${early ?: "held, menu"}")
                    when (early) {
                        "tap" -> toggle()
                        "held, late" -> if (menu.open) menu.close() else {
                            AppState.noteMenuFound()
                            menu.hover = -1
                            menu.open = true
                        }
                        "drag" -> if (canSetVolume && !menu.open) {
                            var carried = 0f
                            menu.dragging = true
                            haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                carried += change.position.x - last.x
                                last = change.position
                                change.consume()
                                val steps = (carried / stepPx).toInt()
                                if (steps != 0) {
                                    carried -= steps * stepPx
                                    if (AppState.stepVolume(steps)) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                                }
                            }
                            menu.dragging = false
                        }
                        // Held: the menu comes up, and the finger, still down, chooses.
                        null -> {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            AppState.noteMenuFound()
                            menu.hover = -1
                            menu.held = true
                            menu.open = true
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                val from = change.position - middle
                                val at = Radial.pick(from.x, from.y, reachNow.first, reachNow.second, placesNow)
                                if (at != menu.hover) {
                                    menu.hover = at
                                    if (at >= 0) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                            }
                            val chosen = menu.hover
                            menu.held = false
                            // Let go on an item: go there. Let go on the button: the menu stays, to be tapped.
                            if (chosen >= 0) {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                menu.close()
                                AppState.log("Button: let go on item ${chosen + 1} of $placesNow")
                                pick(chosen)
                            }
                        }
                    }
                    } catch (e: Exception) {
                        AppState.log("Button: gesture ended by ${e.javaClass.simpleName}")
                        throw e
                    } finally {
                        // Also when the gesture is taken away half way: nothing may stay "held".
                        pressed = false
                        menu.dragging = false
                        menu.held = false
                    }
                }
            }
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick { toggle(); true }
                onLongClick(holdLabel) {
                    AppState.noteMenuFound()
                    menu.hover = -1
                    menu.held = false
                    menu.open = true
                    true
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(BUTTON)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .drawBehind {
                    val edge = size.minDimension / 2
                    if (running && !glass.flat) {
                        // The light it gives while the stream runs, even in silence; with sound it moves with it.
                        val far = edge * (1.6f + lvl * 0.5f)
                        val strong = 0.3f + lvl * 0.3f
                        drawCircle(Brush.radialGradient(
                            0f to glow.copy(alpha = strong), edge / far to glow.copy(alpha = strong), 1f to glow.copy(alpha = 0f),
                            center = center, radius = far
                        ), far)
                    }
                    if (focused) drawCircle(c.primary, edge + 7.dp.toPx(), style = Stroke(3.dp.toPx()))
                }
                .then(when {
                    running -> Modifier.clip(CircleShape).background(Brush.verticalGradient(glass.buttonOn))
                    // Clear glass: what scrolls by dissolves before it gets here (see dissolves), so only the ground shines through.
                    else -> Modifier.buttonGlass(glass)
                })
        )
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
            if (running) StopGlyph(sign) else PowerGlyph(sign)
        }
        // Until the menu has been opened once, a word about where it is.
        AnimatedVisibility(
            !menuFound && !menu.dragging && !menu.open, Modifier.offset(y = (-62).dp).wrapContentSize(unbounded = true),
            enter = fadeIn(), exit = fadeOut()
        ) {
            Text(
                stringResource(R.string.radial_coach), style = MaterialTheme.typography.labelSmall,
                color = c.onSurfaceVariant, maxLines = 1, softWrap = false
            )
        }
        // What the drag is doing, above the finger.
        AnimatedVisibility(
            menu.dragging && volume != null,
            // Wider than the button it belongs to.
            Modifier.offset(y = (-72).dp).wrapContentSize(unbounded = true),
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f)
        ) {
            GlassCard(shape = CircleShape, solid = true) {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { (volume ?: 0) / 100f }, modifier = Modifier.width(120.dp),
                        color = c.primary, trackColor = c.outlineVariant
                    )
                    Text(
                        "${volume ?: 0}", style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR),
                        color = c.onSurface, textAlign = TextAlign.End, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(start = 12.dp).width(36.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun IconSpot(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/**
 * Message; tapping dismisses it. It lies on top of the controls, so plain messages
 * hide by themselves. Errors with a code stay: they come with the report.
 */
@Composable
private fun Snackbar(text: String, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val withReport = Regex("SL-[A-Z][0-9]").containsMatchIn(text)
    LaunchedEffect(text) {
        if (withReport) return@LaunchedEffect
        delay((2500L + text.length * 50L).coerceAtMost(10_000L))
        AppState.message.value = null
    }
    val shape = RoundedCornerShape(18.dp).here()
    GlassCard(modifier.padding(horizontal = 24.dp).clip(shape).clickable { AppState.message.value = null }, shape, solid = true) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onSurface, textAlign = TextAlign.Center)
            Diagnose.Code.fromText(text)?.let { code ->
                Text(stringResource(code.help), Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            if (withReport) {
                Row {
                    TextButton(onClick = { Diagnose.share(context) }) { Text(stringResource(R.string.report_share)) }
                    TextButton(onClick = { Diagnose.saveToDownloads(context) }) { Text(stringResource(R.string.report_save)) }
                }
            }
        }
    }
}

// ---- Settings: capture, phone, log, hints, licenses --------------------

@Composable
private fun SettingsPage(mode: CaptureMode, running: Boolean, selected: Speaker?, editHome: Boolean, onEditHome: () -> Unit, onLicenses: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val muteLocal by AppState.muteLocal.collectAsStateWithLifecycle()
    val nowPlayingOn by NowPlaying.enabled.collectAsStateWithLifecycle()
    val automationOn by AppState.automationAllowed.collectAsStateWithLifecycle()
    val volumeKeys by AppState.volumeKeys.collectAsStateWithLifecycle()
    val startWithApp by AppState.startWithApp.collectAsStateWithLifecycle()
    val reserveMs by AppState.reserveMs.collectAsStateWithLifecycle()
    val report by AppState.report.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }

    SectionLabel(stringResource(R.string.settings_capture))
    ModeToggle(mode, enabled = !running)
    Text(
        stringResource(when {
            !AppState.allAppsSupported -> R.string.mode_all_apps_unavailable
            mode == CaptureMode.ALL_APPS -> R.string.mode_all_apps_hint
            else -> R.string.mode_standard_hint
        }),
        style = MaterialTheme.typography.labelSmall,
        color = c.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)
    )
    if (mode == CaptureMode.STANDARD) OnlyAppRow(running)

    SectionGap()
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.more_mute), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                    Text(stringResource(R.string.more_mute_hint),
                        style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                }
                Switch(
                    checked = muteLocal, enabled = !running,
                    onCheckedChange = { AppState.setMuteLocal(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = c.primary, checkedThumbColor = c.onPrimary)
                )
            }
            SwitchRow(stringResource(R.string.more_now_playing), stringResource(R.string.more_now_playing_hint),
                nowPlayingOn) { NowPlaying.setAccess(context, it) }
            SwitchRow(stringResource(R.string.more_automation), stringResource(R.string.more_automation_hint),
                automationOn) { AppState.setAutomationAllowed(it) }
            QuietStopRow()
        }
    }

    SectionGap()
    SectionLabel(stringResource(R.string.settings_look))
    LookChoice()

    SectionGap()
    SectionLabel(stringResource(R.string.settings_connection))
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)) {
            Text(stringResource(R.string.settings_reserve), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
            Text(stringResource(R.string.settings_reserve_hint), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val names = listOf(R.string.reserve_short, R.string.reserve_medium, R.string.reserve_long)
                RESERVE_CHOICES_MS.forEachIndexed { at, ms ->
                    TextPill(stringResource(names[at]), reserveMs == ms) { AppState.setReserve(ms) }
                }
            }
        }
    }

    Spacer(Modifier.height(10.dp))
    SystemCheckCard()

    SectionGap()
    SectionLabel(stringResource(R.string.settings_player))
    PlayerSettingsCard()

    SectionGap()
    SectionLabel(stringResource(R.string.settings_handling))
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            // The retro player has its own start page.
            if (editHome) Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_home), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                    Text(stringResource(R.string.settings_home_hint),
                        style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                }
                TextButton(onClick = onEditHome) { Text(stringResource(R.string.settings_home_edit)) }
            }
            SwitchRow(stringResource(R.string.settings_volume_keys), stringResource(R.string.settings_volume_keys_hint),
                volumeKeys) { AppState.setVolumeKeys(it) }
            SwitchRow(stringResource(R.string.settings_start_with_app), stringResource(R.string.settings_start_with_app_hint),
                startWithApp) { AppState.setStartWithApp(it) }
            if (SunusWidget.canBeOffered(context)) {
                ActionRow(stringResource(R.string.settings_widget), stringResource(R.string.settings_widget_hint)) {
                    TextButton(onClick = { SunusWidget.offer(context) }) { Text(stringResource(R.string.settings_tile_add)) }
                }
            }
            if (LiveTile.canBeOffered) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_tile), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                        Text(stringResource(R.string.settings_tile_hint),
                            style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                    }
                    TextButton(onClick = { LiveTile.offer(context) }) { Text(stringResource(R.string.settings_tile_add)) }
                }
            }
        }
    }

    SectionGap()
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.log_title), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
            Text(stringResource(R.string.log_hint), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Row {
                TextButton(onClick = { Diagnose.shareLog(context) }) { Text(stringResource(R.string.log_share)) }
                TextButton(onClick = { Diagnose.saveLog(context) }) { Text(stringResource(R.string.save_downloads)) }
            }
            if (report != null) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant)
                Text(stringResource(R.string.last_report), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                Text(
                    report!!.lineSequence().drop(1).take(2).joinToString("\n") { it.substringAfter(":").trim() },
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurface
                )
                Row {
                    TextButton(onClick = { Diagnose.share(context) }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { Diagnose.saveToDownloads(context) }) { Text(stringResource(R.string.save_downloads)) }
                }
            }
        }
    }

    SectionGap()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selected?.protocol == SpeakerProtocol.SONOS) Hint(stringResource(R.string.hint_upnp))
        Hint(stringResource(R.string.hint_button))
        Hint(stringResource(R.string.hint_lossless))
        if (mode == CaptureMode.ALL_APPS) Hint(stringResource(R.string.hint_all_apps))
    }

    SectionGap()
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onLicenses) { Text(stringResource(R.string.licenses)) }
        Spacer(Modifier.weight(1f))
        Text(stringResource(R.string.settings_version, version), style = MaterialTheme.typography.labelSmall,
            color = c.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---- Pairing (All apps mode) --------------------------------------------

@Composable
private fun PairingDialog(onStartPairing: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val busy by AppState.adbBusy.collectAsStateWithLifecycle()
    val adbMessage by AppState.adbMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current

    BackHandler { AppState.requestPairing.value = false }
    Box(
        Modifier.fillMaxSize().holdsFocus().background(Color(0xCC000000)).pointerInput(Unit) {}.imePadding().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(Modifier.widthIn(max = 560.dp).fillMaxWidth(), RoundedCornerShape(28.dp), solid = true) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(stringResource(R.string.pair_title), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                Text(stringResource(R.string.pair_steps),
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                Text(stringResource(R.string.pair_hint),
                    style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)

                Text(stringResource(R.string.pair_code_hint),
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurface)

                adbMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.primary) }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { AppState.requestPairing.value = false }) { Text(stringResource(R.string.close)) }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = onStartPairing,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary)
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.onPrimary)
                        else Text(stringResource(R.string.pair_start))
                    }
                }
                // "⋯" is out of reach behind this dialog, and setup is when a log helps most.
                TextButton(onClick = { Diagnose.shareLog(context) }) { Text(stringResource(R.string.log_share)) }
            }
        }
    }
}
