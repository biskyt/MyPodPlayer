package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppRootUiTest {
    @get:Rule
    val compose = createUiComposeRule()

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
        compose.onNodeWithText("1 episode · 1 h 0 min", substring = true).assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTextExists("History Hour") }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextExists(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().isNotEmpty()
}

@RunWith(RobolectricTestRunner::class)
class EpisodePageUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun exists(text: String) =
        compose.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w400dp-h900dp")
    fun aTapOpensTheEpisodeAndHidePlayedHidesPlayedEpisodes() {
        runBlocking {
            val show = app.container.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "History Hour"))
            val ids = app.container.db.episodes().insertAll(
                listOf(
                    EpisodeEntity(
                        showId = show,
                        guid = "1",
                        title = "The Romans",
                        audioUrl = "a",
                        description = "<p>All about <b>Rome</b>.</p>",
                        publishedAt = 2
                    ),
                    EpisodeEntity(showId = show, guid = "2", title = "The Greeks", audioUrl = "b", played = true, publishedAt = 1),
                ),
            )
            app.container.queue.replaceAll(listOf(ids[0]))
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { exists("The Romans") }
        compose.onNodeWithText("The Romans").performClick()
        compose.waitUntil(5_000) { exists("All about Rome") }
        // The description is further down the page, under the actions.
        compose.onNodeWithText("About this episode").assertExists()

        // The podcast's page lists the played episode until "Hide played" is on.
        compose.onAllNodes(androidx.compose.ui.test.hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) { exists("History Hour") }
        compose.onNodeWithText("History Hour").performClick()
        compose.waitUntil(5_000) { exists("The Greeks") }
        compose.onNodeWithText("Hide played").performClick()
        compose.waitUntil(5_000) { !exists("The Greeks") }
        compose.waitUntil(5_000) { exists("Show played") }

        // The page's actions are as on an episode's page: round buttons, and the rest in More.
        compose.onNodeWithText("All played").performClick()
        compose.waitUntil(5_000) { exists("Mark all as played?") }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("More").performClick()
        compose.waitUntil(5_000) { exists("Unsubscribe") }
        compose.onNodeWithText("Mark all as not played").assertExists()
        compose.onNodeWithText("Unsubscribe").performClick()
        compose.waitUntil(5_000) { exists("Unsubscribe from History Hour?") }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w400dp-h900dp")
    fun aDownloadedEpisodesMenuOffersBothScans() {
        runBlocking {
            val show = app.container.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "History Hour"))
            val id = app.container.db.episodes().insertAll(
                listOf(EpisodeEntity(showId = show, guid = "1", title = "The Romans", audioUrl = "a", publishedAt = 2)),
            ).single()
            app.container.db.episodes().setDownloaded(id, 1, "/x/1.mp3")
            app.container.queue.replaceAll(listOf(id))
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { exists("The Romans") }
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("More"))[0].performClick()
        compose.waitUntil(5_000) { exists("Scan for ads: light") }
        compose.onNodeWithText("Scan for ads: full").assertExists()
    }
}
