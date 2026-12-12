package com.biskyt.mypodplayer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlayerConnection
import kotlinx.coroutines.launch

/** "Up next": the queue. Drag the handle to move an episode, swipe it away to remove it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(container: AppContainer, connection: PlayerConnection, actionsFor: (EpisodeRow) -> List<EpisodeAction>) {
    val rows by container.queue.rows.collectAsState(initial = emptyList())
    val checking by container.isChecking.collectAsState()
    val playingId by connection.playingId.collectAsState()
    val scope = rememberCoroutineScope()
    val message = LocalMessage.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        LargeTopAppBar(
            title = {
                Column {
                    Text("Up next")
                    if (rows.isNotEmpty()) {
                        val total = rows.sumOf { (it.durationMs ?: 0) - it.positionMs }
                        Text(
                            "${count(rows.size, "episode")} · ${length(total)} · ${count(rows.map { it.showId }.distinct().size, "show")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            actions = {
                IconButton(onClick = {
                    scope.launch {
                        container.queue.tidy()
                        message("The queue is in rotation order again")
                    }
                }) { Icon(Icons.Rounded.Shuffle, "Sort into rotation") }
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
        if (rows.isEmpty()) {
            Empty()
        } else {
            ReorderableQueue(
                rows,
                playingId,
                connection,
                actionsFor,
                onMove = { id, before -> scope.launch { container.queue.moveBefore(id, before) } },
                onRemove = { id -> scope.launch { container.queue.remove(id) } },
            )
        }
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
                        },
                    )
                }
            }
        }
    }
}
