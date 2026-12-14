package com.biskyt.mypodplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Where the user is: the tab, an open podcast, an open episode, and the full player. Kept when the screen turns. */
class Nav(tab: Tab = Tab.QUEUE, showId: Long? = null, episodeId: Long? = null, playerOpen: Boolean = false) {
    var tab by mutableStateOf(tab)
    var showId by mutableStateOf(showId)
    var episodeId by mutableStateOf(episodeId)
    var playerOpen by mutableStateOf(playerOpen)

    /** True when Back has somewhere to go in the app. */
    val canGoBack get() = playerOpen || episodeId != null || showId != null || tab != Tab.QUEUE

    /** Back closes the player, then the episode, then the podcast, then goes to Up next. */
    fun back() {
        when {
            playerOpen -> playerOpen = false
            episodeId != null -> episodeId = null
            showId != null -> showId = null
            else -> tab = Tab.QUEUE
        }
    }

    fun select(to: Tab) {
        tab = to
        showId = null
        episodeId = null
        playerOpen = false
    }

    /** Opens a podcast. In two panes, it opens beside the grid of podcasts. */
    fun openShow(id: Long, twoPanes: Boolean) {
        showId = id
        episodeId = null
        if (twoPanes) tab = Tab.LIBRARY
    }

    companion object {
        val saver = listSaver<Nav, Any?>(
            save = { listOf(it.tab.name, it.showId, it.episodeId, it.playerOpen) },
            restore = {
                Nav(Tab.entries.firstOrNull { tab -> tab.name == it[0] } ?: Tab.QUEUE, it[1] as Long?, it[2] as Long?, it[3] as Boolean)
            },
        )
    }
}

@Composable
fun rememberNav(): Nav = rememberSaveable(saver = Nav.saver) { Nav() }
