package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The episode page's top bar opens the episode's podcast in one tap (the owner, 2026-12-14). */
@RunWith(RobolectricTestRunner::class)
class EpisodeToPodcastUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun has(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun openEpisode() {
        runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            val ids = db.episodes().insertAll(
                listOf(
                    EpisodeEntity(
                        showId = show,
                        guid = "1",
                        title = "An episode",
                        audioUrl = "https://a.example/1.mp3",
                        download = DownloadState.DONE,
                        downloadedBytes = 1,
                    ),
                ),
            )
            app.container.queue.replaceAll(ids)
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { has("An episode") }
        compose.onAllNodes(hasText("An episode"))[0].performClick()
        compose.waitUntil(5_000) { has("Play next") }
    }

    /** The podcast's page, with its own round actions. */
    private fun waitForThePodcast() = compose.waitUntil(5_000) { has("All played") }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun topBarOpensThePodcast() {
        openEpisode()
        // The top bar's button and the art both have this name: the button comes first.
        compose.onAllNodes(hasContentDescription(OPEN_PODCAST))[0].performClick()
        waitForThePodcast()
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun artOpensThePodcast() {
        openEpisode()
        compose.onAllNodes(hasContentDescription(OPEN_PODCAST)).assertCountEquals(2)
        compose.onAllNodes(hasContentDescription(OPEN_PODCAST))[1].performClick()
        waitForThePodcast()
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun namedLinkOpensThePodcast() {
        openEpisode()
        // The header's link: the podcast's name with a click action (the top bar's title has none).
        compose.onAllNodes(hasText("A show") and hasClickAction())[0].performClick()
        waitForThePodcast()
    }
}
