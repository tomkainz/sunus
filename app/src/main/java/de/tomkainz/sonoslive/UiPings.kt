package de.tomkainz.sonoslive

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.isActive

/** When no rings fly: long gone. */
private const val NEVER = -100f

/**
 * The room measurement as a picture: the speaker, the phone, and between them a grid of dots
 * that the sound runs through. While it measures, every ring is a ping the microphone has just
 * heard: if none come, the speaker is too quiet. Otherwise a soft ring now and then shows how
 * it works. The phone stands where the user should hold it, and in the second step moves the
 * way the user should move it.
 */
@Composable
internal fun PingStage(state: RoomTuning.State, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val glass = LocalGlass.current
    val dark = glass.ground.luminance() < 0.5f
    val step = (state as? RoomTuning.State.Running)?.step
    val measuring = step != null
    val still = !animationsOn()
    val pings by RoomTuning.pings.collectAsStateWithLifecycle()

    // Seconds since the stage was opened, and when the last three rings left. Read only while drawing.
    var now by remember { mutableFloatStateOf(0f) }
    val left = remember { List(3) { mutableFloatStateOf(NEVER) } }
    fun ring() {
        left[2].floatValue = left[1].floatValue
        left[1].floatValue = left[0].floatValue
        left[0].floatValue = now
    }
    LaunchedEffect(measuring, still) {
        if (still) return@LaunchedEffect
        var before = 0L
        while (isActive) withFrameNanos { t ->
            // After a pause out of sight it goes on where it was.
            if (before != 0L) now += ((t - before) / 1e9f).coerceAtMost(0.1f)
            before = t
            if (!measuring && now - left[0].floatValue > 3f) ring()
        }
    }
    LaunchedEffect(pings) { if (measuring && pings > 0 && !still) ring() }

    val near = step == RoomTuning.Step.SPEAKER
    val speakerAt by animateFloatAsState(if (near) 0.34f else 0.16f, tween(900), label = "speaker")
    val phoneAt by animateFloatAsState(if (near) 0.62f else 0.84f, tween(900), label = "phone")
    val power by animateFloatAsState(if (measuring) 1f else 0.6f, tween(500), label = "power")
    val tint = LocalCoverLight.current.colors.firstOrNull()
    val ink by animateColorAsState(
        if (glass.square) glass.onButton else if (dark) lerp(tint ?: Color.White, Color.White, 0.6f) else lerp(tint ?: Color.Black, Color.Black, 0.5f), tween(1400), label = "ink"
    )
    val dots = remember {
        if (!dotsPossible) null
        else runCatching { Dots() }.onFailure { AppState.log("Dots: not possible here: ${it.message?.lineSequence()?.firstOrNull()}") }.getOrNull()
    }
    // The text beside it says the same in words.
    BoxWithConstraints(
        modifier.fillMaxWidth().then(
            if (glass.square) Modifier.glass(RoundedCornerShape(18.dp))
            else Modifier.clip(RoundedCornerShape(18.dp)).background(if (dark) Color.Black.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.5f))
        )
            .clearAndSetSemantics {},
        contentAlignment = Alignment.CenterStart
    ) {
        val across = maxWidth
        Box(Modifier.matchParentSize().drawBehind {
            val from = Offset(size.width * speakerAt, size.height / 2)
            val speed = size.width / 1.25f
            val ages = FloatArray(3) { i -> left[i].floatValue.let { if (it == NEVER) -1f else now - it } }
            if (dotsPossible && dots != null) with(dots) { draw(from, ages, speed, power, ink) }
            else ages.forEach { age ->
                val faded = 0.5f * power * (1f - age / 1.6f)
                if (age >= 0f && faded > 0f) drawCircle(ink.copy(alpha = faded), age * speed, from, style = Stroke(2.dp.toPx()))
            }
        })
        Box(
            Modifier.offset { IntOffset((across * speakerAt - 28.dp).roundToPx(), 0) }
                .graphicsLayer {
                    // The speaker gives a little push with each ping.
                    val age = now - left[0].floatValue
                    val push = 1f + 0.09f * power * exp(-age * 7f)
                    scaleX = push
                    scaleY = push
                }
                .size(56.dp).solidGlass(CircleShape),
            contentAlignment = Alignment.Center
        ) { SpeakerGlyph(c.onSurface, 28.dp) }
        Box(
            Modifier.offset {
                val sway = if (measuring && !near) 1f else 0f
                IntOffset(
                    (across * phoneAt - 24.dp).roundToPx() + (sway * sin(now * 1.1f) * 12.dp.toPx()).roundToInt(),
                    (sway * sin(now * 0.75f) * 34.dp.toPx()).roundToInt()
                )
            }.size(48.dp).solidGlass(CircleShape),
            contentAlignment = Alignment.Center
        ) { PhoneGlyph(c.onSurface) }
    }
}
