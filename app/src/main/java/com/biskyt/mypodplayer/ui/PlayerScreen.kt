package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.segmentColour
import kotlinx.coroutines.flow.flowOf

/** The full player: art, the seek bar with the found parts, and the controls. */
@Composable
fun PlayerScreen(container: AppContainer, connection: PlayerConnection, onClose: (() -> Unit)?) {
    val player by connection.player.collectAsState()
    val e = rememberRow(container, player.episodeId)
    val settings by container.settings.settings.collectAsState(initial = null)
    val sleepAt by connection.sleepAt.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onClose != null) {
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.Start)) {
                Icon(Icons.Rounded.KeyboardArrowDown, "Close the player")
            }
        }
        if (e == null) {
            Text("Nothing is playing", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(32.dp))
            return@Column
        }
        Spacer(Modifier.weight(0.5f))
        Surface(shape = MaterialTheme.shapes.large, shadowElevation = 12.dp, modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
            Art(e.art, 360.dp, Modifier.fillMaxWidth().aspectRatio(1f), corner = 28.dp)
        }
        Spacer(Modifier.height(24.dp))
        Text(e.showTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            e.title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(20.dp))
        val duration = player.durationMs.takeIf { it > 0 } ?: e.durationMs ?: 0
        SeekBar(player.positionMs, duration, e.segments) { connection.seekTo(it) }
        Row(Modifier.fillMaxWidth()) {
            Text(clock(player.positionMs), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text("-" + clock(duration - player.positionMs), style = MaterialTheme.typography.labelMedium)
        }
        SegmentChips(e.segments, player.positionMs) { connection.seekTo(it) }
        Spacer(Modifier.height(12.dp))
        val s = settings ?: Settings()
        val back = s.skipBackSeconds * 1000L
        val forward = s.skipForwardSeconds * 1000L
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            IconButton(onClick = { connection.skip(-back) }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Replay10, "Back ${back / 1000} seconds", Modifier.size(36.dp))
            }
            FilledIconButton(
                onClick = { connection.toggle() },
                modifier = Modifier.size(84.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (player.playing) "Pause" else "Play",
                    Modifier.size(44.dp)
                )
            }
            IconButton(onClick = { connection.skip(forward) }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Forward30, "Forward ${forward / 1000} seconds", Modifier.size(36.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpeedButton(player.speed) { connection.setSpeed(it) }
            SleepButton(sleepAt) { connection.sleepIn(it) }
            TextButton(onClick = { connection.seekTo(0) }) { Text("Start again") }
            TextButton(onClick = { connection.finish() }) {
                Icon(Icons.AutoMirrored.Rounded.NavigateNext, null)
                Text("Next")
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

/** The seek bar. The found parts are coloured blocks on it. Tap or drag to move. */
@Composable
fun SeekBar(positionMs: Long, durationMs: Long, segments: List<Segment>, onSeek: (Long) -> Unit) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val played = MaterialTheme.colorScheme.primary
    val fraction = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .pointerInput(durationMs) {
                detectTapGestures { onSeek(((it.x / size.width) * durationMs).toLong()) }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { dragFraction = (it.x / size.width).coerceIn(0f, 1f) },
                    onHorizontalDrag = { change, _ -> dragFraction = (change.position.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        dragFraction?.let { onSeek((it * durationMs).toLong()) }
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null },
                )
            },
    ) {
        val h = 6.dp.toPx()
        val y = size.height / 2 - h / 2
        drawRoundRect(track, Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
        drawRoundRect(played, Offset(0f, y), Size(size.width * fraction, h), CornerRadius(h / 2))
        if (durationMs > 0) {
            for (s in segments) {
                val x0 = size.width * s.startMs / durationMs
                val x1 = size.width * s.endMs / durationMs
                drawRoundRect(
                    segmentColour(s.kind),
                    Offset(x0, y - 3.dp.toPx()),
                    Size((x1 - x0).coerceAtLeast(3f), h + 6.dp.toPx()),
                    CornerRadius(3f)
                )
            }
        }
        drawCircle(played, 9.dp.toPx(), Offset(size.width * fraction, size.height / 2))
    }
}

/** A chip for each found part: tap it to go there, or past it if the player is in it. */
@Composable
private fun SegmentChips(segments: List<Segment>, positionMs: Long, onSeek: (Long) -> Unit) {
    if (segments.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        items(segments) { s ->
            val inside = positionMs in s.startMs until s.endMs
            AssistChip(
                onClick = { onSeek(if (inside) s.endMs else s.startMs) },
                label = { Text(if (inside) "Skip ${kindName(s.kind).lowercase()}" else "${kindName(s.kind)} ${clock(s.startMs)}") },
                leadingIcon = { Surface(color = segmentColour(s.kind), shape = CircleShape, modifier = Modifier.size(10.dp)) {} },
                colors = if (inside) {
                    AssistChipDefaults.assistChipColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                } else {
                    AssistChipDefaults.assistChipColors()
                },
            )
        }
    }
}

@Composable
private fun SpeedButton(speed: Float, onSpeed: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("${"%.2f".format(speed).trimEnd('0').trimEnd('.')}×") }
        DropdownMenu(open, { open = false }) {
            listOf(0.8f, 1f, 1.1f, 1.2f, 1.3f, 1.5f, 1.75f, 2f, 2.5f).forEach { s ->
                DropdownMenuItem(text = { Text("$s×") }, onClick = {
                    open = false
                    onSpeed(s)
                })
            }
        }
    }
}

@Composable
private fun SleepButton(sleepAt: Long?, onSleep: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Rounded.Bedtime, null, Modifier.size(18.dp))
            if (sleepAt != null) Text(" ${((sleepAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)} min")
        }
        DropdownMenu(open, { open = false }) {
            listOf(5, 15, 30, 45, 60).forEach { m ->
                DropdownMenuItem(text = { Text("$m minutes") }, onClick = {
                    open = false
                    onSleep(m)
                })
            }
            if (sleepAt != null) {
                DropdownMenuItem(text = { Text("Turn off") }, onClick = {
                    open = false
                    onSleep(null)
                })
            }
        }
    }
}

/** The small player over the tabs. Tap it to open the full player. */
@Composable
fun MiniPlayer(container: AppContainer, connection: PlayerConnection, onOpen: () -> Unit) {
    val player by connection.player.collectAsState()
    val e = rememberRow(container, player.episodeId) ?: return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clickable(onClick = onOpen),
    ) {
        Column {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(e.art, 44.dp, corner = 8.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(e.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        e.showTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                IconButton(onClick = { connection.toggle() }) {
                    Icon(if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (player.playing) "Pause" else "Play")
                }
            }
            val duration = player.durationMs.takeIf { it > 0 } ?: e.durationMs ?: 0
            if (duration > 0) {
                LinearProgressIndicator(
                    progress = { (player.positionMs.toFloat() / duration).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    drawStopIndicator = {},
                )
            }
        }
    }
}

/** The playing episode's row: its title, show, art, length and found parts. */
@Composable
private fun rememberRow(container: AppContainer, id: Long?): EpisodeRow? {
    val row by remember(id) { id?.let { container.db.episodes().observeRow(it) } ?: flowOf(null) }.collectAsState(initial = null)
    return row
}
