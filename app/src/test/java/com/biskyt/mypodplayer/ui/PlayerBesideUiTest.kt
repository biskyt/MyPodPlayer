package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.LastPlayed
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On the open Fold held upright, the full player is beside Up next, so the mini player does not show too. */
@RunWith(RobolectricTestRunner::class)
class PlayerBesideUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    @Config(qualifiers = "w794dp-h860dp-xhdpi")
    fun noMiniPlayerBesideTheFullPlayer() {
        runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            val id = db.episodes().insertAll(
                listOf(
                    EpisodeEntity(
                        showId = show,
                        guid = "1",
                        title = "The playing one",
                        audioUrl = "https://a.example/1.mp3",
                        durationMs = 600_000,
                        download = DownloadState.DONE,
                        downloadedBytes = 1,
                    ),
                )
            ).single()
            app.container.queue.replaceAll(listOf(id))
            LastPlayed.set(app, id)
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Playing from Up next")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithTag(MINI_PLAYER).assertDoesNotExist()
    }
}
