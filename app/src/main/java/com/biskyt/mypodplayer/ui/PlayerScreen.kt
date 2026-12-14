package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.CARD_ALPHA
import com.biskyt.mypodplayer.ui.theme.Glass
import com.biskyt.mypodplayer.ui.theme.segmentColour
import kotlinx.coroutines.flow.flowOf

/**
 * The full player (design 4, board 5): the art, the seek bar with the found parts in colour, the controls with Next as
 * an icon, a row of small actions, and the next episode in Up next.
 */
@Composable
fun PlayerScreen(container: AppContainer, connection: PlayerConnection, onClose: (() -> Unit)?) {
    val player by connection.player.collectAsState()
    val e = rememberRow(container, player.episodeId)
    val settings by container.settings.settings.collectAsState(initial = null)
    val sleepAt by connection.sleepAt.collectAsState()
    val openEpisode = LocalOpenEpisode.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onClose != null) RoundIconButton(Icons.Rounded.KeyboardArrowDown, "Close the player", onClose)
            Text(
                "Playing from Up next",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            if (onClose != null) Spacer(Modifier.size(44.dp))
        }
        if (e == null) {
            Text("Nothing is playing", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(32.dp))
            return@Column
        }
        Spacer(Modifier.height(12.dp))
        Surface(
            shape = MaterialTheme.shapes.large,
            shadowElevation = 16.dp,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 340.dp).aspectRatio(1f),
        ) {
            Art(e.art, 340.dp, Modifier.fillMaxSize(), corner = 28.dp)
        }
        Spacer(Modifier.height(20.dp))
        Column(Modifier.fillMaxWidth()) {
            Text(e.showTitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 1)
            Text(
                e.title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        val duration = player.durationMs.takeIf { it > 0 } ?: e.durationMs ?: 0
        SeekBar(player.positionMs, duration, e.segments) { connection.seekTo(it) }
        Row(Modifier.fillMaxWidth()) {
            Text(clock(player.positionMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(
                "-" + clock(duration - player.positionMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        val s = settings ?: Settings()
        val back = s.skipBackSeconds * 1000L
        val forward = s.skipForwardSeconds * 1000L
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            SpeedButton(player.speed) { connection.setSpeed(it) }
            IconButton(onClick = { connection.skipBack() }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Replay10, "Back ${back / 1000} seconds", Modifier.size(34.dp))
            }
            FilledIconButton(
                onClick = { connection.toggle() },
                modifier = Modifier.size(80.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    if (player.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (player.playing) "Pause" else "Play",
                    Modifier.size(40.dp),
                )
            }
            IconButton(onClick = { connection.skipForward() }, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Forward30, "Forward ${forward / 1000} seconds", Modifier.size(34.dp))
            }
            IconButton(onClick = { connection.finish() }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.SkipNext, "Next episode", Modifier.size(30.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        // The buttons go on a second line where the player is narrow (beside Up next), so that no label is cut.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SleepButton(sleepAt) { connection.sleepIn(it) }
            SmallAction(Icons.Rounded.Replay, "Start again") { connection.toStart() }
            SmallAction(Icons.AutoMirrored.Rounded.Notes, "Details") {
                openEpisode(e.id)
                onClose?.invoke()
            }
        }
        Spacer(Modifier.height(12.dp))
        NextUp(container, e.id) { id ->
            openEpisode(id)
            onClose?.invoke()
        }
    }
}

/** A small round button with an icon only, on the screen's colours. */
@Composable
fun RoundIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Glass),
    ) { Icon(icon, label) }
}

/** One of the player's small actions: an icon and a short label on a pill. */
@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Glass),
    ) {
        Icon(icon, null, Modifier.size(16.dp))
        Text(label, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** The episode that plays after [playingId], as a card: a tap opens its details. */
@Composable
private fun NextUp(container: AppContainer, playingId: Long, onOpen: (Long) -> Unit) {
    // The queue's own rule, so that the card shows the episode that plays next.
    val nextId by remember(playingId) { container.queue.observeNextAfter(playingId) }.collectAsState(initial = null)
    val next = rememberRow(container, nextId) ?: return
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA),
        modifier = Modifier.fillMaxWidth().clickable { onOpen(next.id) },
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(next.art, 40.dp, corner = 10.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Next", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(next.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
        val label = sleepAt?.let { "${((it - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)} min" } ?: "Sleep"
        SmallAction(Icons.Rounded.Bedtime, label) { open = true }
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

/** The mini player's test tag. */
const val MINI_PLAYER = "mini-player"

/** The small player over the tabs. Tap it to open the full player. */
@Composable
fun MiniPlayer(container: AppContainer, connection: PlayerConnection, onOpen: () -> Unit) {
    val player by connection.player.collectAsState()
    val e = rememberRow(container, player.episodeId) ?: return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clickable(onClick = onOpen)
            .testTag(MINI_PLAYER),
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
internal fun rememberRow(container: AppContainer, id: Long?): EpisodeRow? {
    val row by remember(id) { id?.let { container.db.episodes().observeRow(it) } ?: flowOf(null) }.collectAsState(initial = null)
    return row
}
