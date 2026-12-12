package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.segmentColour
import com.biskyt.mypodplayer.work.transcriptFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An episode's details: its art, podcast and title, its date and length, what to do with it, the parts that the
 * scan found, and its description with working links.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EpisodeScreen(
    container: AppContainer,
    connection: PlayerConnection,
    episodeId: Long,
    actionsFor: (EpisodeRow) -> List<EpisodeAction>,
    onShow: (Long) -> Unit,
    onBack: () -> Unit,
) {
    val row by remember(episodeId) { container.db.episodes().observeRow(episodeId) }.collectAsState(initial = null)
    val episode by remember(episodeId) { container.db.episodes().observe(episodeId) }.collectAsState(initial = null)
    val r = row
    // While the row loads, the page shows its Back button. When the episode goes (a refresh removed it), the page closes.
    var loaded by remember(episodeId) { mutableStateOf(false) }
    LaunchedEffect(r == null) {
        if (r != null) {
            loaded = true
        } else if (loaded) {
            onBack()
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(r?.showTitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
        )
        if (r == null) return@Column
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Art(r.art, 112.dp, corner = 18.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        r.showTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onShow(r.showId) },
                    )
                    Text(r.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 4.dp))
                    Text(
                        details(r, full = true),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            r.failureReason?.let { why ->
                Text(
                    "The download failed: $why The app tries again later.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            // The first action is Play. The others are the episode's menu, as on every list.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { connection.play(r.id) }) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text(if (r.positionMs > 0 && !r.played) "Resume" else "Play")
                }
                actionsFor(r).filterNot { it.toShow }.forEach { action ->
                    OutlinedButton(onClick = action.run) { Text(action.label) }
                }
            }
            if (r.segments.isNotEmpty()) {
                SectionTitle("Parts that the scan found", HEADING)
                r.segments.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = segmentColour(s.kind), shape = CircleShape, modifier = Modifier.size(10.dp)) {}
                        Text(
                            "${kindName(s.kind)}: ${clock(s.startMs)} to ${clock(s.endMs)} (${clock(s.lengthMs)})",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    }
                }
            }
            TranscriptSection(r.id, r.analysisNote)
            val description = episode?.description.orEmpty()
            if (description.isNotBlank()) {
                SectionTitle("About this episode", HEADING)
                // The feed's description, with its links (they open in the browser).
                val text = remember(description) { AnnotatedString.fromHtml(description) }
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/**
 * The transcript that the last scan kept (Settings › Keep transcripts), as timed lines, with Share. [key] reads the
 * file again after a new scan.
 */
@Composable
private fun TranscriptSection(episodeId: Long, key: Any?) {
    val context = LocalContext.current
    val vtt by produceState<String?>(null, episodeId, key) {
        value = withContext(Dispatchers.IO) { transcriptFile(context, episodeId).takeIf { it.exists() }?.readText() }
    }
    val text = vtt ?: return
    var open by remember { mutableStateOf(false) }
    SectionTitle("Transcript", HEADING)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { open = !open }) { Text(if (open) "Hide the transcript" else "Show the transcript") }
        // As a file: a long episode's transcript is too large to send as text.
        OutlinedButton(onClick = { shareFile(context, transcriptFile(context, episodeId), "Share the transcript") }) { Text("Share") }
    }
    if (open) {
        // One text for the whole transcript: a long episode has more than a thousand lines.
        val lines = remember(text) { Transcript.parseTimed(text).joinToString("\n") { "${clock(it.startMs)}  ${it.text}" } }
        Text(lines, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The page has its own side margin, so its headings have none. */
private val HEADING = PaddingValues(top = 24.dp, bottom = 8.dp)
