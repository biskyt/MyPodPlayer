package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.ui.theme.segmentColour

/** One action in an episode's menu. */
data class EpisodeAction(val label: String, val run: () -> Unit)

/** An episode in a list: its art, show, title, length, what is left, and whether it is downloaded and checked. */
@Composable
fun EpisodeCard(
    row: EpisodeRow,
    onPlay: () -> Unit,
    actions: List<EpisodeAction>,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    showArt: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            Modifier.clickable { menu = true }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            if (showArt) {
                Art(row.art, 64.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    row.showTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    row.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (row.played) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusIcon(row)
                    Text(details(row), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SkipDots(row)
                }
                val duration = row.durationMs
                if (duration != null && row.positionMs > 0 && !row.played) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (row.positionMs.toFloat() / duration).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    actions.forEach { action ->
                        DropdownMenuItem(text = { Text(action.label) }, onClick = {
                            menu = false
                            action.run()
                        })
                    }
                }
            }
            FilledTonalIconButton(onClick = onPlay) {
                Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, "Play")
            }
        }
    }
}

private fun details(row: EpisodeRow): String {
    val parts = mutableListOf(day(row.publishedAt))
    val duration = row.durationMs
    when {
        row.played -> parts += "Played"
        duration != null && row.positionMs > 0 -> parts += "${length(duration - row.positionMs)} left"
        duration != null -> parts += length(duration)
    }
    return parts.filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
private fun StatusIcon(row: EpisodeRow) {
    val size = Modifier.size(16.dp)
    when {
        row.played -> Icon(Icons.Rounded.CheckCircle, "Played", size, tint = MaterialTheme.colorScheme.tertiary)
        row.download == DownloadState.DONE -> Icon(Icons.Rounded.DownloadDone, "Downloaded", size, tint = MaterialTheme.colorScheme.primary)
        row.download == DownloadState.FAILED -> Icon(
            Icons.Rounded.ErrorOutline,
            "Download failed",
            size,
            tint = MaterialTheme.colorScheme.error
        )
        row.download == DownloadState.QUEUED || row.download == DownloadState.RUNNING ->
            Icon(Icons.Rounded.CloudDownload, "Downloading", size, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A coloured dot for each kind of part that the analysis found. */
@Composable
private fun SkipDots(row: EpisodeRow) {
    if (row.analysis == AnalysisState.RUNNING) {
        Text("Checking…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        return
    }
    row.segments.map { it.kind }.distinct().sorted().forEach { kind ->
        Surface(color = segmentColour(kind), modifier = Modifier.size(8.dp), shape = CircleShape) {}
    }
}
