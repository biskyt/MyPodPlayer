package com.biskyt.mypodplayer.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(container: AppContainer, connection: PlayerConnection, actionsFor: (EpisodeRow) -> List<EpisodeAction>) {
    val rows by remember { container.db.episodes().observeDownloads() }.collectAsState(initial = emptyList())
    val playingId by connection.playingId.collectAsState()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = {
            Column {
                Text("Downloads")
                val done = rows.filter { it.download == DownloadState.DONE }
                Text(
                    "${done.size} on the phone · ${Formatter.formatShortFileSize(context, done.sumOf { it.downloadedBytes })}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        })
        if (rows.isEmpty()) {
            Text("No downloads", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(rows, key = { it.id }) { row ->
                EpisodeCard(row, onPlay = { connection.play(row.id) }, actions = { actionsFor(row) }, playing = row.id == playingId)
            }
        }
    }
}
