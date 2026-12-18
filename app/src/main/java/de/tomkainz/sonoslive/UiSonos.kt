package de.tomkainz.sonoslive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---- Rooms ----------------------------------------------------------------

/** Which rooms play along with the selected speaker, and how loud each. */
@Composable
internal fun RoomsCard(rooms: List<SonosRoom>, selectedUdn: String, volumes: Map<String, Int>, busy: Boolean) {
    val c = MaterialTheme.colorScheme
    val own = rooms.firstOrNull { it.udn == selectedUdn } ?: return
    val others = rooms.filter { it.udn != selectedUdn }
    val along = others.filter { it.coordinator == own.coordinator }
    val summary = if (along.isEmpty()) stringResource(R.string.rooms_alone, own.name)
    else (listOf(own.name) + along.map { it.name }).joinToString(" + ")
    FoldingCard(stringResource(R.string.rooms_title), summary, { RoomsGlyph() }) {
        Text(stringResource(R.string.rooms_hint, own.name), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        others.forEach { room ->
            val joined = room.coordinator == own.coordinator
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = joined, enabled = !busy, role = Role.Switch) { SonosCenter.setJoined(room, it) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(room.name, style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Switch(
                    checked = joined, onCheckedChange = null, enabled = !busy,
                    colors = SwitchDefaults.colors(checkedTrackColor = c.primary, checkedThumbColor = c.onPrimary)
                )
            }
            if (joined) {
                volumes[room.udn]?.let { volume ->
                    VolumeLine(null, volume, stringResource(R.string.volume_of, room.name)) { SonosCenter.setVolume(room, it) }
                }
            }
        }
    }
}

// ---- Sleep timer ----------------------------------------------------------

internal val SLEEP_MINUTES = listOf(15, 30, 60, 90)

@Composable
internal fun SleepCard(secondsLeft: Int?, live: Boolean) {
    val c = MaterialTheme.colorScheme
    val minutesLeft = secondsLeft?.let { (it + 59) / 60 }
    val summary = if (minutesLeft == null) stringResource(R.string.off) else stringResource(R.string.sleep_left, minutesLeft)
    FoldingCard(stringResource(R.string.sleep_title), summary, { MoonGlyph() }) {
        Text(stringResource(if (live) R.string.sleep_hint_live else R.string.sleep_hint_speaker),
            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.off), minutesLeft == null, Modifier.weight(1f)) { SonosCenter.setSleep(null) }
            SLEEP_MINUTES.forEach { minutes ->
                // The chip that was chosen is the smallest one that still covers what is left.
                val chosen = minutesLeft != null && SLEEP_MINUTES.firstOrNull { it >= minutesLeft } == minutes
                Chip("$minutes", chosen, Modifier.weight(1f)) { SonosCenter.setSleep(minutes) }
            }
        }
    }
}

// ---- Alarms ---------------------------------------------------------------

private val RECURRENCES = listOf(
    "DAILY" to R.string.alarm_daily, "WEEKDAYS" to R.string.alarm_weekdays,
    "WEEKENDS" to R.string.alarm_weekends, "ONCE" to R.string.alarm_once
)

@Composable
private fun recurrenceName(recurrence: String): String =
    RECURRENCES.firstOrNull { it.first == recurrence }?.let { stringResource(it.second) }
        ?: stringResource(R.string.alarm_some_days)

/** The alarms of the whole Sonos system. New ones wake with the Sonos chime in the selected room. */
@Composable
internal fun AlarmsCard(alarms: List<SonosAlarm>, rooms: List<SonosRoom>, busy: Boolean, onEdit: (SonosAlarm?) -> Unit) {
    val c = MaterialTheme.colorScheme
    val on = alarms.filter { it.enabled }
    val summary = when {
        alarms.isEmpty() -> stringResource(R.string.alarm_none)
        on.isEmpty() -> stringResource(R.string.off)
        else -> on.joinToString(" · ") { it.time.take(5) }
    }
    FoldingCard(stringResource(R.string.alarm_title), summary, { BellGlyph() }) {
        alarms.forEach { alarm ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { onEdit(alarm) }
                        .padding(vertical = 6.dp)
                ) {
                    Text(alarm.time.take(5), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR),
                        color = if (alarm.enabled) c.onSurface else c.onSurfaceVariant)
                    Text(
                        listOfNotNull(recurrenceName(alarm.recurrence), rooms.firstOrNull { it.udn == alarm.roomUdn }?.name)
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = alarm.enabled, enabled = !busy,
                    onCheckedChange = { SonosCenter.save(alarm.copy(enabled = it)) },
                    colors = SwitchDefaults.colors(checkedTrackColor = c.primary, checkedThumbColor = c.onPrimary)
                )
            }
        }
        Row {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onEdit(null) }, enabled = !busy) { Text(stringResource(R.string.alarm_add)) }
        }
    }
}

/** Time, days and volume of an alarm. [alarm] null: a new one for [roomUdn]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlarmDialog(alarm: SonosAlarm?, roomUdn: String, onClose: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val time = rememberTimePickerState(alarm?.hour ?: 7, alarm?.minute ?: 0, is24Hour = true)
    var recurrence by remember { mutableStateOf(alarm?.recurrence ?: "DAILY") }
    var volume by remember { mutableIntStateOf(alarm?.volume ?: 20) }
    Box(
        // The time is typed, so the keyboard comes up: the dialog has to stay above it.
        Modifier.fillMaxSize().holdsFocus().background(Color(0xCC000000)).pointerInput(Unit) {}.statusBarsPadding().imePadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(Modifier.widthIn(max = 560.dp).fillMaxWidth(), RoundedCornerShape(28.dp), solid = true) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(stringResource(if (alarm == null) R.string.alarm_add else R.string.alarm_edit),
                    style = MaterialTheme.typography.titleMedium, color = c.onSurface, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                TimeInput(time)
                RECURRENCES.chunked(2).forEach { row ->
                    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (value, name) ->
                            Chip(stringResource(name), recurrence == value, Modifier.weight(1f)) { recurrence = value }
                        }
                    }
                }
                // Days chosen in the Sonos app stay as they are unless another choice is made here.
                if (RECURRENCES.none { it.first == recurrence }) {
                    Text(stringResource(R.string.alarm_some_days), style = MaterialTheme.typography.labelSmall, color = c.primary)
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    VolumeGlyph(muted = false)
                    VolumeLine(null, volume, stringResource(R.string.volume), Modifier.weight(1f).padding(start = 10.dp), range = 1..100) { volume = it }
                }
                // The buttons before the note: with the keyboard up there is little room, and they must be in reach.
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (alarm != null) {
                        TextButton(onClick = { SonosCenter.delete(alarm); onClose() }) {
                            Text(stringResource(R.string.alarm_delete), color = c.error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        onClick = {
                            val at = "%02d:%02d:00".format(time.hour, time.minute)
                            SonosCenter.save(
                                alarm?.copy(time = at, recurrence = recurrence, volume = volume)
                                    ?: SonosAlarm.new(roomUdn, time.hour, time.minute, recurrence, volume)
                            )
                            onClose()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary)
                    ) { Text(stringResource(R.string.ok)) }
                }
                Text(stringResource(R.string.alarm_sound_hint), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
    }
}

// ---- Glyphs ----------------------------------------------------------------

@Composable
internal fun RoomsGlyph(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Symbol(Sign.ROOMS, color, 25.dp)

@Composable
internal fun MoonGlyph(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Symbol(Sign.MOON, color, 24.dp)

@Composable
internal fun BellGlyph(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Symbol(Sign.BELL, color, 24.dp)
