package de.tomkainz.sonoslive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// The choice of how the app looks: what it is made of, shown as small pictures, and how bright it is.

@Composable
internal fun LookChoice() {
    val context = LocalContext.current
    val skin by AppState.skin.collectAsStateWithLifecycle()
    val look by AppState.look.collectAsStateWithLifecycle()
    val dark = looksDark()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (value in Skin.entries) {
            SkinTile(stringResource(value.title), value == skin, Modifier.weight(1f), { AppState.setSkin(value) }) {
                when (value) {
                    Skin.GLASS -> glassPicture(dark)
                    Skin.PLAIN -> plainPicture(dark)
                    Skin.RETRO -> retroPicture(dark)
                }
            }
        }
    }
    Row(Modifier.padding(top = 12.dp).sideways(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (value in Look.entries) {
            TextPill(stringResource(value.title), look == value) { AppState.setLook(value, context) }
        }
    }
}

@Composable
private fun SkinTile(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit, picture: DrawScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(
            Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(15.dp))
                .border(if (selected) 3.dp else 1.dp, if (selected) c.primary else c.outlineVariant, RoundedCornerShape(15.dp))
        ) { picture() }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            // Also told by a sign, not by the frame alone.
            if (selected) Symbol(Sign.CHECK, c.onSurface, 15.dp)
            Text(
                name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = if (selected) c.onSurface else c.onSurfaceVariant
            )
        }
    }
}

/** A card with a line of text and a bar, and the apps under it: the start page, as small as it gets. */
private fun DrawScope.page(card: Color, edge: Color, ink: Color, apps: List<Color>) {
    val left = size.width * 0.14f
    val wide = size.width - 2 * left
    val top = size.height * 0.17f
    val high = size.height * 0.36f
    val round = CornerRadius(9.dp.toPx())
    drawRoundRect(card, Offset(left, top), Size(wide, high), round)
    drawRoundRect(edge, Offset(left, top), Size(wide, high), round, style = Stroke(1.dp.toPx()))
    val line = 5.dp.toPx()
    val inner = left + 10.dp.toPx()
    drawRoundRect(ink, Offset(inner, top + high * 0.25f), Size(wide * 0.45f, line), CornerRadius(line))
    drawRoundRect(ink.copy(alpha = 0.25f), Offset(inner, top + high * 0.62f), Size(wide - 20.dp.toPx(), line), CornerRadius(line))
    drawRoundRect(ink, Offset(inner, top + high * 0.62f), Size((wide - 20.dp.toPx()) * 0.6f, line), CornerRadius(line))
    val r = minOf(9.dp.toPx(), wide / 10)
    apps.forEachIndexed { i, color -> drawCircle(color, r, Offset(left + r + i * (wide - 2 * r) / (apps.size - 1), size.height * 0.74f)) }
}

private fun DrawScope.glassPicture(dark: Boolean) {
    val glass = if (dark) DarkGlass else LightGlass
    drawRect(if (dark) Color(0xFF0C0D0F) else Color(0xFFF1EEF1))
    fun light(color: Color, x: Float, y: Float, far: Float) {
        val middle = Offset(size.width * x, size.height * y)
        drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), middle, size.width * far), size.width * far, middle)
    }
    light(if (dark) Color(0xFF8A1050) else Color(0xFFFFA9CF), 0.1f, 0.25f, 0.6f)
    light(if (dark) Color(0xFF0B5A48) else Color(0xFF9FE3CF), 0.75f, 0.4f, 0.55f)
    light(if (dark) Color(0xFF5A1030) else Color(0xFFFFC3B0), 0.9f, 1f, 0.5f)
    val ink = if (dark) Color.White else Color(0xFF17181A)
    page(glass.fill.first(), glass.edge.first(), ink, List(4) { glass.button.first() })
}

private fun DrawScope.plainPicture(dark: Boolean) {
    val flat = if (dark) DarkFlat else LightFlat
    drawRect(flat.ground)
    // Any colours: they stand for the icons of the apps.
    page(flat.fill.first(), Color.Transparent, if (dark) Color.White else Color.Black, listOf(0xFF1ED760, 0xFFFF2D46, 0xFF2F7BFF, 0xFFFFB000).map { Color(it) })
}

private fun DrawScope.retroPicture(dark: Boolean) {
    val lcd = if (dark) DarkLcd else LightLcd
    drawRect(if (dark) Color(0xFF1E1E20) else Color(0xFFEFEFEC))
    val wide = size.width * 0.6f
    val left = (size.width - wide) / 2
    val top = 11.dp.toPx()
    val high = size.height * 0.36f
    drawRoundRect(lcd.ground, Offset(left, top), Size(wide, high), CornerRadius(3.dp.toPx()))
    drawRoundRect(if (dark) Color.Black else Color(0xFF8E918E), Offset(left, top), Size(wide, high), CornerRadius(3.dp.toPx()), style = Stroke(1.dp.toPx()))
    val row = high / 4.4f
    drawRect(lcd.onButton, Offset(left, top + row * 1.7f), Size(wide, row))
    for (i in 0..2) drawRect(
        if (i == 1) lcd.ground else lcd.onButton, Offset(left + 5.dp.toPx(), top + row * (0.85f + 1.12f * i)), Size(wide * (0.5f - 0.1f * i), 2.5.dp.toPx())
    )
    val middle = Offset(size.width / 2, size.height * 0.72f)
    val r = size.height * 0.2f
    drawCircle(if (dark) Color(0xFF3A3A3D) else Color(0xFFCFCFCC), r, middle)
    drawCircle(if (dark) Color(0xFF1E1E20) else Color(0xFFF7F7F5), r * WHEEL_CENTRE, middle)
}
