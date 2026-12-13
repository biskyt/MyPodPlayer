package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material.icons.automirrored.rounded.ManageSearch
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.CARD_ALPHA
import com.biskyt.mypodplayer.ui.theme.Glass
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
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                colors = clearBarColors(),
                title = { Text(r?.showTitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            )
            if (r != null) EpisodeDetails(r, episode?.description.orEmpty(), connection, actionsFor(r), onShow)
        }
    }
}

/**
 * The page under its top bar (design 4, board 6): the art and title, one large Play, four round actions (the rest are in
 * More), the scan's result, the transcript and the description.
 */
@Composable
private fun EpisodeDetails(
    r: EpisodeRow,
    description: String,
    connection: PlayerConnection,
    actions: List<EpisodeAction>,
    onShow: (Long) -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    fun action(role: EpisodeAction.Role) = actions.firstOrNull { it.role == role }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Surface(shape = MaterialTheme.shapes.medium, shadowElevation = 10.dp) { Art(r.art, 104.dp, corner = 20.dp) }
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
                    style = MaterialTheme.typography.bodySmall,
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
        Button(
            onClick = { connection.play(r.id) },
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(56.dp),
        ) {
            Icon(Icons.Rounded.PlayArrow, null)
            Text(playLabel(r), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            action(EpisodeAction.Role.PLAY_NEXT)?.let { RoundAction(Icons.Rounded.QueuePlayNext, "Play next", it.run) }
            val scan = action(EpisodeAction.Role.SCAN)
            val download = action(EpisodeAction.Role.DOWNLOAD)
            when {
                scan != null -> RoundAction(Icons.AutoMirrored.Rounded.ManageSearch, "Scan", scan.run)
                download != null -> RoundAction(Icons.Rounded.Download, "Download", download.run)
            }
            action(EpisodeAction.Role.PLAYED)?.let {
                RoundAction(
                    if (r.played) Icons.Rounded.RemoveDone else Icons.Rounded.Done,
                    if (r.played) "Not played" else "Played",
                    it.run
                )
            }
            RoundAction(Icons.Rounded.MoreHoriz, "More") { more = true }
        }
        ScanResult(r, action(EpisodeAction.Role.SCAN_INFO))
        TranscriptSection(r.id, r.analysisNote)
        if (description.isNotBlank()) {
            SectionTitle("About this episode", HEADING)
            // The feed's description, with its links (they open in the browser).
            val text = remember(description) { AnnotatedString.fromHtml(description) }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f))
        }
        Spacer(Modifier.height(32.dp))
    }
    if (more) {
        MoreSheet(r.title, actions.filter { it.role in IN_MORE }) {
            more =
                false
        }
    }
}

/** "Play · 31 min without adverts": the time left, less the adverts and sponsor messages found. */
private fun playLabel(r: EpisodeRow): String {
    val resume = r.positionMs > 0 && !r.played
    val verb = if (resume) "Resume" else "Play"
    val length = r.durationMs ?: return verb
    val from = if (resume) r.positionMs else 0
    // Only the adverts still to come count.
    val adverts = r.segments.filter { (it.kind == SegmentKind.AD || it.kind == SegmentKind.SPONSOR) && it.endMs > from }
    val skipped = adverts.sumOf { it.endMs - maxOf(it.startMs, from) }
    val minutes = ((length - from - skipped) / 60_000).coerceAtLeast(1)
    return if (adverts.isEmpty()) "$verb · $minutes min" else "$verb · $minutes min without adverts"
}

/** One of the page's round actions: an icon over a short label. */
@Composable
private fun RowScope.RoundAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = CircleShape, color = Glass, modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null) }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}

/** The last scan's result as one row: what it found, in colour; a tap tells more about the scan. */
@Composable
private fun ScanResult(r: EpisodeRow, about: EpisodeAction?) {
    val again = r.analysis == AnalysisState.WAITING || r.analysis == AnalysisState.RUNNING
    if (r.segments.isEmpty() && r.analysis != AnalysisState.DONE && r.analysis != AnalysisState.FAILED) return
    val found = r.segments.groupBy { it.kind }
    val text = when {
        again -> "A new scan runs. The parts below still skip"
        r.analysis == AnalysisState.FAILED -> "The scan failed"
        found.isEmpty() -> "The scan found nothing to skip"
        else -> found.entries.joinToString(", ") { (kind, parts) -> "${parts.size} ${kindName(kind).lowercase()}" } +
            " · " + clock(r.segments.sumOf { it.lengthMs })
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA),
        modifier = Modifier.fillMaxWidth().padding(top = 20.dp).clickable(enabled = about != null) { about?.run?.invoke() },
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(text, style = MaterialTheme.typography.titleSmall)
            r.segments.forEach { s ->
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = segmentColour(s.kind), shape = CircleShape, modifier = Modifier.size(8.dp)) {}
                    Text(
                        "${kindName(s.kind)}  ${clock(s.startMs)} to ${clock(s.endMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/** The actions used less often (design 4, board 7), on a sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreSheet(title: String, actions: List<EpisodeAction>, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        actions.forEach { a ->
            val delete = a.role == EpisodeAction.Role.DELETE
            ListItem(
                headlineContent = {
                    Text(a.label, color = if (delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onClose()
                    a.run()
                },
            )
        }
        Spacer(Modifier.height(24.dp))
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

/** The menu's entries that are not the page's own buttons: they go in More. */
private val IN_MORE = setOf(EpisodeAction.Role.OTHER, EpisodeAction.Role.SHOW, EpisodeAction.Role.DELETE)
