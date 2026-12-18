package de.tomkainz.sonoslive

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.tomkainz.sonoslive.sound.EqPreset
import de.tomkainz.sonoslive.sound.SoundSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the screen shows: the start page, or one thing from the menu. */
internal enum class Page { HOME, MUSIC, PARTY, SPEAKERS, ROOMS, SCENES, EQ, ROOM, SPEAKER_SOUND, ANNOUNCE, SLEEP, ALARMS, SETTINGS }

// ---- Top bar and menu -----------------------------------------------------

/**
 * On the right the settings. In the middle the speaker, which opens the list to choose
 * another, or the name of the page with the way back on the left.
 */
@Composable
internal fun TopBar(
    title: String?, speaker: String?, onBack: () -> Unit, onSpeaker: () -> Unit, onSettings: () -> Unit, onMenu: (() -> Unit)? = null
) {
    val c = MaterialTheme.colorScheme
    val menuLabel = stringResource(R.string.menu_open)
    val backLabel = stringResource(R.string.menu_home)
    val settingsLabel = stringResource(R.string.settings_title)
    val heading = MaterialTheme.typography.headlineMedium.copy(fontSize = 23.sp, lineHeight = 30.sp)
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp).heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The pages are reached from the button at the bottom: by holding it, or from here by a tap,
        // for those who do not hold buttons. On a page, this is the way back.
        if (title != null) RoundSpot(backLabel, onBack) { BackGlyph(c.onBackground) }
        else if (onMenu != null) RoundSpot(menuLabel, onMenu) { Symbol(Sign.LIST, c.onBackground, 23.dp) }
        else Spacer(Modifier.width(48.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (title != null) {
                Text(title, style = heading, color = c.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button, onClick = onSpeaker)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        speaker ?: stringResource(R.string.status_no_speaker), style = heading, color = c.onBackground,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(7.dp))
                    ChevronGlyph()
                }
            }
        }
        RoundSpot(settingsLabel, onSettings) { GearGlyph(c.onBackground) }
    }
}

/** A round pane of glass with a sign, a little smaller than the spot that can be tapped. */
@Composable
private fun RoundSpot(label: String, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    val touches = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).clickable(touches, indication = null, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(42.dp).glass(CircleShape).indication(touches, LocalIndication.current), contentAlignment = Alignment.Center) { glyph() }
    }
}

// ---- Start page -----------------------------------------------------------

@Composable
internal fun HomePage(
    layout: List<HomeBlock>, editing: Boolean, onEdit: (Boolean) -> Unit,
    selected: Speaker?, extras: List<Speaker>, extraStates: Map<String, OutputState>, speakers: List<Speaker>,
    running: Boolean, status: String,
    volume: Int?, muted: Boolean, onSetVolume: (Int) -> Unit,
    nowPlaying: NowPlayingInfo?, nowPlayingOn: Boolean, musicActive: Boolean,
    sonosPlaying: SonosPlaying?, sonosInputs: Set<SonosPlaying.Source>, sonosBusy: Boolean,
    sound: SoundSettings, sleepLeft: Int?, places: List<RadialItem>,
    onStart: () -> Unit, onPage: (Page) -> Unit, onEditScene: (Scene?) -> Unit, onRunScene: (Scene) -> Unit
) {
    if (editing) {
        HomeEditor(layout) { onEdit(false) }
        return
    }
    val c = MaterialTheme.colorScheme
    val isSonos = selected?.protocol == SpeakerProtocol.SONOS
    // What the Sonos plays by itself. While the stream runs, it plays the stream.
    val own = sonosPlaying?.takeIf { isSonos && it.own(running) }
    val names = listOfNotNull(selected?.room) + extras.map { it.room }
    val where = listOfNotNull(
        names.take(2).joinToString(" + ").takeIf { it.isNotEmpty() }?.let { if (names.size > 2) "$it +${names.size - 2}" else it },
        status
    ).joinToString(" · ")
    val onSpeakers = { onPage(Page.SPEAKERS) }

    val playerActive by Player.active.collectAsStateWithLifecycle()
    val source by AppState.source.collectAsStateWithLifecycle()
    var editingApps by rememberSaveable { mutableStateOf(false) }

    // The parts the user has chosen, in the user's order.
    layout.forEachIndexed { at, block ->
        when (block) {
            HomeBlock.NOW -> {
                if (at > 0) Spacer(Modifier.height(18.dp))
                // The player's own card while it is what the stream carries; otherwise what the phone or the speaker plays.
                if (playerActive) PlayerCard(where, volume.takeIf { selected != null }, muted, onSetVolume)
                else PlayCard(
                    where, nowPlaying, nowPlayingOn, musicActive, own, sonosBusy,
                    volume.takeIf { selected != null }, muted, onSetVolume
                )
            }

            HomeBlock.APPS -> HomeSection(
                stringResource(R.string.home_apps),
                stringResource(if (editingApps) R.string.apps_done else R.string.apps_edit), { editingApps = !editingApps }
            ) { AppsRow(editingApps, running, selected != null, onStart) }

            HomeBlock.SOURCES -> HomeSection(stringResource(R.string.home_sources)) {
                Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The phone's own sound, captured. While the player plays, a tap changes over to it.
                    SourceButton(stringResource(R.string.source_phone), source?.captures == true, selected != null || running,
                        { if (source?.captures != true) onStart() }) {
                        PhoneGlyph(it, 22.dp)
                    }
                    // Music that lies on the phone, played by the app itself: needs nothing set up.
                    SourceButton(stringResource(R.string.music_title), playerActive, true, { onPage(Page.MUSIC) }) { NoteGlyph(it, 21.dp) }
                    if (isSonos && SonosPlaying.Source.TV in sonosInputs) {
                        SourceButton(stringResource(R.string.sonos_tv), own?.source == SonosPlaying.Source.TV, !sonosBusy,
                            { SonosCenter.playInput(SonosPlaying.Source.TV) }) { TvGlyph(it, 21.dp) }
                    }
                    if (isSonos && SonosPlaying.Source.LINE_IN in sonosInputs) {
                        SourceButton(stringResource(R.string.sonos_line_in), own?.source == SonosPlaying.Source.LINE_IN, !sonosBusy,
                            { SonosCenter.playInput(SonosPlaying.Source.LINE_IN) }) { PlugGlyph(it, 21.dp) }
                    }
                    // Only when the Sonos has something of its own to go on with: Sunus cannot load anything onto it.
                    val music = own?.takeIf { it.source == SonosPlaying.Source.RADIO || it.source == SonosPlaying.Source.MUSIC }
                    if (music != null) {
                        SourceButton(stringResource(R.string.source_sonos), true, !sonosBusy,
                            { if (!music.playing) SonosCenter.playPause() }) { NoteGlyph(it, 21.dp) }
                    }
                }
            }

            HomeBlock.OUTPUTS -> HomeSection(stringResource(R.string.home_outputs), stringResource(R.string.outputs_all), onSpeakers) {
                Outputs(selected, extras, extraStates, speakers, running, onSpeakers)
            }

            HomeBlock.SCENES -> ScenesBlock({ onPage(Page.SCENES) }, { onEditScene(null) }, onRunScene)

            HomeBlock.ANNOUNCE -> AnnounceBlock()

            HomeBlock.SOUND -> HomeSection(stringResource(R.string.section_sound), stringResource(R.string.eq_title), { onPage(Page.EQ) }) {
                val preset = EqPreset.of(sound.bands).takeIf { sound.on }
                Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EqPreset.entries.forEach { p ->
                        // Flat with the equalizer off sounds the same as flat with it on.
                        val chosen = p == preset || (p == EqPreset.FLAT && !sound.on)
                        TextPill(stringResource(PRESET_NAMES.getValue(p)), chosen) {
                            Sound.update(sound.copy(on = true, bands = p.bands))
                        }
                    }
                }
            }

            HomeBlock.SLEEP -> SleepBlock(sleepLeft, usable = selected != null && (isSonos || running)) { onPage(Page.SLEEP) }

            HomeBlock.MUSIC -> MusicBlock { onPage(Page.MUSIC) }

            HomeBlock.PAGES -> HomeSection(stringResource(R.string.home_pages)) {
                Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    places.filter { it.page != Page.HOME }.forEach { place -> LinkPill(place.label) { onPage(place.page) } }
                }
            }
        }
    }

    if (layout.isEmpty()) {
        Text(
            stringResource(R.string.home_empty), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 48.dp, start = 24.dp, end = 24.dp)
        )
    }
    // The way to one's own page: quiet, under everything, and beside the button rather than behind it.
    val editLabel = stringResource(R.string.home_edit)
    Box(Modifier.fillMaxWidth().padding(top = 22.dp), contentAlignment = if (layout.isEmpty()) Alignment.Center else Alignment.CenterStart) {
        Text(
            stringResource(R.string.settings_home_edit), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
            modifier = Modifier
                .clip(CircleShape)
                .border(1.dp, c.outlineVariant, CircleShape)
                .clickable(role = Role.Button) { onEdit(true) }
                .semantics { contentDescription = editLabel }
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )
    }
}

/** A part of the start page: its name, on the right where more of it is, and under that the thing itself. */
@Composable
internal fun HomeSection(title: String, action: String? = null, onAction: () -> Unit = {}, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleLarge,
                color = c.onBackground, modifier = Modifier.weight(1f))
            if (action != null) {
                Text(
                    action, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(start = 16.dp, end = 2.dp, top = 14.dp, bottom = 14.dp)
                )
            }
        }
        content()
    }
}

/** With larger letters the tiles get wider, or the names under them would break inside a word. */
@Composable
private fun largeText(): Float = LocalDensity.current.fontScale.coerceIn(1f, 1.8f)

/** A source with its sign. The one that plays is the one filled with light. */
@Composable
private fun SourceButton(
    label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit, glyph: @Composable (Color) -> Unit
) {
    val c = MaterialTheme.colorScheme
    SignPill(
        label, when {
            selected -> LocalGlass.current.onLit
            enabled -> c.onSurface
            else -> c.onSurfaceVariant.copy(alpha = 0.5f)
        },
        Modifier.glass(CircleShape, lit = selected).selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick), glyph
    )
}

/** A sign and a word in a pill. [modifier] makes the pill and says what a tap does. */
@Composable
internal fun SignPill(text: String, ink: Color, modifier: Modifier, glyph: (@Composable (Color) -> Unit)?) {
    Row(
        modifier.heightIn(min = 48.dp).padding(start = if (glyph != null) 14.dp else 18.dp, end = 17.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (glyph != null) {
            glyph(ink)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp), maxLines = 1, color = ink)
    }
}

/**
 * Where it plays: a row for each speaker the sound goes to, and under them, smaller, those it
 * could go to as well. A tap on one of these takes it along.
 */
@Composable
private fun Outputs(
    selected: Speaker?, extras: List<Speaker>, extraStates: Map<String, OutputState>, speakers: List<Speaker>, running: Boolean,
    onSpeakers: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val others = speakers.filterNot { AppState.sameDevice(it, selected) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutputRow(
            selected?.room ?: stringResource(R.string.status_no_speaker), silent = selected == null, onSpeakers,
            stringResource(R.string.section_speaker), onSpeakers
        ) { PlusGlyph(c.onSurface) }
        extras.forEach { speaker ->
            val out = running && extraStates[speaker.udn].let { it == OutputState.FAILED || it == OutputState.LEFT }
            OutputRow(
                speaker.room, silent = out, onSpeakers, stringResource(R.string.along_remove, speaker.room), { AppState.toggleExtra(speaker) }
            ) { CloseGlyph(c.onSurface) }
        }
        val free = others.filter { row -> extras.none { AppState.sameDevice(it, row) } }
        if (free.isNotEmpty() || (selected != null && others.size > 1)) Row(
            Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selected != null && others.size > 1) {
                val all = free.isEmpty()
                val label = stringResource(R.string.along_all_label)
                SignPill(
                    stringResource(R.string.along_all), if (all) LocalGlass.current.onLit else c.onSurface,
                    Modifier.glass(CircleShape, lit = all).selectable(all, role = Role.Checkbox) { AppState.setAllAlong(!all) }
                        .semantics { contentDescription = label }
                ) { if (all) Symbol(Sign.CHECK, it, 18.dp) else Symbol(Sign.PLUS, it, 18.dp) }
            }
            free.forEach { speaker ->
                val label = if (selected == null) speaker.room else stringResource(R.string.along_add, speaker.room)
                SignPill(
                    speaker.room, c.onSurface,
                    Modifier.glass(CircleShape).clickable(role = Role.Button) {
                        if (selected == null) AppState.select(speaker) else AppState.toggleExtra(speaker)
                    }.semantics { contentDescription = label }
                ) { if (selected == null) SpeakerGlyph(it, 20.dp) else Symbol(Sign.PLUS, it, 18.dp) }
            }
        }
    }
}

/** A speaker the sound goes to, with one thing that can be done about it on the right. */
@Composable
private fun OutputRow(
    name: String, silent: Boolean, onClick: () -> Unit, actionLabel: String, onAction: () -> Unit, glyph: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).glass(ROW).clickable(role = Role.Button, onClick = onClick).padding(start = 17.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Symbol(if (silent) Sign.MUTED else Sign.LOUD, if (silent) c.onSurfaceVariant else c.onSurface, 25.dp)
        Text(
            name, style = MaterialTheme.typography.titleMedium, color = if (silent) c.onSurfaceVariant else c.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
        )
        Box(
            Modifier.size(width = 56.dp, height = 48.dp).clickable(touches, indication = null, role = Role.Button, onClick = onAction)
                .semantics { contentDescription = actionLabel },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(width = 54.dp, height = 34.dp).clip(CircleShape).background(LocalGlass.current.track)
                    .indication(touches, LocalIndication.current),
                contentAlignment = Alignment.Center
            ) { glyph() }
        }
    }
}

@Composable
internal fun TextPill(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier
            .heightIn(min = 46.dp)
            .glass(CircleShape, lit = selected)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) LocalGlass.current.onLit else c.onSurface
        )
    }
}

/** Leads somewhere: a pill that is never the chosen one. */
@Composable
internal fun LinkPill(text: String, sign: Sign? = null, onClick: () -> Unit) {
    SignPill(
        text, MaterialTheme.colorScheme.onSurface, Modifier.glass(CircleShape).clickable(role = Role.Button, onClick = onClick),
        sign?.let { { ink -> Symbol(it, ink, 21.dp) } }
    )
}

// ---- Apps -----------------------------------------------------------------

/**
 * The music apps, each with its own icon: a tap opens the app and, if the user wants
 * that, starts the stream too. While editing, a tap takes the app off the page.
 */
@Composable
private fun AppsRow(editing: Boolean, running: Boolean, canStart: Boolean, onStart: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val apps by Shortcuts.apps.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val addLabel = stringResource(R.string.apps_add)
    val open = rememberAppOpener(running, canStart, onStart)
    BoxWithConstraints {
    // Four lie evenly from edge to edge; of more, the next one looks in from the side.
    val tile = maxOf(APP * largeText(), 74.dp.coerceAtMost(maxWidth / 4))
    val fits = (tile + 4.dp) * (apps.size + 1) <= maxWidth + 4.dp
    val gap = if (fits) 0.dp else ((maxWidth - tile * 4.45f) / 4).coerceAtLeast(6.dp)
    Row(
        if (fits) Modifier.fillMaxWidth() else Modifier.sideways(rememberScrollState()),
        horizontalArrangement = when {
            !fits -> Arrangement.spacedBy(gap)
            apps.size >= 3 -> Arrangement.SpaceBetween
            // Few of them keep the places they would have among four.
            else -> Arrangement.spacedBy(((maxWidth - tile * 4) / 3).coerceAtLeast(4.dp))
        }
    ) {
        apps.forEach { pkg ->
            val name = remember(pkg) { Shortcuts.label(pkg) }
            val icon = remember(pkg) { Shortcuts.sign(pkg) }
            // In black and white the apps bring the colour: each with its icon as the phone shows it.
            val colored = if (LocalGlass.current.flat) remember(pkg) { Shortcuts.icon(pkg, Shortcuts.TILE_PX) } else null
            val label = if (editing) stringResource(R.string.apps_remove, name) else stringResource(R.string.apps_open, name)
            AppTile(name, label, tile, onClick = { if (editing) Shortcuts.remove(pkg) else open(pkg) }) {
                if (colored != null) Image(colored, contentDescription = null, modifier = Modifier.size(APP))
                else Box(Modifier.size(APP).glass(CircleShape), contentAlignment = Alignment.Center) {
                    // In the colours of the page. An app without a sign of its own in one colour shows its icon in greys.
                    if (icon != null) Image(
                        icon.picture, contentDescription = null, modifier = Modifier.size(if (icon.plain) APP else 44.dp).clip(CircleShape).then(if (icon.plain) Modifier.shaded() else Modifier),
                        colorFilter = if (icon.plain) null else GREYS
                    ) else NoteGlyph(c.onSurfaceVariant)
                }
                if (editing) {
                    Box(
                        Modifier.align(Alignment.TopEnd).size(22.dp).background(c.surfaceBright, CircleShape)
                            .border(1.dp, c.outline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) { Box(Modifier.size(width = 10.dp, height = 2.dp).background(c.onSurface)) }
                }
            }
        }
        AppTile(stringResource(R.string.apps_new), addLabel, tile, onClick = { picking = true }) {
            val dash = c.outline
            Box(
                Modifier.size(APP).drawBehind {
                    drawRoundRect(
                        dash, cornerRadius = CornerRadius(22.dp.toPx()),
                        style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                    )
                },
                contentAlignment = Alignment.Center
            ) { PlusGlyph(c.onSurface) }
        }
    }
    }
    if (picking) AppPicker { picking = false }
}

/** Opens an app, and starts the stream with it if that is wanted. */
@Composable
internal fun rememberAppOpener(running: Boolean, canStart: Boolean, onStart: () -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val startWithApp by AppState.startWithApp.collectAsStateWithLifecycle()
    // The app to open once the stream runs: a start can first ask for something.
    var waiting by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(waiting, running) {
        val pkg = waiting ?: return@LaunchedEffect
        if (running) {
            waiting = null
            Shortcuts.open(context, pkg)
        } else {
            delay(START_WAIT_MS)
            waiting = null
        }
    }
    val open = { pkg: String ->
        if (!Shortcuts.open(context, pkg)) AppState.message.value = AppState.text(R.string.apps_open_failed, Shortcuts.label(pkg))
    }
    return { pkg ->
        when {
            !startWithApp || running || !canStart -> open(pkg)
            // Nothing will be asked: start, and go to the app at once.
            AppState.mode.value == CaptureMode.ALL_APPS && AppState.adbPaired.value -> {
                AppState.log("App tile: starting the stream with the app")
                onStart()
                open(pkg)
            }
            else -> {
                AppState.log("App tile: starting the stream, the app opens when it runs")
                waiting = pkg
                onStart()
            }
        }
    }
}

/** Across an app's circle. */
private val APP = 66.dp

/** Fills what is drawn with light from above that takes on a little of the cover's colour further down. */
@Composable
private fun Modifier.shaded(): Modifier {
    val ink = MaterialTheme.colorScheme.onSurface
    val cover = LocalCoverLight.current.colors.firstOrNull()
    val low = if (LocalGlass.current.dark) lerp(cover ?: Color(0xFFB9BFC7), Color.White, 0.72f) else lerp(cover ?: Color(0xFF4A4E54), Color.Black, 0.55f)
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0.3f to ink, 0.8f to low), blendMode = BlendMode.SrcIn)
    }
}

/** For icons that are there in colours only. */
private val GREYS = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

@Composable
private fun AppTile(name: String, label: String, wide: Dp, onClick: () -> Unit, picture: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    Column(
        Modifier
            .width(wide)
            .clickable(touches, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(APP), contentAlignment = Alignment.Center) {
            picture()
            // On top and round, without cutting the corners off what is below it.
            Box(Modifier.matchParentSize().clip(CircleShape).indication(touches, LocalIndication.current))
        }
        Text(
            name, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 7.dp, bottom = 2.dp)
        )
    }
}

/** Every app that can be opened, to choose one for the start page. */
@Composable
internal fun AppPicker(
    title: Int = R.string.apps_pick_title, hint: Int = R.string.apps_pick_hint,
    all: Boolean = false, onPick: (String) -> Unit = { Shortcuts.add(it) }, onClose: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val list by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { Shortcuts.installed(all) } }
    Dialog(onDismissRequest = onClose) {
        GlassCard(shape = RoundedCornerShape(28.dp), solid = true) {
            Column(Modifier.padding(top = 22.dp, bottom = 10.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium,
                    color = c.onSurface, modifier = Modifier.padding(horizontal = 24.dp))
                Text(stringResource(hint), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 10.dp))
                val apps = list
                if (apps == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = c.onSurface)
                    }
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(apps, key = { it.pkg }) { app ->
                            val icon = remember(app.pkg) { Shortcuts.icon(app.pkg) }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        onPick(app.pkg)
                                        onClose()
                                    }
                                    .padding(horizontal = 24.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (icon != null) {
                                    Image(icon, contentDescription = null, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)))
                                } else {
                                    Box(Modifier.size(40.dp).background(c.surfaceContainer, RoundedCornerShape(10.dp)))
                                }
                                Spacer(Modifier.width(14.dp))
                                Text(app.label, style = MaterialTheme.typography.bodyMedium, color = c.onSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
                }
            }
        }
    }
}

/** How long an app waits for the stream it asked for before it gives up on opening. */
private const val START_WAIT_MS = 20_000L
