package de.tomkainz.sonoslive

import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// More of the settings: what came with 2.0-alpha23. Each is a part of the page "Settings".

/** Standard capture: every app, or one that the user picks. */
@Composable
internal fun OnlyAppRow(running: Boolean) {
    val only by AppState.onlyApp.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    GlassCard(Modifier.fillMaxWidth().padding(top = 10.dp), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            ActionRow(
                stringResource(R.string.only_app_title),
                if (only.isEmpty()) stringResource(R.string.only_app_all) else stringResource(R.string.only_app_one, Shortcuts.label(only))
            ) {
                if (only.isNotEmpty()) TextButton(enabled = !running, onClick = { AppState.setOnlyApp("") }) { Text(stringResource(R.string.only_app_clear)) }
                TextButton(enabled = !running, onClick = { picking = true }) { Text(stringResource(R.string.only_app_pick)) }
            }
        }
    }
    if (picking) AppPicker(R.string.only_app_title, R.string.only_app_hint, all = true, onPick = { AppState.setOnlyApp(it) }) { picking = false }
}

/** A row of choices under a title and what it means. */
@Composable
private fun <T> ChoiceRow(title: String, hint: String, choices: List<T>, chosen: T, name: @Composable (T) -> String, onChoose: (T) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
        Text(hint, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
        // All of them side by side at the same width: nothing runs out of the card.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (choice in choices) Chip(name(choice), choice == chosen, Modifier.weight(1f)) { onChoose(choice) }
        }
    }
}

/** The stream of the phone's sound ends by itself when nothing has played for this long. */
@Composable
internal fun QuietStopRow() {
    val minutes by AppState.quietStopMin.collectAsStateWithLifecycle()
    ChoiceRow(
        stringResource(R.string.quiet_stop_title), stringResource(R.string.quiet_stop_hint), QUIET_CHOICES_MIN, minutes,
        name = { if (it == 0) stringResource(R.string.quiet_stop_never) else stringResource(R.string.quiet_stop_minutes, it) }
    ) { AppState.setQuietStop(it) }
}

/** How the app's own player gets from one title to the next, and the words to what plays. */
@Composable
internal fun PlayerSettingsCard() {
    val fade by Player.fadeMs.collectAsStateWithLifecycle()
    val level by Levels.enabled.collectAsStateWithLifecycle()
    val lyrics by Lyrics.enabled.collectAsStateWithLifecycle()
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            ChoiceRow(
                stringResource(R.string.player_fade_title), stringResource(R.string.player_fade_hint), Player.FADE_CHOICES_MS, fade,
                name = { if (it == 0) stringResource(R.string.player_fade_none) else stringResource(R.string.player_fade_seconds, it / 1000) }
            ) { Player.setFade(it) }
            SwitchRow(stringResource(R.string.player_level_title), stringResource(R.string.player_level_hint), level) { Levels.setEnabled(it) }
            SwitchRow(stringResource(R.string.lyrics_title), stringResource(R.string.lyrics_hint), lyrics) { Lyrics.setEnabled(it) }
        }
    }
}

/** What stands in the way of a stream without dropouts, and what to do about each. */
@Composable
internal fun SystemCheckCard() {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val items by SystemCheck.items.collectAsStateWithLifecycle()
    val running by SystemCheck.running.collectAsStateWithLifecycle()
    // Looked at once by itself, so that the page shows something without a tap.
    LaunchedEffect(Unit) { if (SystemCheck.items.value == null) SystemCheck.run(context) }
    // Back from Android's settings after "fix": looked at again, so that what was put right no longer stands there.
    var fixing by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (fixing) {
            fixing = false
            SystemCheck.run(context)
        }
        onPauseOrDispose { }
    }
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.check_title), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                    Text(stringResource(R.string.check_hint), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                }
                if (running) CircularProgressIndicator(Modifier.padding(horizontal = 14.dp).size(20.dp), strokeWidth = 2.dp, color = c.onSurface)
                else TextButton(onClick = { SystemCheck.run(context) }) { Text(stringResource(R.string.check_again)) }
            }
            items?.forEach { item ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant)
                val grade = stringResource(when (item.grade) {
                    SystemCheck.Grade.GOOD -> R.string.check_grade_good
                    SystemCheck.Grade.WARN -> R.string.check_grade_warn
                    SystemCheck.Grade.BAD -> R.string.check_grade_bad
                })
                Row(verticalAlignment = Alignment.Top) {
                    // A tick for what is fine, an exclamation mark for the rest: read aloud as what it means.
                    Box(Modifier.padding(top = 1.dp).size(22.dp).semantics { contentDescription = grade }, contentAlignment = Alignment.Center) {
                        when (item.grade) {
                            SystemCheck.Grade.GOOD -> CheckGlyph()
                            else -> Text("!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                color = if (item.grade == SystemCheck.Grade.BAD) c.error else c.onSurface)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                        Text(item.text, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                    }
                    item.fix?.let { fix ->
                        TextButton(onClick = {
                            fixing = true
                            SystemCheck.open(context, fix)
                        }) { Text(stringResource(R.string.check_fix)) }
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

/**
 * Before Android asks whether the app may record: what that question is about. Android's
 * own words speak of recording the screen, which is not what happens here.
 */
@Composable
internal fun CaptureExplain(onContinue: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val close = { AppState.explainCapture.value = false }
    BackHandler(onBack = close)
    Box(
        Modifier.fillMaxSize().holdsFocus().background(Color(0xCC000000)).pointerInput(Unit) {}.imePadding().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(Modifier.widthIn(max = 560.dp).fillMaxWidth(), RoundedCornerShape(28.dp), solid = true) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.explain_title), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                Text(stringResource(R.string.explain_lead), style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                for (point in listOf(R.string.explain_sound_only, R.string.explain_stays_home, R.string.explain_every_time, R.string.explain_silent)) {
                    Row {
                        Text("•", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.width(18.dp))
                        Text(stringResource(point), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = close) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = onContinue, colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary)) {
                        Text(stringResource(R.string.explain_continue))
                    }
                }
            }
        }
    }
}
