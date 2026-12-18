package de.tomkainz.sonoslive

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.ceil
import kotlin.math.floor

// ---- Party: guests wish for titles --------------------------------------------

@Composable
internal fun PartyPage() {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val on by Jukebox.on.collectAsStateWithLifecycle()
    val address by Jukebox.address.collectAsStateWithLifecycle()
    val wishes by Jukebox.wishes.collectAsStateWithLifecycle()
    val guests by Jukebox.guests.collectAsStateWithLifecycle()
    val limit by Jukebox.limit.collectAsStateWithLifecycle()
    val fill by Jukebox.fill.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) Jukebox.start(context) else AppState.message.value = AppState.text(R.string.party_need_music)
    }

    GlassCard(Modifier.fillMaxWidth(), CARD) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val link = address
            if (!on || link == null) {
                Text(stringResource(R.string.party_title), style = MaterialTheme.typography.titleMedium.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                    color = c.onSurface, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.party_intro), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp))
                Button(onClick = { if (MusicLibrary.isAllowed(context)) Jukebox.start(context) else ask.launch(MusicLibrary.permission) },
                    modifier = Modifier.fillMaxWidth().height(52.dp)) { Text(stringResource(R.string.party_start)) }
            } else {
                Text(stringResource(R.string.party_scan), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = c.onSurface, textAlign = TextAlign.Center)
                val code = remember(link) { QrCode.of(link) }
                val label = stringResource(R.string.party_code)
                if (code != null) QrPicture(code, Modifier.padding(vertical = 16.dp).widthIn(max = 248.dp).fillMaxWidth().semantics { contentDescription = label })
                SelectionContainer {
                    Text(link.removePrefix("http://"), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                Text(
                    if (guests == 0) stringResource(R.string.party_no_guests) else pluralStringResource(R.plurals.party_guests, guests, guests),
                    style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
                )
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { Jukebox.stop() }, modifier = Modifier.weight(1f).height(48.dp)) {
                        Text(stringResource(R.string.party_stop), color = c.onSurface)
                    }
                    Button(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                        runCatching { context.startActivity(Intent.createChooser(send, null)) }
                    }, modifier = Modifier.weight(1f).height(48.dp)) { Text(stringResource(R.string.party_send)) }
                }
            }
        }
    }

    if (on) {
        Text(stringResource(R.string.party_wishes), style = MaterialTheme.typography.titleMedium.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
            color = c.onBackground, modifier = Modifier.padding(start = 4.dp, top = 22.dp, bottom = 10.dp))
        GlassCard(Modifier.fillMaxWidth(), ROW) {
            if (wishes.isEmpty()) {
                Text(stringResource(R.string.party_no_wishes), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            } else Column(Modifier.padding(vertical = 4.dp)) {
                wishes.forEachIndexed { i, shown ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 76.dp), color = c.outlineVariant)
                    WishRow(shown, first = i == 0)
                }
            }
        }
    }

    Spacer(Modifier.height(10.dp))
    GlassCard(Modifier.fillMaxWidth(), ROW) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.party_limit), style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.party_limit_hint), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            Row(Modifier.padding(top = 10.dp, bottom = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Jukebox.LIMITS.forEach { n ->
                    TextPill(if (n == 0) stringResource(R.string.party_unlimited) else "$n", limit == n) { Jukebox.setLimit(n) }
                }
            }
            SwitchRow(stringResource(R.string.party_fill), stringResource(R.string.party_fill_hint), fill) { Jukebox.setFill(it) }
        }
    }
    Text(stringResource(R.string.party_privacy), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp))
}

@Composable
private fun WishRow(shown: Jukebox.Shown, first: Boolean) {
    val c = MaterialTheme.colorScheme
    val picture = cover(shown.track)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(8.dp)
        if (picture != null) Image(picture.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(shape))
        else Box(Modifier.size(44.dp).background(c.surfaceContainerHighest, shape), contentAlignment = Alignment.Center) { NoteGlyph(c.onSurfaceVariant) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(shown.track.title, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp), color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(shown.track.artist, pluralStringResource(R.plurals.party_votes, shown.wish.votes.size, shown.wish.votes.size)).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (!first) {
            val up = stringResource(R.string.party_first, shown.track.title)
            IconSpot({ Jukebox.front(shown.wish.id) }, Modifier.semantics { contentDescription = up }) { UpGlyph(c.onSurface) }
        }
        val out = stringResource(R.string.party_remove, shown.track.title)
        IconSpot({ Jukebox.remove(shown.wish.id) }, Modifier.semantics { contentDescription = out }) { CloseGlyph(c.onSurfaceVariant) }
    }
}

/** Always black on white, in the dark look too: many phones cannot read it the other way round. */
@Composable
private fun QrPicture(code: QrCode, modifier: Modifier) {
    Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(18.dp)).background(Color.White)) {
        Canvas(Modifier.fillMaxSize()) {
            val cell = size.width / (code.size + 2 * QUIET)
            for (y in 0 until code.size) for (x in 0 until code.size) {
                if (!code[x, y]) continue
                // On whole pixels, or fine white lines run through the black.
                val left = floor((x + QUIET) * cell)
                val top = floor((y + QUIET) * cell)
                drawRect(Color.Black, Offset(left, top), Size(ceil((x + QUIET + 1) * cell) - left, ceil((y + QUIET + 1) * cell) - top))
            }
        }
    }
}

/** The white rim a code needs, in its own cells. */
private const val QUIET = 4
