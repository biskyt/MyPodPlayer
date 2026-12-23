package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.SyncDisabled
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.ui.theme.DIMMED_ALPHA

/** The subscribed shows, as a grid of their art. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(container: AppContainer, onShow: (Long) -> Unit, onAdd: () -> Unit) {
    val shows by remember { container.db.shows().observeSubscribed() }.collectAsStateWithLifecycle(initialValue = null)
    val downloaded by remember { container.db.episodes().observeDownloadedCounts() }.collectAsStateWithLifecycle(initialValue = emptyMap())
    Scaffold(
        containerColor = Color.Transparent,
        topBar = { TopAppBar(title = { Text("Your podcasts") }, colors = clearBarColors()) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Add podcasts") })
        },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { padding ->
        val list = shows ?: return@Scaffold
        if (list.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                Text("No podcasts yet", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Search for podcasts. Or import an OPML file from another podcast app in Settings.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            return@Scaffold
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(118.dp),
            contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(padding),
        ) {
            items(list, key = { it.id }) { show ->
                // A podcast with sync off is dimmed, with a mark, so that it is clear which podcasts sync.
                val off = !show.autoDownload
                Column(Modifier.clickable { onShow(show.id) }) {
                    Box {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            shadowElevation = if (off) 0.dp else 4.dp,
                            modifier = if (off) Modifier.alpha(DIMMED_ALPHA) else Modifier,
                        ) {
                            Art(show.imageUrl, 160.dp, Modifier.fillMaxWidth().aspectRatio(1f), corner = 16.dp)
                        }
                        val badge = when (show.priority) {
                            Priorities.ALWAYS_NEXT -> "Next"
                            Priorities.DEFAULT -> null
                            else -> "Priority ${show.priority}"
                        }
                        if (off) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                            ) {
                                Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.SyncDisabled, null, Modifier.size(14.dp))
                                    Text("Sync off", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                        downloaded[show.id]?.let { n ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).semantics(mergeDescendants = true) {
                                    contentDescription = count(n, "episode") + " downloaded"
                                },
                            ) {
                                Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.DownloadDone, null, Modifier.size(14.dp))
                                    Text("$n", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                        if (badge != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondary,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                            ) {
                                Text(
                                    badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        show.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (show.checkError != null) {
                        Text("Feed update failed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
