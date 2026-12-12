package com.biskyt.mypodplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.player.PlaybackEvents
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.PodTheme
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    QUEUE("Up next", Icons.AutoMirrored.Rounded.QueueMusic),
    LIBRARY("Shows", Icons.Rounded.GridView),
    DISCOVER("Discover", Icons.Rounded.Explore),
    DOWNLOADS("Downloads", Icons.Rounded.Download),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

/**
 * The app's frame. A phone (or the Fold's cover screen) has tabs at the bottom and a mini player over them. A wide
 * screen (the open Fold) has a rail at the side, and from 840 dp the full player stays beside the lists.
 */
@Composable
fun AppRoot(container: AppContainer, connection: PlayerConnection) = PodTheme {
    var tab by rememberSaveable { mutableStateOf(Tab.QUEUE) }
    var showId by rememberSaveable { mutableStateOf<Long?>(null) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp().value.toInt() }
    val wide = width >= 600
    val playerBeside = width >= 840
    val playingId by connection.playingId.collectAsState()

    val message: (String) -> Unit = { text -> scope.launch { snackbar.showSnackbar(text) } }
    LaunchedEffect(Unit) {
        PlaybackEvents.skipped.collect { skip ->
            val result = snackbar.showSnackbar(
                "Skipped ${kindName(skip.segment.kind).lowercase()} (${clock(skip.segment.lengthMs)})",
                actionLabel = "Go back",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) connection.seekTo(skip.segment.startMs)
        }
    }
    BackHandler(enabled = playerOpen || showId != null || tab != Tab.QUEUE) {
        when {
            playerOpen -> playerOpen = false
            showId != null -> showId = null
            else -> tab = Tab.QUEUE
        }
    }
    val actions = rememberEpisodeActions(container, connection, message) { showId = it }

    CompositionLocalProvider(LocalMessage provides message) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!wide) {
                    Column {
                        if (!playerOpen) MiniPlayer(container, connection) { playerOpen = true }
                        TabBar(tab, showId == null) {
                            tab = it
                            showId = null
                            playerOpen = false
                        }
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).windowInsetsPadding(if (wide) WindowInsets.safeDrawing else WindowInsets(0))) {
                if (wide) {
                    TabRail(tab, showId == null) {
                        tab = it
                        showId = null
                    }
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) {
                        val id = showId
                        if (id != null) {
                            ShowScreen(container, connection, id, actions) { showId = null }
                        } else {
                            when (tab) {
                                Tab.QUEUE -> QueueScreen(container, connection, actions)
                                Tab.LIBRARY -> LibraryScreen(container, onShow = { showId = it }, onAdd = { tab = Tab.DISCOVER })
                                Tab.DISCOVER -> DiscoverScreen(container)
                                Tab.DOWNLOADS -> DownloadsScreen(container, connection, actions)
                                Tab.SETTINGS -> SettingsScreen(container)
                            }
                        }
                    }
                    if (wide && !playerBeside && !playerOpen) MiniPlayer(container, connection) { playerOpen = true }
                }
                if (playerBeside && playingId != null) {
                    VerticalDivider()
                    Box(Modifier.width((width * 0.4f).dp.coerceAtMost(480.dp)).fillMaxHeight()) {
                        PlayerScreen(container, connection, onClose = null)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = playerOpen && !playerBeside,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    PlayerScreen(container, connection) { playerOpen = false }
                }
            }
        }
    }
}

@Composable
private fun TabBar(tab: Tab, onTab: Boolean, select: (Tab) -> Unit) {
    NavigationBar {
        Tab.entries.forEach { t ->
            NavigationBarItem(selected = onTab && tab == t, onClick = {
                select(t)
            }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
        }
    }
}

@Composable
private fun TabRail(tab: Tab, onTab: Boolean, select: (Tab) -> Unit) {
    NavigationRail {
        Tab.entries.forEach { t ->
            NavigationRailItem(selected = onTab && tab == t, onClick = {
                select(t)
            }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
        }
    }
}

/** The menu of an episode, the same on every list. */
@Composable
private fun rememberEpisodeActions(
    container: AppContainer,
    connection: PlayerConnection,
    message: (String) -> Unit,
    openShow: (Long) -> Unit,
): (EpisodeRow) -> List<EpisodeAction> {
    val scope = rememberCoroutineScope()
    return remember(container, connection) {
        { row ->
            /** An action that needs the whole episode, read when it runs. */
            fun withEpisode(label: String, block: suspend (EpisodeEntity) -> Unit) = EpisodeAction(label) {
                scope.launch { container.db.episodes().get(row.id)?.let { block(it) } }
            }
            buildList {
                add(withEpisode("Play next") { container.queue.playNext(it) })
                add(withEpisode("Add in turn") { container.queue.addByRule(it) })
                add(withEpisode("Add to the end") { container.queue.playLast(it) })
                add(EpisodeAction("Remove from the queue") { scope.launch { container.queue.remove(row.id) } })
                if (row.download == DownloadState.NONE || row.download == DownloadState.FAILED) {
                    add(withEpisode("Download") { container.download(listOf(it)) })
                } else {
                    add(EpisodeAction("Delete the download") { scope.launch { container.deleteDownload(row.id) } })
                }
                if (row.download == DownloadState.DONE) {
                    add(
                        EpisodeAction("Find parts to skip now") {
                            scope.launch {
                                container.analyse(row.id)
                                message("The check starts when the phone's conditions allow it")
                            }
                        }
                    )
                }
                add(
                    EpisodeAction(if (row.played) "Mark as not played" else "Mark as played") {
                        scope.launch { container.markPlayed(row.id, !row.played) }
                    }
                )
                add(EpisodeAction("Go to the show") { openShow(row.showId) })
            }
        }
    }
}
