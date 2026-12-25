package de.tomkainz.sonoslive

import androidx.compose.ui.res.pluralStringResource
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
    ActionRow(
        stringResource(R.string.only_app_title),
        if (only.isEmpty()) stringResource(R.string.only_app_all) else stringResource(R.string.only_app_one, Shortcuts.label(only))
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (only.isNotEmpty()) SmallButton(stringResource(R.string.only_app_clear), enabled = !running) { AppState.setOnlyApp("") }
            SmallButton(stringResource(R.string.only_app_pick), enabled = !running) { picking = true }
        }
    }
    if (picking) AppPicker(R.string.only_app_title, R.string.only_app_hint, all = true, onPick = { AppState.setOnlyApp(it) }) { picking = false }
}

/** A row of choices under a title and what it means. */
@Composable
internal fun <T> ChoiceRow(title: String, hint: String, choices: List<T>, chosen: T, name: @Composable (T) -> String, onChoose: (T) -> Unit) {
    Column(Modifier.padding(vertical = 10.dp)) {
        RowText(title, hint)
        Segments(choices, chosen, name, Modifier.padding(top = 12.dp), onChoose = onChoose)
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
            // How it stands in one line; what each part says is under it.
            val open = items.orEmpty().count { it.grade != SystemCheck.Grade.GOOD }
            val sum = when {
                items == null -> stringResource(R.string.check_hint)
                open == 0 -> stringResource(R.string.check_all_good)
                else -> pluralStringResource(R.plurals.check_open, open, open)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowText(stringResource(R.string.check_title), sum, Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                if (running) CircularProgressIndicator(Modifier.padding(horizontal = 14.dp).size(20.dp), strokeWidth = 2.dp, color = c.onSurface)
                else SmallButton(stringResource(R.string.check_again)) { SystemCheck.run(context) }
            }
            // What needs doing comes first.
            items?.sortedBy { it.grade == SystemCheck.Grade.GOOD }?.forEach { item ->
                Hairline(Modifier.padding(vertical = 10.dp))
                val good = item.grade == SystemCheck.Grade.GOOD
                val grade = stringResource(when (item.grade) {
                    SystemCheck.Grade.GOOD -> R.string.check_grade_good
                    SystemCheck.Grade.WARN -> R.string.check_grade_warn
                    SystemCheck.Grade.BAD -> R.string.check_grade_bad
                })
                Row(verticalAlignment = Alignment.Top) {
                    // A tick for what is fine, a lit exclamation mark for the rest: read aloud as what it means.
                    Box(Modifier.semantics { contentDescription = grade }) {
                        Badge(lit = !good) { ink ->
                            if (good) Symbol(Sign.CHECK, ink, 15.dp)
                            else Text("!", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = ink)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).padding(top = 3.dp)) {
                        RowText(item.title, item.text)
                        item.fix?.let { fix -> SmallButton(stringResource(R.string.check_fix), Modifier.padding(top = 2.dp)) { fixing = SystemCheck.open(context, fix) } }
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
                Text(stringResource(R.string.explain_title), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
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
