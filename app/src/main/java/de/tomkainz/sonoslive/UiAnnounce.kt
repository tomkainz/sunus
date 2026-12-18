package de.tomkainz.sonoslive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// ---- Announcement: hold and speak -------------------------------------------

/** How long the finger has to rest before it counts as holding and not as the start of a scroll. */
private const val REST_MS = 160L

/** Held at least this long, letting go sends the message; shorter it was a tap, and the next tap sends. */
private const val HELD_MS = 600L

private fun mayListen(context: Context) =
    AppState.simulatedVoice || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Hold, speak, let go. Or tap, speak, tap: for long messages, for a remote control and for
 * those who cannot hold.
 */
@Composable
private fun Modifier.talks(label: String): Modifier {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) AppState.message.value = AppState.text(R.string.announce_need_microphone)
    }
    val begin by rememberUpdatedState {
        when {
            Announcement.state.value != Announcement.State.IDLE -> false
            !mayListen(context) -> { ask.launch(Manifest.permission.RECORD_AUDIO); false }
            else -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                Announcement.start(context)
                true
            }
        }
    }
    val end by rememberUpdatedState {
        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        Announcement.send()
    }
    val tap by rememberUpdatedState { if (Announcement.state.value == Announcement.State.RECORDING) end() else begin() }
    DisposableEffect(Unit) { onDispose { Announcement.leave() } }
    return this
        .onKeyEvent {
            val enter = it.key == Key.Enter || it.key == Key.DirectionCenter || it.key == Key.NumPadEnter
            if (enter && it.type == KeyEventType.KeyUp) tap()
            enter
        }
        .focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val slop = viewConfiguration.touchSlop
                var lifted = false
                var moved = false
                // Not at the first touch: the page may be about to scroll.
                withTimeoutOrNull(REST_MS) {
                    while (!lifted && !moved) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        lifted = change == null || !change.pressed
                        moved = change != null && (change.position - down.position).getDistance() > slop
                    }
                }
                when {
                    moved -> Unit
                    lifted -> tap()
                    Announcement.state.value == Announcement.State.RECORDING -> {
                        // Already listening from a tap: this one ends it.
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                        }
                        end()
                    }
                    begin() -> {
                        val since = System.currentTimeMillis()
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // The page must not scroll away under the finger.
                            change.consume()
                            if (!change.pressed) break
                        }
                        if (System.currentTimeMillis() - since > HELD_MS) end()
                    }
                }
            }
        }
        .semantics {
            contentDescription = label
            role = Role.Button
            onClick { tap(); true }
        }
}

@Composable
private fun stateText(state: Announcement.State, seconds: Int): String = when (state) {
    Announcement.State.IDLE -> stringResource(R.string.announce_hold)
    Announcement.State.RECORDING -> stringResource(R.string.announce_recording, clock(seconds * 1000L))
    Announcement.State.SENDING -> stringResource(R.string.announce_sending)
    Announcement.State.PLAYING -> stringResource(R.string.announce_playing)
}

/** On the start page: one wide button. */
@Composable
internal fun AnnounceBlock() {
    val c = MaterialTheme.colorScheme
    val state by Announcement.state.collectAsStateWithLifecycle()
    val seconds by Announcement.seconds.collectAsStateWithLifecycle()
    val level by Announcement.level.collectAsStateWithLifecycle()
    val on = state == Announcement.State.RECORDING
    val glass = LocalGlass.current
    var focused by remember { mutableStateOf(false) }
    HomeSection(stringResource(R.string.announce_title)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .glass(CircleShape, lit = on)
                .then(if (focused) Modifier.border(3.dp, c.primary, CircleShape) else Modifier)
                .drawBehind {
                    // Fills with the voice.
                    if (on) drawRect(glass.onLit.copy(alpha = 0.2f), size = size.copy(width = size.width * (level * 1.6f).coerceAtMost(1f)))
                }
                .onFocusChanged { focused = it.isFocused }
                .talks(stringResource(R.string.announce_label))
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MicGlyph(if (on) glass.onLit else c.onSurface)
            Spacer(Modifier.width(14.dp))
            Text(stateText(state, seconds), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = if (on) glass.onLit else c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun AnnouncePage(speaker: Speaker?, extras: List<Speaker>, onSpeakers: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val state by Announcement.state.collectAsStateWithLifecycle()
    val seconds by Announcement.seconds.collectAsStateWithLifecycle()
    val level by Announcement.level.collectAsStateWithLifecycle()
    val gong by Announcement.gong.collectAsStateWithLifecycle()
    val heard by animateFloatAsState(if (state == Announcement.State.RECORDING) (level * 2.2f).coerceAtMost(1f) else 0f, tween(90), label = "voice")
    val recording = state == Announcement.State.RECORDING
    var focused by remember { mutableStateOf(false) }
    GlassCard(Modifier.fillMaxWidth(), CARD) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (speaker == null) stringResource(R.string.msg_pick_speaker)
                else stringResource(R.string.announce_goes_to, (listOf(speaker) + extras).joinToString(" + ") { it.room }),
                style = MaterialTheme.typography.titleMedium, color = c.onSurface, textAlign = TextAlign.Center
            )
            TextButton(onClick = onSpeakers) { Text(stringResource(R.string.announce_choose)) }
            Box(Modifier.padding(vertical = 18.dp).size(196.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(136.dp)
                        .drawBehind {
                            if (recording) drawCircle(c.primary.copy(alpha = 0.22f), size.minDimension / 2 + 6.dp.toPx() + heard * 24.dp.toPx())
                        }
                        .glass(CircleShape, lit = recording)
                        .then(if (focused) Modifier.border(4.dp, c.primary, CircleShape) else Modifier)
                        .onFocusChanged { focused = it.isFocused }
                        .talks(stringResource(R.string.announce_label)),
                    contentAlignment = Alignment.Center
                ) { MicGlyph(if (recording) LocalGlass.current.onLit else c.onSurface, 56.dp) }
            }
            Text(stateText(state, seconds), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = c.onSurface, textAlign = TextAlign.Center)
            // The room for the button is always there, or everything would jump when it comes.
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                if (state == Announcement.State.IDLE) {
                    Text(stringResource(R.string.announce_tap_hint), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                } else TextButton(onClick = { Announcement.cancel() }) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    val said by Announcement.said.collectAsStateWithLifecycle()
    var typed by rememberSaveable { mutableStateOf("") }
    val idle = state == Announcement.State.IDLE
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.announce_type), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it.take(Speech.MOST_LETTERS) },
                    placeholder = { Text(stringResource(R.string.announce_type_hint)) },
                    maxLines = 3, shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)
                )
                TextButton(enabled = idle && typed.isNotBlank(), onClick = {
                    Announcement.say(context, typed)
                    typed = ""
                }) { Text(stringResource(R.string.announce_say)) }
            }
            if (said.isNotEmpty()) Row(
                Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (words in said) TextPill(words.take(28) + if (words.length > 28) "…" else "", false) { if (idle) Announcement.say(context, words) }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            SwitchRow(stringResource(R.string.announce_gong), stringResource(R.string.announce_gong_hint), gong) { Announcement.setGong(context, it) }
        }
    }
    Text(stringResource(R.string.announce_hint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp))
}
