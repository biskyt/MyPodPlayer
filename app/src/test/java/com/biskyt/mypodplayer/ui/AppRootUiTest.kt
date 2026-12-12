package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.PlayerConnection
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppRootUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    fun showsTheQueueAndTheShows() {
        runBlocking {
            val show = app.container.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "History Hour"))
            val id = app.container.db.episodes().insertAll(
                listOf(
                    EpisodeEntity(
                        showId = show,
                        guid = "1",
                        title = "The Romans",
                        audioUrl = "https://a.example/1.mp3",
                        durationMs = 3_600_000
                    )
                ),
            ).single()
            app.container.queue.replaceAll(listOf(id))
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTextExists("The Romans") }
        compose.onNodeWithText("1 episode · 1 h 0 min · 1 show").assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextExists("History Hour") }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextExists(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
}
