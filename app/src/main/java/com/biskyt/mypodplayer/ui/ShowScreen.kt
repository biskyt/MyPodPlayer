package com.biskyt.mypodplayer.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.feed.PodcastHost
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowScreen(
    container: AppContainer,
    connection: PlayerConnection,
    showId: Long,
    actionsFor: (EpisodeRow) -> List<EpisodeAction>,
    onBack: () -> Unit,
) {
    val show by remember(showId) { container.db.shows().observe(showId) }.collectAsState(initial = null)
    val episodes by remember(showId) { container.db.episodes().observeRows(showId) }.collectAsState(initial = emptyList())
    val playingId by connection.playingId.collectAsState()
    val hidePlayed by remember { container.settings.settings.map { it.hidePlayed } }.collectAsState(initial = false)
    var settings by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // The mark to confirm: all played (true) or all not played (false).
    var confirmMark by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    val s = show ?: return
    // The company that hosts the podcast's files, from its newest audio's address and its feed's (`PodcastHost`).
    val host = produceState<String?>(null, s.id, s.feedUrl, episodes.size) {
        value = PodcastHost.name(container.db.episodes().newestAudio(s.id), s.feedUrl)
    }.value
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = clearBarColors(),
            title = { Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.Tune, "Podcast Settings") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        listOf(true, false).forEach { played ->
                            DropdownMenuItem(
                                text = { Text(if (played) "Mark all as played" else "Mark all as not played") },
                                enabled = episodes.any { it.played != played && it.id != playingId },
                                onClick = {
                                    menu = false
                                    confirmMark = played
                                },
                            )
                        }
                    }
                }
            },
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    Art(s.imageUrl, 128.dp, corner = 20.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleLarge)
                        Text(s.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Text(
                            "${count(episodes.size, "episode")} · ${episodes.count { !it.played }} not played" +
                                host?.let { "\nHosted on $it" }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        s.checkError?.let {
                            Text(
                                "Last feed update: $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
            item {
                val text =
                    remember(s.description) { HtmlCompat.fromHtml(s.description, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim() }
                Text(
                    text,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).animateContentSize().clickable { expanded = !expanded },
                )
            }
            item {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { settings = true }) { Text("Podcast Settings") }
                    OutlinedButton(onClick = { confirmRemove = true }) { Text("Unsubscribe") }
                }
            }
            item {
                FilterChip(
                    selected = hidePlayed,
                    onClick = { scope.launch { container.settings.update { it.copy(hidePlayed = !hidePlayed) } } },
                    label = { Text("Hide played") },
                    leadingIcon = if (hidePlayed) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            // The list follows the show's order: oldest first when catching up.
            val shown = if (hidePlayed) episodes.filterNot { it.played } else episodes
            val ordered = if (s.playOrder == PlayOrder.OLDEST_FIRST) shown.asReversed() else shown
            items(ordered, key = { it.id }) { row ->
                EpisodeCard(
                    row = row,
                    playing = row.id == playingId,
                    showArt = false,
                    onPlay = { connection.play(row.id) },
                    actions = { actionsFor(row) },
                )
            }
        }
    }
    if (settings) ShowSettingsSheet(container, s, host) { settings = false }
    confirmMark?.let { played ->
        val marked = episodes.count { it.played != played && it.id != playingId }
        AlertDialog(
            onDismissRequest = { confirmMark = null },
            title = { Text(if (played) "Mark all as played?" else "Mark all as not played?") },
            text = {
                Text(
                    if (played) {
                        "The app marks ${count(marked, "episode")} as played. It takes them out of Up next and does " +
                            "not download them."
                    } else {
                        "The app marks ${count(marked, "episode")} as not played. Each one starts again from the start."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmMark = null
                    scope.launch { container.markShowPlayed(showId, played, except = playingId) }
                }) { Text("Mark") }
            },
            dismissButton = { TextButton(onClick = { confirmMark = null }) { Text("Cancel") } },
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Unsubscribe from ${s.title}?") },
            text = { Text("The app removes its episodes from the queue and deletes its downloads.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    scope.launch {
                        container.unsubscribe(showId)
                        onBack()
                    }
                }) { Text("Unsubscribe") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}
