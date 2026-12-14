package com.biskyt.mypodplayer.ui

import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ManageSearch
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection
import kotlinx.coroutines.launch

/** The download states that the Downloading filter shows: waiting, running, or failed. */
private val DOWNLOADING_STATES = setOf(DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.FAILED)

/** What the queue shows: every episode, or only those that download or wait for a scan. */
enum class QueueFilter(val label: String, val keep: (EpisodeRow) -> Boolean) {
    ALL("All", { true }),
    DOWNLOADING("Downloading", { it.download in DOWNLOADING_STATES }),
    SCANNING("Scanning", { it.download == DownloadState.DONE && it.analysis in setOf(AnalysisState.WAITING, AnalysisState.RUNNING) }),
}

/**
 * "Up next": the queue, the app's one list. Each episode shows its state (download, scan). Filters show only the
 * episodes that download or wait for a scan. Drag the handle to move an episode, swipe it away to remove it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(container: AppContainer, connection: PlayerConnection, actionsFor: (EpisodeRow) -> List<EpisodeAction>) {
    val rows by container.queue.rows.collectAsState(initial = emptyList())
    val checking by container.isChecking.collectAsState()
    val playingId by connection.playingId.collectAsState()
    val stored by remember { container.db.episodes().observeStoredBytes() }.collectAsState(initial = 0L)
    val scope = rememberCoroutineScope()
    val message = LocalMessage.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var filter by rememberSaveable { mutableStateOf(QueueFilter.ALL) }
    var rebuild by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        LargeTopAppBar(
            colors = clearBarColors(),
            title = {
                Column {
                    Text("Up next")
                    if (rows.isNotEmpty()) {
                        val total = rows.sumOf { (it.durationMs ?: 0) - it.positionMs }
                        val episodes = count(rows.size, "episode")
                        val size = Formatter.formatShortFileSize(context, stored)
                        Text(
                            "$episodes · ${length(total)} · $size on the phone",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            actions = {
                // Scan all is an action, not a filter: it sits in the top bar (the owner, 2026-12-12).
                IconButton(onClick = {
                    scope.launch {
                        val n = container.scanAllDownloads()
                        message(
                            if (n == 0) {
                                "No download waits for a scan"
                            } else {
                                "${count(
                                    n,
                                    "download"
                                )} to scan. Scans run one at a time when the phone is ready, for example when it charges"
                            },
                        )
                    }
                }) { Icon(Icons.AutoMirrored.Rounded.ManageSearch, "Scan all downloads") }
                IconButton(onClick = { rebuild = true }) { Icon(Icons.Rounded.Shuffle, "Rebuild Up next") }
                if (checking) {
                    CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = {
                        container.jobs.checkNow()
                        message("The app checks for new episodes")
                    }) { Icon(Icons.Rounded.Refresh, "Check for new episodes") }
                }
            },
            scrollBehavior = scroll,
        )
        if (rows.isNotEmpty()) {
            val scanning = rows.count(QueueFilter.SCANNING.keep)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QueueFilter.entries.forEach { f ->
                    val n = if (f == QueueFilter.ALL) null else rows.count(f.keep)
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(if (n == null) f.label else "${f.label} ($n)") },
                    )
                }
                if (scanning > 0) {
                    AssistChip(
                        onClick = {
                            scope.launch {
                                container.stopAllScans()
                                message("Scans stopped. To scan one episode, choose Scan for adverts now in its menu")
                            }
                        },
                        label = { Text("Stop scans") },
                    )
                }
            }
        }
        val shown = remember(rows, filter) { rows.filter(filter.keep) }
        if (rows.isEmpty()) {
            Empty()
        } else if (shown.isEmpty()) {
            Text(
                "No episodes here",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ReorderableQueue(
                shown,
                playingId,
                connection,
                actionsFor,
                onMove = { id, before -> scope.launch { container.queue.moveBefore(id, before) } },
                onRemove = { id -> scope.launch { container.removeFromQueue(id) } },
                canMove = filter == QueueFilter.ALL,
            )
        }
    }
    if (rebuild) {
        AlertDialog(
            onDismissRequest = { rebuild = false },
            title = { Text("Rebuild Up next?") },
            text = {
                Text(
                    "The app puts Up next in order by the podcasts' priorities again, with each podcast's episodes in " +
                        "its own order. Episodes that you moved lose their places. The episode that plays now stays at the top."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    rebuild = false
                    scope.launch {
                        container.queue.rebuild()
                        message("Up next is in priority order again")
                    }
                }) { Text("Rebuild") }
            },
            dismissButton = { TextButton(onClick = { rebuild = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Empty() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Nothing in the queue", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp))
        Text(
            "New episodes go here in rotation. Each podcast plays once before any podcast plays again.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReorderableQueue(
    rows: List<EpisodeRow>,
    playingId: Long?,
    connection: PlayerConnection,
    actionsFor: (EpisodeRow) -> List<EpisodeAction>,
    onMove: (Long, Long?) -> Unit,
    onRemove: (Long) -> Unit,
    /** False in a filtered view: a drop place there is not a place in the whole queue. */
    canMove: Boolean = true,
) {
    val list = rememberLazyListState()
    // While a drag runs, the list shows this order. The database gets the move when the drag ends.
    var order by remember { mutableStateOf(rows) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var dragStart by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    val latestRows by rememberUpdatedState(rows)
    LaunchedEffect(rows) { if (dragging == null) order = rows }
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize()) {
        items(order, key = { it.id }) { row ->
            val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = {
                if (it != SwipeToDismissBoxValue.Settled) onRemove(row.id)
                it != SwipeToDismissBoxValue.Settled
            })
            val lifted = dragging == row.id
            val scale by animateFloatAsState(if (lifted) 1.03f else 1f, label = "lift")
            Box(
                Modifier
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (lifted) offset else 0f
                        scaleX = scale
                        scaleY = scale
                    }
                    .then(if (dragging == null) Modifier.animateItem() else Modifier),
            ) {
                SwipeToDismissBox(state = dismiss, backgroundContent = {}) {
                    EpisodeCard(
                        row = row,
                        playing = row.id == playingId,
                        onPlay = { connection.play(row.id) },
                        actions = { actionsFor(row) },
                        leading = {
                            if (canMove) {
                                Icon(
                                    Icons.Rounded.DragHandle,
                                    "Move",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .pointerInput(row.id) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    dragging = row.id
                                                    dragStart = order.indexOfFirst { it.id == row.id }
                                                    offset = 0f
                                                },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    offset += amount.y
                                                    val at = order.indexOfFirst { it.id == row.id }
                                                    val info = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.id }
                                                        ?: return@detectDragGesturesAfterLongPress
                                                    val target = when {
                                                        offset > info.size / 2f && at < order.lastIndex -> at + 1
                                                        offset < -info.size / 2f && at > 0 -> at - 1
                                                        else -> at
                                                    }
                                                    if (target != at) {
                                                        val neighbour = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
                                                        offset -= (if (target > at) 1 else -1) * (neighbour?.size ?: info.size)
                                                        order = order.toMutableList().apply { add(target, removeAt(at)) }
                                                    }
                                                },
                                                onDragEnd = {
                                                    val end = order.indexOfFirst { it.id == row.id }
                                                    if (dragStart >= 0 && end != dragStart) onMove(row.id, order.getOrNull(end + 1)?.id)
                                                    dragging = null
                                                    offset = 0f
                                                },
                                                onDragCancel = {
                                                    dragging = null
                                                    offset = 0f
                                                    order = latestRows
                                                },
                                            )
                                        },
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}
