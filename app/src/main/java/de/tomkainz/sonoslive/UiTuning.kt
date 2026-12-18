package de.tomkainz.sonoslive

import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.window.Dialog
import de.tomkainz.sonoslive.sound.TargetCurve
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.tomkainz.sonoslive.sound.Bands
import de.tomkainz.sonoslive.sound.EqPreset
import de.tomkainz.sonoslive.sound.SoundSettings
import de.tomkainz.sonoslive.sound.TuningError
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

// ---- The app's own equalizer ---------------------------------------------

internal val PRESET_NAMES = mapOf(
    EqPreset.FLAT to R.string.eq_flat,
    EqPreset.BASS to R.string.eq_preset_bass,
    EqPreset.WARM to R.string.eq_preset_warm,
    EqPreset.VOCAL to R.string.eq_preset_vocal,
    EqPreset.BRIGHT to R.string.eq_preset_bright,
    EqPreset.QUIET to R.string.eq_preset_quiet
)

/** On a page that shows one card, the card is open from the start. */
internal val LocalCardsOpen = androidx.compose.runtime.staticCompositionLocalOf { false }

/** A card that folds: a line that says what is set, and the controls behind a tap. */
@Composable
internal fun FoldingCard(
    title: String, summary: String, glyph: @Composable () -> Unit, content: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val startOpen = LocalCardsOpen.current
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    GlassCard(Modifier.fillMaxWidth().animateContentSize(), ROW) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                glyph()
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ChevronGlyph(Modifier.rotate(turn))
            }
            if (open) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 12.dp)) { content() }
        }
    }
}

/**
 * Ten bands, worked out in the phone before the sound leaves it. Unlike the speaker's
 * own bass and treble this works on every speaker, but only on what the phone streams.
 */
@Composable
internal fun LiveEqCard(settings: SoundSettings) {
    val preset = EqPreset.of(settings.bands)
    val summary = when {
        !settings.on -> stringResource(R.string.off)
        preset != null -> stringResource(PRESET_NAMES.getValue(preset))
        else -> stringResource(R.string.live_eq_custom)
    }
    FoldingCard(stringResource(R.string.eq_title), summary, { BandsGlyph() }) {
        SwitchRow(stringResource(R.string.live_eq_on), stringResource(R.string.live_eq_hint), settings.on) {
            Sound.update(settings.copy(on = it))
        }
        Spacer(Modifier.height(6.dp))
        EqPreset.entries.chunked(3).forEach { row ->
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p ->
                    Chip(stringResource(PRESET_NAMES.getValue(p)), settings.on && p == preset, Modifier.weight(1f)) {
                        Sound.update(settings.copy(on = true, bands = p.bands))
                    }
                }
            }
        }
        BandSliders(settings.bands, enabled = settings.on) { band, gain ->
            Sound.update(settings.copy(on = true, bands = settings.bands.toMutableList().also { it[band] = gain }))
        }
        val perApp by Sound.perApp.collectAsStateWithLifecycle()
        val appNow by Sound.appNow.collectAsStateWithLifecycle()
        val access by NowPlaying.enabled.collectAsStateWithLifecycle()
        HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        SwitchRow(
            stringResource(R.string.eq_per_app),
            when (val app = appNow) {
                null -> stringResource(if (!perApp) R.string.eq_per_app_hint else if (!access) R.string.eq_per_app_needs else R.string.eq_per_app_none)
                Sound.OWN_PLAYER -> stringResource(R.string.eq_per_app_now, stringResource(R.string.settings_player))
                else -> stringResource(R.string.eq_per_app_now, Shortcuts.label(app))
            },
            perApp
        ) { Sound.setPerApp(it) }
    }
}

/** Where the listener sits, and the tone the correction is to aim for there. */
@Composable
private fun RoomPlaces() {
    val c = MaterialTheme.colorScheme
    val names by Sound.profiles.collectAsStateWithLifecycle()
    val active by Sound.profile.collectAsStateWithLifecycle()
    val target by Sound.target.collectAsStateWithLifecycle()
    val canRetarget by Sound.canRetarget.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    val addLabel = stringResource(R.string.room_place_add)
    Text(stringResource(R.string.room_places_title), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
    Row(
        Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        names.forEachIndexed { at, name -> TextPill(name, at == active) { Sound.selectProfile(at) } }
        if (names.size < Sound.MOST_PROFILES) IconSpot(onClick = { naming = true }, modifier = Modifier.semantics { contentDescription = addLabel }) { PlusGlyph(c.onSurface) }
    }
    if (names.size > 1) {
        // A measurement takes a minute to make again: it is not thrown away by one slip of the finger.
        var sure by remember(active, names.size) { mutableStateOf(false) }
        LaunchedEffect(sure) {
            if (sure) {
                delay(4000)
                sure = false
            }
        }
        TextButton(onClick = {
            if (sure) Sound.removeProfile()
            sure = !sure
        }) { Text(stringResource(if (sure) R.string.room_place_remove_sure else R.string.room_place_remove)) }
    }
    Text(stringResource(R.string.room_target_title), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp))
    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TargetCurve.entries.forEach { curve -> TextPill(stringResource(TARGET_NAMES.getValue(curve)), curve == target) { Sound.setTarget(curve) } }
    }
    Text(
        stringResource(TARGET_HINTS.getValue(target)) + " " + stringResource(if (canRetarget) R.string.room_target_hint_now else R.string.room_target_hint_next),
        style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
    )
    if (naming) {
        var name by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { naming = false }) {
            GlassCard(shape = RoundedCornerShape(28.dp), solid = true) {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 10.dp)) {
                    Text(addLabel, style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(stringResource(R.string.room_place_new_hint), style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    OutlinedTextField(
                        value = name, onValueChange = { name = it.take(24) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                        placeholder = { Text(stringResource(R.string.room_place_name)) }, modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { naming = false }) { Text(stringResource(R.string.cancel)) }
                        TextButton(onClick = {
                            Sound.addProfile(name)
                            naming = false
                        }) { Text(stringResource(R.string.ok)) }
                    }
                }
            }
        }
    }
}

private val TARGET_NAMES = mapOf(
    TargetCurve.NEUTRAL to R.string.target_neutral, TargetCurve.WARM to R.string.target_warm, TargetCurve.BRIGHT to R.string.target_bright
)
private val TARGET_HINTS = mapOf(
    TargetCurve.NEUTRAL to R.string.target_neutral_hint, TargetCurve.WARM to R.string.target_warm_hint, TargetCurve.BRIGHT to R.string.target_bright_hint
)

private val BAND_LABELS = listOf("31", "63", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

/**
 * The ten sliders as one surface: a knob that is taken and drawn across sets band
 * after band, which is how a curve is shaped. A tap sets a band. Whole dB, one tick each.
 */
@Composable
private fun BandSliders(bands: List<Double>, enabled: Boolean, onChange: (Int, Double) -> Unit) {
    val c = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val current by rememberUpdatedState(bands)
    val report by rememberUpdatedState(onChange)
    var touched by remember { mutableIntStateOf(-1) }
    val max = SoundSettings.MAX_GAIN
    val description = bands.indices.joinToString { "${BAND_LABELS[it]} Hz ${signedDb(bands[it])}" }

    fun set(position: Offset, size: Size, pad: Float) {
        val band = (position.x / (size.width / bands.size)).toInt().coerceIn(0, bands.lastIndex)
        val share = ((position.y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)
        val gain = ((1 - 2 * share) * max).roundToInt().toDouble()
        touched = band
        if (gain == current[band]) return
        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        report(band, gain)
    }

    Text(
        if (touched >= 0) "${BAND_LABELS[touched]} Hz · ${signedDb(bands[touched])} dB" else stringResource(R.string.live_eq_draw),
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR),
        color = if (touched >= 0) c.primary else c.onSurfaceVariant,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
    )
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(190.dp)
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                detectTapGestures { set(it, Size(size.width.toFloat(), size.height.toFloat()), pad) }
            }
            .pointerInput(Unit) {
                val pad = 14.dp.toPx()
                val reach = 30.dp.toPx()
                // A drag only counts when it starts on a knob. From anywhere else it scrolls the page,
                // or a thumb on its way down the screen would bend the curve.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val area = Size(size.width.toFloat(), size.height.toFloat())
                    val band = (down.position.x / (area.width / current.size)).toInt().coerceIn(0, current.lastIndex)
                    val knob = area.height / 2 - (current[band] / max).toFloat() * (area.height / 2 - pad)
                    if (abs(down.position.y - knob) > reach) return@awaitEachGesture
                    touched = band
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (change.positionChanged()) {
                            change.consume()
                            set(change.position, area, pad)
                        }
                    }
                    touched = -1
                }
            }
            .semantics { contentDescription = description }
    ) {
        val pad = 14.dp.toPx()
        val column = size.width / bands.size
        val trackW = 6.dp.toPx()
        val middle = size.height / 2
        val accent = if (enabled) c.primary else c.onSurfaceVariant.copy(alpha = 0.5f)
        drawLine(c.outlineVariant, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        bands.forEachIndexed { i, gain ->
            val x = column * (i + 0.5f)
            val y = middle - (gain / max).toFloat() * (middle - pad)
            drawLine(c.surfaceContainerHighest, Offset(x, pad), Offset(x, size.height - pad), trackW, StrokeCap.Round)
            drawLine(accent, Offset(x, middle), Offset(x, y), trackW, StrokeCap.Round)
            drawCircle(c.surfaceContainer, 10.dp.toPx(), Offset(x, y))
            drawCircle(accent, 7.dp.toPx(), Offset(x, y))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        BAND_LABELS.forEach {
            Text(it, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.sp),
                color = c.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
        }
    }
}

private fun signedDb(v: Double): String {
    val n = v.roundToInt()
    return when {
        n > 0 -> "+$n"
        n < 0 -> "−${-n}"
        else -> "0"
    }
}

// ---- Room tuning ---------------------------------------------------------

/**
 * Measures with the phone's microphone what the room does to the speaker's sound, and
 * evens it out. Two steps: at the speaker, then at the listening place. [onMeasure]
 * starts a step.
 */
@Composable
internal fun RoomCard(
    settings: SoundSettings, curves: RoomCurves?, state: RoomTuning.State, live: Boolean,
    onMeasure: (RoomTuning.Step) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val summary = when {
        state is RoomTuning.State.Running || state is RoomTuning.State.GoToSeat -> stringResource(R.string.room_running)
        curves == null && settings.room.isEmpty() -> stringResource(R.string.room_none)
        settings.room.isEmpty() -> stringResource(R.string.room_even)
        settings.roomOn -> pluralStringResource(R.plurals.room_on, settings.room.size, settings.room.size)
        else -> stringResource(R.string.off)
    }
    FoldingCard(stringResource(R.string.room_title), summary, { RoomGlyph() }) {
        // Once it has begun, only what is to be done now counts.
        val underWay = state is RoomTuning.State.Running || state is RoomTuning.State.GoToSeat
        if (!underWay) {
            Text(stringResource(R.string.room_intro), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        if (!underWay) RoomPlaces()
        // While it measures, and as long as there is no result, a picture of how it works.
        if (curves == null || underWay) PingStage(state, Modifier.height(if (underWay) 240.dp else 168.dp))
        else CurveChart(curves, settings)
        if (settings.room.isNotEmpty() && !underWay) {
            SwitchRow(stringResource(R.string.room_apply), stringResource(R.string.room_apply_hint), settings.roomOn) {
                Sound.update(settings.copy(roomOn = it))
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant)
        when (state) {
            is RoomTuning.State.Running -> {
                StepTitle(state.step)
                Text(
                    stringResource(
                        when (state.step) {
                            RoomTuning.Step.SPEAKER -> R.string.room_step_speaker_running
                            RoomTuning.Step.ROOM -> R.string.room_step_room_running
                            RoomTuning.Step.CHECK -> R.string.room_checking
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurface
                )
                LinearProgressIndicator(
                    progress = { state.progress }, color = c.primary, trackColor = c.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                )
                Row {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { RoomTuning.cancel() }) { Text(stringResource(R.string.cancel)) }
                }
            }
            is RoomTuning.State.GoToSeat -> {
                StepTitle(RoomTuning.Step.ROOM)
                Text(stringResource(R.string.room_step_room), style = MaterialTheme.typography.bodyMedium, color = c.onSurface,
                    modifier = Modifier.padding(bottom = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { RoomTuning.dismiss() }) { Text(stringResource(R.string.cancel)) }
                    Spacer(Modifier.weight(1f))
                    PrimaryButton(stringResource(R.string.room_continue), live) { onMeasure(RoomTuning.Step.ROOM) }
                }
            }
            else -> {
                // The second step failed: the first one still stands, so only that step is repeated.
                val retryRoom = state is RoomTuning.State.Failed && state.step == RoomTuning.Step.ROOM &&
                    state.error != TuningError.CANCELLED
                val note = when (state) {
                    is RoomTuning.State.Failed -> stringResource(
                        when (state.error) {
                            TuningError.NOT_LIVE -> R.string.room_err_not_live
                            TuningError.NO_MICROPHONE -> R.string.room_err_microphone
                            TuningError.TOO_QUIET -> R.string.room_err_quiet
                            TuningError.TOO_LOUD ->
                                if (state.step == RoomTuning.Step.SPEAKER) R.string.room_err_loud_speaker else R.string.room_err_loud
                            TuningError.CANCELLED -> R.string.room_err_cancelled
                        }
                    )
                    is RoomTuning.State.Done -> when {
                        state.check -> stringResource(R.string.room_done_check)
                        state.filters == 0 -> stringResource(R.string.room_done_even)
                        else -> pluralStringResource(R.plurals.room_done, state.filters, state.filters)
                    }
                    else -> stringResource(if (live) R.string.room_step_speaker else R.string.room_need_live)
                }
                Text(note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp),
                    color = if (state is RoomTuning.State.Failed) c.error else c.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (curves != null || settings.room.isNotEmpty()) {
                        TextButton(onClick = { Sound.clearRoom(); RoomTuning.dismiss() }) {
                            Text(stringResource(R.string.room_delete))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (retryRoom) {
                        PrimaryButton(stringResource(R.string.room_continue), live) { onMeasure(RoomTuning.Step.ROOM) }
                    } else {
                        if (settings.roomOn && settings.room.isNotEmpty()) {
                            TextButton(onClick = { onMeasure(RoomTuning.Step.CHECK) }, enabled = live) {
                                Text(stringResource(R.string.room_check))
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        PrimaryButton(stringResource(if (curves == null) R.string.room_measure else R.string.room_measure_again), live) {
                            onMeasure(RoomTuning.Step.SPEAKER)
                        }
                    }
                }
            }
        }
    }
}

/** "Step 1 of 2: at the speaker", above what is to be done in it. */
@Composable
private fun StepTitle(step: RoomTuning.Step) {
    if (step == RoomTuning.Step.CHECK) return
    Text(
        stringResource(if (step == RoomTuning.Step.SPEAKER) R.string.room_step_1 else R.string.room_step_2),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary)
    ) { Text(text) }
}

private const val CHART_LOW_HZ = 31.5
private const val CHART_HIGH_HZ = 16000.0
private const val CHART_DB = 15f

/** Before and after, 31.5 Hz to 16 kHz, 15 dB up and down. */
@Composable
private fun CurveChart(curves: RoomCurves, settings: SoundSettings) {
    val c = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, color = c.onSurfaceVariant)
    // With the correction off, "after" is what is heard now: the measurement itself.
    val after = when {
        !settings.roomOn -> null
        curves.checked != null -> curves.checked
        else -> curves.after
    }
    val aim = TargetCurve.entries.firstOrNull { it.name == curves.target }?.takeIf { it != TargetCurve.NEUTRAL }
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        val bottom = size.height - 18.dp.toPx()
        fun x(hz: Double) = (ln(hz / CHART_LOW_HZ) / ln(CHART_HIGH_HZ / CHART_LOW_HZ)).toFloat() * size.width
        fun y(db: Double) = bottom / 2 - (db.toFloat() / CHART_DB).coerceIn(-1f, 1f) * bottom / 2
        drawLine(c.outline, Offset(0f, bottom / 2), Offset(size.width, bottom / 2), 1.dp.toPx())
        for (db in listOf(-10.0, 10.0)) {
            drawLine(c.outlineVariant, Offset(0f, y(db)), Offset(size.width, y(db)), 1.dp.toPx())
        }
        for ((hz, text) in listOf(100.0 to "100 Hz", 1000.0 to "1 kHz", 10000.0 to "10 kHz")) {
            drawLine(c.outlineVariant, Offset(x(hz), 0f), Offset(x(hz), bottom), 1.dp.toPx())
            val layout = measurer.measure(text, label)
            drawText(layout, topLeft = Offset(x(hz) - layout.size.width / 2, bottom + 3.dp.toPx()))
        }
        fun curve(values: List<Double>, color: Color, width: Float, dashed: Boolean = false) {
            val path = Path()
            values.forEachIndexed { i, db ->
                val px = x(Bands.CENTRES[i])
                if (i == 0) path.moveTo(px, y(db)) else path.lineTo(px, y(db))
            }
            drawPath(path, color, style = Stroke(
                width, cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())) else null
            ))
        }
        // Where the correction is heading, if not for even: the fine line.
        if (aim != null) curve(Bands.CENTRES.map { aim.db(it) }, c.onSurface.copy(alpha = 0.7f), 1.dp.toPx())
        curve(curves.before, c.onSurfaceVariant.copy(alpha = if (after == null) 1f else 0.55f), 2.dp.toPx())
        after?.let { curve(it, c.primary, 2.5.dp.toPx(), dashed = curves.checked == null) }
    }
    Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Legend(c.onSurfaceVariant, stringResource(R.string.room_before))
        if (after != null) {
            Spacer(Modifier.width(16.dp))
            Legend(c.primary, stringResource(if (curves.checked != null) R.string.room_after_measured else R.string.room_after_expected))
        }
        if (aim != null) {
            Spacer(Modifier.width(16.dp))
            Legend(c.onSurface.copy(alpha = 0.7f), stringResource(R.string.room_target_legend))
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Canvas(Modifier.size(10.dp)) { drawCircle(color) }
    Spacer(Modifier.width(6.dp))
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Bars of different heights (equalizer bands). */
@Composable
internal fun BandsGlyph(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Symbol(Sign.BANDS, color, 25.dp)

@Composable
internal fun RoomGlyph(color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Symbol(Sign.STAGE, color, 25.dp)
