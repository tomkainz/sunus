package de.tomkainz.sonoslive

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The small parts every page is made of. One kind of each: one way to choose from a few, one
// small button, one switch, one line of a list.

/** [size], but no larger than [most] however large the system's letters are: for a name that has only so much room. */
@Composable
internal fun capped(size: TextUnit, most: Dp): TextUnit = with(LocalDensity.current) { minOf(size.toPx(), most.toPx()).toSp() }

/**
 * One of a few, side by side in one track; the chosen one is the lit pane that lies in it. All
 * equally wide if the names allow that, otherwise as wide as each name needs, and if that is
 * too much all of them are written smaller, in one size.
 */
@Composable
internal fun <T> Segments(
    options: List<T>, chosen: T?, name: @Composable (T) -> String, modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true }, role: Role = Role.RadioButton, onChoose: (T) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val glass = LocalGlass.current
    val at = options.indexOf(chosen)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val names = options.map { name(it) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val plan = remember(names, constraints.maxWidth, density, style) {
            val room = constraints.maxWidth - with(density) { 6.dp.toPx() }
            val air = with(density) { 12.dp.toPx() }
            val need = names.map { measurer.measure(it, style.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false).size.width.toFloat() }
            SegmentPlan.of(need, room, air, least = with(density) { 9.dp.toPx() / style.fontSize.toPx() })
        }
        // Drawn where they are now: the pane slides, nothing is laid out anew.
        val from by animateFloatAsState(plan.widths.take(at.coerceAtLeast(0)).sum(), SLIDE, label = "segment from")
        val wide by animateFloatAsState(plan.widths.getOrElse(at) { 0f }, SLIDE, label = "segment width")
        Row(
            Modifier.fillMaxWidth().height(44.dp).clip(CircleShape.here()).background(glass.well)
                .drawBehind {
                    if (at < 0) return@drawBehind
                    val inset = 3.dp.toPx()
                    val high = size.height - 2 * inset
                    drawRoundRect(
                        Brush.verticalGradient(glass.lit, inset, inset + high), Offset(if (rtl) size.width - inset - from - wide else inset + from, inset),
                        Size(wide, high), CornerRadius(if (glass.square) 2.dp.toPx() else high / 2)
                    )
                }
                .selectableGroup()
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { i, option ->
                val on = i == at
                val usable = enabled(option)
                Box(
                    Modifier.weight(plan.widths[i].coerceAtLeast(1f)).fillMaxHeight().clip(CircleShape.here())
                        .selectable(on, enabled = usable, role = role) { onChoose(option) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        names[i], maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        style = style.copy(fontSize = style.fontSize * plan.scale, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                        color = when {
                            !usable -> c.onSurfaceVariant.copy(alpha = 0.45f)
                            on -> glass.onLit
                            else -> c.onSurface.copy(alpha = 0.86f)
                        }
                    )
                }
            }
        }
    }
}

private val SLIDE = spring<Float>(dampingRatio = 0.86f, stiffness = 560f)

/** How wide each part of [Segments] is, and by how much its letters are scaled down. */
internal class SegmentPlan(val widths: List<Float>, val scale: Float) {
    companion object {
        /** [need]: the names' own widths. [room]: what there is for all. [air]: beside each name. [least]: smaller than this it is not written. */
        fun of(need: List<Float>, room: Float, air: Float, least: Float): SegmentPlan {
            if (need.isEmpty()) return SegmentPlan(emptyList(), 1f)
            val equal = room / need.size
            if (need.max() + air <= equal) return SegmentPlan(need.map { equal }, 1f)
            val forNames = (room - air * need.size).coerceAtLeast(1f)
            val scale = (forNames / need.sum()).coerceIn(least.coerceAtMost(1f), 1f)
            val spare = ((forNames - need.sum() * scale) / need.size).coerceAtLeast(0f)
            return SegmentPlan(need.map { it * scale + air + spare }, scale)
        }
    }
}

/** Does one thing beside the text it belongs to. It looks smaller than the spot that can be tapped. */
@Composable
internal fun SmallButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier.heightIn(min = 48.dp).clickable(touches, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.heightIn(min = 36.dp).clip(CircleShape.here()).background(LocalGlass.current.track)
                .indication(touches, LocalIndication.current).padding(horizontal = 15.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp), maxLines = 1,
                color = if (enabled) c.onSurface else c.onSurface.copy(alpha = 0.4f)
            )
        }
    }
}

/** On or off. Off it is a quiet well with a pale knob, not a heavy frame. */
@Composable
internal fun OnOff(checked: Boolean, enabled: Boolean = true, onChange: ((Boolean) -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    val glass = LocalGlass.current
    val framed = glass.square || glass.framed
    Switch(
        checked = checked, onCheckedChange = onChange, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = c.primary, checkedThumbColor = c.onPrimary, checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = glass.track, uncheckedThumbColor = if (glass.dark || framed) c.onSurfaceVariant else Color.White,
            uncheckedBorderColor = if (framed) c.outline else Color.Transparent,
            disabledUncheckedBorderColor = Color.Transparent, disabledUncheckedTrackColor = glass.track.copy(alpha = glass.track.alpha * 0.6f)
        )
    )
}

/** The name of a setting and a word about it. */
@Composable
internal fun RowText(title: String, hint: String?, modifier: Modifier = Modifier, dimmed: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = if (dimmed) c.onSurfaceVariant else c.onSurface)
        if (!hint.isNullOrEmpty()) Text(hint, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
    }
}

/** Between two lines of a list. */
@Composable
internal fun Hairline(modifier: Modifier = Modifier) = HorizontalDivider(modifier, thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

/** A field to type in: a well in the card, with a line around it only while it is typed in. */
@Composable
internal fun fieldColors(): TextFieldColors {
    val c = MaterialTheme.colorScheme
    val glass = LocalGlass.current
    val framed = glass.square || glass.framed
    return OutlinedTextFieldDefaults.colors(
        unfocusedContainerColor = glass.well, focusedContainerColor = glass.well, disabledContainerColor = glass.well,
        unfocusedBorderColor = if (framed) c.outline else Color.Transparent, disabledBorderColor = Color.Transparent,
        focusedBorderColor = c.onSurface.copy(alpha = 0.6f), unfocusedPlaceholderColor = c.onSurfaceVariant, focusedPlaceholderColor = c.onSurfaceVariant
    )
}

/** A sign in a round well, in front of a line that has something to say. */
@Composable
internal fun Badge(lit: Boolean = false, across: Int = 28, content: @Composable (Color) -> Unit) {
    val glass = LocalGlass.current
    Box(
        Modifier.size(across.dp).clip(CircleShape.here()).background(Brush.verticalGradient(if (lit) glass.lit else listOf(glass.track, glass.track))),
        contentAlignment = Alignment.Center
    ) { content(if (lit) glass.onLit else MaterialTheme.colorScheme.onSurface) }
}
