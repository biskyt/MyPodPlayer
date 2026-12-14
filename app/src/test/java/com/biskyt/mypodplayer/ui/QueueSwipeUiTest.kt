package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A swipe on an episode in Up next does nothing (the owner, 2026-12-14): Delete is only in the episode's menus. */
@RunWith(RobolectricTestRunner::class)
class QueueSwipeUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    fun swipeKeepsTheEpisode() {
        val ids = runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            val ids = db.episodes().insertAll(
                listOf("First", "Second").mapIndexed { i, title ->
                    EpisodeEntity(
                        showId = show,
                        guid = "$i",
                        title = title,
                        audioUrl = "https://a.example/$i.mp3",
                        download = DownloadState.DONE,
                        downloadedBytes = 1,
                    )
                },
            )
            app.container.queue.replaceAll(ids)
            ids
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Second")).fetchSemanticsNodes().isNotEmpty() }
        // Each swipe goes well past the card, as a swipe that takes an episode away would: no tap.
        compose.onNodeWithText("First").performTouchInput { swipeLeft(startX = right, endX = left - 300f) }
        compose.onNodeWithText("Second").performTouchInput { swipeRight(startX = left, endX = right + 300f) }
        compose.waitForIdle()
        assertEquals(ids, runBlocking { app.container.queue.ids() })
        compose.onNodeWithText("First").assertExists()
        compose.onNodeWithText("Second").assertExists()
    }
}
