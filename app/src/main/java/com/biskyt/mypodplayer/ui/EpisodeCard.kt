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
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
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
/**
 * One entry of an episode's menu. [role] marks the entries that the episode's page shows as its own buttons; the rest
 * go in its More sheet.
 */
data class EpisodeAction(val label: String, val role: Role = Role.OTHER, val run: () -> Unit) {
    enum class Role { PLAY_NEXT, SCAN, DOWNLOAD, PLAYED, SCAN_INFO, SHOW, DELETE, OTHER }
}

/**
 * An episode in a list, in two lines, so that it fits a narrow phone:
 * - the art, the show, the title and the play button;
 * - the date and time left, what the app is doing with it (a download or a check, with its progress), the marks of
 *   the parts it found, and the menu.
 */
@Composable
fun EpisodeCard(
    row: EpisodeRow,
    onPlay: () -> Unit,
    /** The menu, made when it opens: a list redraws its cards often. */
    actions: () -> List<EpisodeAction>,
    modifier: Modifier = Modifier,
    playing: Boolean = false,
    showArt: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val open = LocalOpenEpisode.current
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        // A tap opens the episode's details. The menu is on the ⋮ button.
        Column(Modifier.clickable { open(row.id) }.padding(start = 10.dp, top = 10.dp, end = 6.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                leading?.invoke()
                if (showArt) {
                    Art(row.art, 56.dp)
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
                }
                FilledTonalIconButton(onClick = onPlay) {
                    Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, "Play")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    details(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Status(row)
                SkipDots(row)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (menu) {
                            actions().forEach { action ->
                                DropdownMenuItem(text = { Text(action.label) }, onClick = {
                                    menu = false
                                    action.run()
                                })
                            }
                        }
                    }
                }
            }
            val duration = row.durationMs
            if (duration != null && row.positionMs > 0 && !row.played) {
                LinearProgressIndicator(
                    progress = { (row.positionMs.toFloat() / duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(end = 4.dp, bottom = 6.dp).height(3.dp).clip(CircleShape),
                )
            }
        }
    }
}

/**
 * The episode's date, then its state: played, the time left, or its length. [full] (the episode's page) gives the
 * length and the time left both, and "Played" after them.
 */
internal fun details(row: EpisodeRow, full: Boolean = false): String {
    val parts = mutableListOf(day(row.publishedAt))
    val duration = row.durationMs
    // The time left, when the episode was started and not finished.
    val left = duration?.takeIf { row.positionMs > 0 && !row.played }?.let { "${length(it - row.positionMs)} left" }
    if (full) {
        duration?.let { parts += length(it) }
        left?.let { parts += it }
        if (row.played) parts += "Played"
    } else {
        when {
            row.played -> parts += "Played"
            left != null -> parts += left
            duration != null -> parts += length(duration)
        }
    }
    return parts.filter { it.isNotEmpty() }.joinToString(" · ")
}

/** What the app is doing with the episode: a ring with the progress of a download or a check, or an icon. */
@Composable
private fun Status(row: EpisodeRow) {
    val small = Modifier.size(18.dp)
    when {
        row.analysis == AnalysisState.RUNNING -> Progress(row.analysisNote ?: "Scan", row.analysisProgress)
        row.download == DownloadState.RUNNING -> {
            val size = row.sizeBytes?.takeIf { it > 0 }
            Progress("Download", size?.let { (row.downloadedBytes.toFloat() / it).coerceIn(0f, 1f) })
        }
        row.download == DownloadState.QUEUED -> Progress("Waits", null)
        row.analysis == AnalysisState.WAITING -> Text("Queued for scan", style = MaterialTheme.typography.labelSmall, maxLines = 1)
        row.played -> Icon(Icons.Rounded.CheckCircle, "Played", small, tint = MaterialTheme.colorScheme.tertiary)
        row.download == DownloadState.DONE -> Icon(
            Icons.Rounded.DownloadDone,
            "Downloaded",
            small,
            tint = MaterialTheme.colorScheme.primary
        )
        row.download == DownloadState.FAILED -> Icon(
            Icons.Rounded.ErrorOutline,
            "Download failed",
            small,
            tint = MaterialTheme.colorScheme.error
        )
    }
}

/** A small ring and a short label, such as "Compare 40%". A null [fraction] turns the ring without end. */
@Composable
private fun Progress(label: String, fraction: Float?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val ring = Modifier.size(16.dp)
        if (fraction == null) {
            CircularProgressIndicator(ring, strokeWidth = 2.dp)
        } else {
            CircularProgressIndicator(progress = { fraction }, modifier = ring, strokeWidth = 2.dp)
        }
        val percent = fraction?.let { " ${(it * 100).toInt()}%" }.orEmpty()
        Text(
            label + percent,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** A coloured dot for each kind of part that the check found. */
@Composable
private fun SkipDots(row: EpisodeRow) {
    if (row.analysis == AnalysisState.RUNNING) return
    row.segments.map { it.kind }.distinct().sorted().forEach { kind ->
        Surface(color = segmentColour(kind), modifier = Modifier.size(8.dp), shape = CircleShape) {}
    }
}
