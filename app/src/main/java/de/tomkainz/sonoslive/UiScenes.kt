package de.tomkainz.sonoslive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// ---- Scenes: a state of everything under a name -----------------------------

@Composable
private fun sourceName(source: SceneSource, app: String?): String? = when (source) {
    SceneSource.NOTHING -> null
    SceneSource.PHONE -> app?.let { Shortcuts.label(it) } ?: stringResource(R.string.source_phone)
    SceneSource.MUSIC -> stringResource(R.string.scene_music)
    SceneSource.TV -> stringResource(R.string.sonos_tv)
    SceneSource.LINE_IN -> stringResource(R.string.sonos_line_in)
}

/** What a scene does, in one line. */
@Composable
private fun sceneSummary(scene: Scene): String = listOfNotNull(
    (listOf(scene.main) + scene.extras).joinToString(" + ") { it.room },
    sourceName(scene.source, scene.app),
    scene.sleep?.let { stringResource(R.string.home_sleep_minutes, it) }
).joinToString(" · ")

/** On the start page: every scene one tap away, and the way to a new one. */
@Composable
internal fun ScenesBlock(onAll: () -> Unit, onNew: () -> Unit, onRun: (Scene) -> Unit) {
    val c = MaterialTheme.colorScheme
    val scenes by Scenes.all.collectAsStateWithLifecycle()
    val running by Scenes.running.collectAsStateWithLifecycle()
    HomeSection(stringResource(R.string.scenes_title), stringResource(R.string.outputs_all).takeIf { scenes.isNotEmpty() }, onAll) {
        Row(Modifier.sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            scenes.forEach { scene ->
                val label = stringResource(R.string.scene_run, scene.name)
                SignPill(
                    scene.name, c.onSurface,
                    Modifier.glass(CircleShape).clickable(enabled = running == null, role = Role.Button) { onRun(scene) }
                        .semantics { contentDescription = label }
                ) {
                    if (running == scene.id) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = it)
                    else Symbol(Sign.STACKED, it, 20.dp)
                }
            }
            LinkPill(stringResource(R.string.scene_save_now), Sign.BOOKMARK, onNew)
            if (scenes.isEmpty()) LinkPill(stringResource(R.string.scenes_menu), Sign.STACK, onAll)
        }
    }
}

@Composable
internal fun ScenesPage(onEdit: (Scene?) -> Unit, onRun: (Scene) -> Unit) {
    val c = MaterialTheme.colorScheme
    val scenes by Scenes.all.collectAsStateWithLifecycle()
    val running by Scenes.running.collectAsStateWithLifecycle()
    Text(stringResource(R.string.scenes_hint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 14.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        scenes.forEach { scene ->
            val edit = stringResource(R.string.scene_edit_named, scene.name)
            GlassCard(Modifier.fillMaxWidth(), ROW) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).clickable(enabled = running == null, role = Role.Button) { onRun(scene) }
                            .padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(40.dp).background(c.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                            if (running == scene.id) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.onSurface)
                            else PlayGlyph(c.onSurface)
                        }
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(scene.name, style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sceneSummary(scene), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconSpot({ onEdit(scene) }, Modifier.semantics { contentDescription = edit }) { EditGlyph(c.onSurfaceVariant) }
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        if (scenes.size < Scenes.MOST) {
            Surface(Modifier.fillMaxWidth().clip(ROW.here()).clickable(role = Role.Button) { onEdit(null) }, shape = ROW.here(), color = Color.Transparent,
                border = androidx.compose.foundation.BorderStroke(1.dp, c.outlineVariant)) {
                Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { PlusGlyph(c.onSurface) }
                    Text(stringResource(R.string.scene_save_now), style = MaterialTheme.typography.bodyMedium, color = c.onSurface,
                        modifier = Modifier.padding(start = 14.dp))
                }
            }
        }
    }
}

/** Name, source and timer of a scene. [existing] null: a new one, made of the way everything is right now. */
@Composable
internal fun SceneDialog(existing: Scene?, inputs: Set<SonosPlaying.Source>, onClose: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val first = remember { existing ?: Scenes.snapshot() } ?: return onClose()
    var scene by remember { mutableStateOf(first) }
    val apps by Shortcuts.apps.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val ideas = remember { resources.getStringArray(R.array.scene_ideas).toList() }
    val heading = MaterialTheme.typography.labelSmall
    Box(
        Modifier.fillMaxSize().holdsFocus().background(Color(0xCC000000)).pointerInput(Unit) {}.statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(Modifier.widthIn(max = 560.dp).fillMaxWidth(), RoundedCornerShape(28.dp), solid = true) {
            Column(Modifier.padding(vertical = 20.dp)) {
                Text(stringResource(if (existing == null) R.string.scene_new else R.string.scene_edit),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = c.onSurface,
                    modifier = Modifier.padding(horizontal = 24.dp))
                // The buttons stay in reach below, whatever the keyboard leaves of the rest.
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    OutlinedTextField(
                        value = scene.name, onValueChange = { scene = scene.copy(name = it.take(Scenes.NAME_LENGTH)) }, singleLine = true,
                        shape = RoundedCornerShape(14.dp), placeholder = { Text(stringResource(R.string.scene_name)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                    )
                    if (scene.name.isBlank()) {
                        Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ideas.forEach { LinkPill(it) { scene = scene.copy(name = it) } }
                        }
                    }

                    Text(stringResource(R.string.scene_speakers), style = heading, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                    (listOf(scene.main) + scene.extras).forEach { speaker ->
                        val volume = scene.volumes[speaker.udn]
                        Text(speaker.room + (volume?.let { " · " + stringResource(R.string.scene_volume, it) } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                    }
                    if (existing != null) {
                        TextButton(onClick = {
                            Scenes.snapshot()?.let { now ->
                                scene = scene.copy(main = now.main, extras = now.extras, volumes = now.volumes,
                                    bands = if (scene.bands == null) null else now.bands)
                            }
                        }) { Text(stringResource(R.string.scene_take_now)) }
                    }

                    Text(stringResource(R.string.scene_plays), style = heading, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                    // In several lines rather than one to push: everything there is to choose can be seen.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        fun chosen(source: SceneSource, app: String? = null) = scene.source == source && scene.app == app
                        fun choose(source: SceneSource, app: String? = null) { scene = scene.copy(source = source, app = app) }
                        TextPill(stringResource(R.string.scene_nothing), chosen(SceneSource.NOTHING)) { choose(SceneSource.NOTHING) }
                        TextPill(stringResource(R.string.source_phone), chosen(SceneSource.PHONE)) { choose(SceneSource.PHONE) }
                        TextPill(stringResource(R.string.scene_music), chosen(SceneSource.MUSIC)) { choose(SceneSource.MUSIC) }
                        if (SonosPlaying.Source.TV in inputs || scene.source == SceneSource.TV) {
                            TextPill(stringResource(R.string.sonos_tv), chosen(SceneSource.TV)) { choose(SceneSource.TV) }
                        }
                        if (SonosPlaying.Source.LINE_IN in inputs || scene.source == SceneSource.LINE_IN) {
                            TextPill(stringResource(R.string.sonos_line_in), chosen(SceneSource.LINE_IN)) { choose(SceneSource.LINE_IN) }
                        }
                        // The phone's sound, with the app it comes from.
                        apps.forEach { pkg -> TextPill(Shortcuts.label(pkg), chosen(SceneSource.PHONE, pkg)) { choose(SceneSource.PHONE, pkg) } }
                    }

                    Text(stringResource(R.string.sleep_title), style = heading, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextPill(stringResource(R.string.off), scene.sleep == null) { scene = scene.copy(sleep = null) }
                        SLEEP_MINUTES.forEach { m -> TextPill(stringResource(R.string.home_sleep_minutes, m), scene.sleep == m) { scene = scene.copy(sleep = m) } }
                    }

                    Spacer(Modifier.height(10.dp))
                    SwitchRow(stringResource(R.string.scene_sound), stringResource(R.string.scene_sound_hint), scene.bands != null) { on ->
                        scene = scene.copy(bands = if (on) Scenes.snapshot()?.bands ?: emptyList() else null)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (existing != null) {
                        TextButton(onClick = { Scenes.delete(existing.id); onClose() }) { Text(stringResource(R.string.alarm_delete), color = c.error) }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.width(4.dp))
                    Button(enabled = scene.name.isNotBlank(), onClick = { Scenes.save(scene.copy(name = scene.name.trim())); onClose() }) {
                        Text(stringResource(R.string.save))
                    }
                }
            }
        }
    }
}
