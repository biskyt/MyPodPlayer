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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.data.IN_QUEUE
import com.biskyt.mypodplayer.player.PlaybackEvents
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.theme.PodTheme
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    QUEUE("Up next", Icons.AutoMirrored.Rounded.QueueMusic),
    LIBRARY("Podcasts", Icons.Rounded.GridView),
    DISCOVER("Discover", Icons.Rounded.Explore),
    SETTINGS("Settings", Icons.Rounded.Settings),
}

/**
 * The app's frame.
 * - A phone (the Fold's cover screen, about 377 dp) has tabs at the bottom and a mini player over them.
 * - From [RAIL_RATIO] (width for each unit of height), the tabs are a rail at the side.
 * - From [TWO_PANES_DP] (the open Fold, about 794 dp upright), the screen has two panes: Up next and Downloads with the
 *   player beside them, and Shows with the open show beside the grid.
 */
@Composable
fun AppRoot(container: AppContainer, connection: PlayerConnection) = PodTheme {
    val nav = rememberNav()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val size = LocalWindowInfo.current.containerSize
    val width = with(LocalDensity.current) { size.width.toDp().value.toInt() }
    // The tabs go to the side only when the window is wide for its height (the owner, 2026-12-12): the open Fold held
    // upright keeps them at the bottom.
    val wide = size.height > 0 && size.width >= size.height * RAIL_RATIO
    val twoPanes = width >= TWO_PANES_DP
    val playingId by connection.playingId.collectAsState()
    val playerBeside = playerBeside(twoPanes, nav.tab, nav.showId, playingId)
    // No mini player while the full player is open or beside the list (the open Fold held upright).
    val showMini = !nav.playerOpen && !playerBeside

    val message: (String) -> Unit = { text -> scope.launch { snackbar.showSnackbar(text) } }
    // Nothing in Up next streams (the owner, 2026-12-14): the player refuses an episode there that still downloads.
    LaunchedEffect(Unit) { PlaybackEvents.notDownloaded.collect { message(NOT_DOWNLOADED_YET) } }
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
    BackHandler(enabled = nav.canGoBack) { nav.back() }
    var about by remember { mutableStateOf<EpisodeRow?>(null) }
    val openShow: (Long) -> Unit = { nav.openShow(it, twoPanes) }
    val actions = rememberEpisodeActions(container, connection, message, about = { about = it }, openShow = openShow)

    val playing = rememberRow(container, playingId)
    // An open episode's page has its own show's colours; else the playing show's.
    val page = rememberRow(container, nav.episodeId)
    CompositionLocalProvider(LocalMessage provides message, LocalOpenEpisode provides { nav.episodeId = it }) {
        // The full player has its own: two blurs at once would cost twice the drawing. While it slides up, the ground
        // shows under it.
        Ambient(ambientArt(nav.playerOpen && !playerBeside, page, playing))
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!wide) {
                    Column {
                        if (showMini) MiniPlayer(container, connection) { nav.playerOpen = true }
                        TabBar(nav.tab, nav.showId == null, nav::select)
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).windowInsetsPadding(if (wide) WindowInsets.safeDrawing else WindowInsets(0))) {
                if (wide) {
                    TabRail(nav.tab, nav.showId == null, nav::select)
                }
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) {
                        val episode: (@Composable () -> Unit)? = nav.episodeId?.let { id ->
                            { EpisodeScreen(container, connection, id, actions, onShow = openShow) { nav.episodeId = null } }
                        }
                        // An open episode fills the content area; in two panes on Podcasts, it takes the open podcast's place.
                        if (episode != null && !(twoPanes && nav.tab == Tab.LIBRARY)) {
                            episode()
                        } else {
                            TabContent(container, connection, nav, twoPanes, actions, episode)
                        }
                    }
                    if (wide && showMini) MiniPlayer(container, connection) { nav.playerOpen = true }
                }
                if (playerBeside) {
                    VerticalDivider()
                    Box(Modifier.width((width * 0.42f).dp.coerceAtMost(520.dp)).fillMaxHeight()) {
                        PlayerScreen(container, connection, onClose = null)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = nav.playerOpen && !playerBeside,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            Box(Modifier.fillMaxSize()) {
                Ambient(playing?.art)
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                    PlayerScreen(container, connection) { nav.playerOpen = false }
                }
            }
        }
        RestoreOffer(container)
        RestoreProgress(container, message)
        about?.let { row -> AboutCheck(row) { about = null } }
    }
}

/** The art behind the screens: none under the full player, else an open episode's, else the playing one's. */
private fun ambientArt(playerCovers: Boolean, page: EpisodeRow?, playing: EpisodeRow?) = if (playerCovers) null else (page ?: playing)?.art

/** From this width for each unit of height, the tabs are a rail at the side. */
const val RAIL_RATIO = 1.1f

/** From this width (dp), the screen has two panes. The open Fold 6 is about 794 dp wide upright. */
const val TWO_PANES_DP = 700

/** The widest that a page of settings or text gets (dp), so that lines stay easy to read. */
const val READABLE_DP = 720

/** The tab's screen. In two panes, Shows has the open show beside the grid. */
@Composable
private fun TabContent(
    container: AppContainer,
    connection: PlayerConnection,
    nav: Nav,
    twoPanes: Boolean,
    actions: (EpisodeRow) -> List<EpisodeAction>,
    /** In two panes, an open episode takes the open podcast's place. */
    episode: @Composable (() -> Unit)?,
) {
    val tab = nav.tab
    val showId = nav.showId
    val onShow: (Long?) -> Unit = { nav.showId = it }
    val onTab: (Tab) -> Unit = { nav.tab = it }
    when {
        twoPanes && tab == Tab.LIBRARY -> Row {
            Box(Modifier.weight(0.42f)) {
                LibraryScreen(container, onShow = onShow, onAdd = { onTab(Tab.DISCOVER) })
            }
            VerticalDivider()
            Box(Modifier.weight(0.58f)) {
                if (episode != null) {
                    episode()
                } else if (showId != null) {
                    ShowScreen(container, connection, showId, actions) { onShow(null) }
                } else {
                    EmptyPane("Choose a podcast to see its episodes")
                }
            }
        }
        showId != null -> ShowScreen(container, connection, showId, actions) { onShow(null) }
        tab == Tab.QUEUE -> QueueScreen(container, connection, actions)
        tab == Tab.LIBRARY -> LibraryScreen(container, onShow = onShow, onAdd = { onTab(Tab.DISCOVER) })
        tab == Tab.DISCOVER -> DiscoverScreen(container)
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = READABLE_DP.dp)) { SettingsScreen(container) }
        }
    }
}

/** In two panes, Up next has the full player beside it, once something plays. */
private fun playerBeside(twoPanes: Boolean, tab: Tab, showId: Long?, playingId: Long?) =
    twoPanes && tab == Tab.QUEUE && showId == null && playingId != null

/** A message in an empty pane. */
@Composable
private fun EmptyPane(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What the last check of an episode did: each step's time, and why a step failed. */
@Composable
private fun AboutCheck(row: EpisodeRow, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("The last scan") },
        text = {
            Text(
                buildString {
                    append("${count(row.segments.size, "part")} to skip.\n\n")
                    append(row.analysisNote ?: "No notes.")
                },
            )
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
    )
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
    about: (EpisodeRow) -> Unit,
    openShow: (Long) -> Unit,
): (EpisodeRow) -> List<EpisodeAction> {
    val scope = rememberCoroutineScope()
    // The menu is made once: it reads the latest callbacks, which change when the screen turns.
    val currentOpenShow by rememberUpdatedState(openShow)
    val currentAbout by rememberUpdatedState(about)
    return remember(container, connection) {
        { row ->
            /** An action that needs the whole episode, read when it runs. */
            fun withEpisode(label: String, role: EpisodeAction.Role = EpisodeAction.Role.OTHER, block: suspend (EpisodeEntity) -> Unit) =
                EpisodeAction(label, role) {
                    scope.launch { container.db.episodes().get(row.id)?.let { block(it) } }
                }
            buildList {
                if (row.positionMs > 0 && !row.played) {
                    add(
                        EpisodeAction("Play from the start") { connection.playFromStart(row.id) }
                    )
                }
                add(withEpisode("Play next", EpisodeAction.Role.PLAY_NEXT) { container.queue.playNext(it) })
                add(withEpisode("Back to its turn") { container.queue.addByRule(it) })
                add(withEpisode("Move to the end") { container.queue.playLast(it) })
                // One Delete (the owner, 2026-12-13): every download is in Up next, so the delete takes it out too. The
                // episode that plays now stays in the list until it ends.
                val downloaded = row.download in IN_QUEUE
                if (row.id != connection.playingId.value) {
                    add(
                        EpisodeAction(
                            if (downloaded) "Delete" else "Remove from Up next",
                            if (downloaded) EpisodeAction.Role.DELETE else EpisodeAction.Role.OTHER,
                        ) {
                            scope.launch { container.removeFromQueue(row.id) }
                        },
                    )
                }
                row.failureReason?.let { why ->
                    add(EpisodeAction("Why the download failed") { message(why) })
                }
                if (row.download in listOf(DownloadState.NONE, DownloadState.FAILED, DownloadState.REMOVED)) {
                    add(EpisodeAction("Download", EpisodeAction.Role.DOWNLOAD) { scope.launch { container.download(listOf(row.id)) } })
                } else if (row.id == connection.playingId.value) {
                    // Delete above leaves out the episode that plays now: it can still delete its download.
                    add(
                        EpisodeAction("Delete the download", EpisodeAction.Role.DELETE) {
                            scope.launch { container.deleteDownload(row.id, byUser = true) }
                        }
                    )
                }
                if (row.download == DownloadState.DONE) {
                    // Both levels, whatever the podcast's scan level (the owner, 2026-12-14). The episode keeps the
                    // level for its skips. A light scan is the episode page's round "Scan for ads", and a full scan is in More.
                    listOf(
                        Triple("Scan for ads: light", AdSettings.Scan.LIGHT, EpisodeAction.Role.SCAN),
                        Triple("Scan for ads: full", AdSettings.Scan.FULL, EpisodeAction.Role.OTHER),
                    ).forEach { (label, level, role) ->
                        add(
                            EpisodeAction(label, role) {
                                scope.launch {
                                    container.analyse(row.id, level)
                                    message("The scan starts when the phone is ready, for example when it charges")
                                }
                            }
                        )
                    }
                }
                add(
                    EpisodeAction(if (row.played) "Mark as not played" else "Mark as played", EpisodeAction.Role.PLAYED) {
                        scope.launch { container.markPlayed(row.id, !row.played) }
                    }
                )
                // To start a podcast part-way through (the owner, 2026-12-13): the older episodes are not downloaded or
                // queued. The episode that plays now stays in Up next with its file until it ends, also when it is this one.
                add(
                    EpisodeAction("Mark this and older as played") {
                        scope.launch {
                            val marked = container.markShowPlayed(row.showId, true, row.publishedAt, connection.playingId.value)
                            val text = if (marked ==
                                0
                            ) {
                                "These episodes are already played"
                            } else {
                                "Marked ${count(marked, "episode")} as played"
                            }
                            message(text)
                        }
                    }
                )
                if (row.analysis == AnalysisState.DONE || row.analysis == AnalysisState.FAILED) {
                    add(EpisodeAction("About the last scan", EpisodeAction.Role.SCAN_INFO) { currentAbout(row) })
                }
                add(EpisodeAction("Go to the podcast", EpisodeAction.Role.SHOW) { currentOpenShow(row.showId) })
            }
        }
    }
}
