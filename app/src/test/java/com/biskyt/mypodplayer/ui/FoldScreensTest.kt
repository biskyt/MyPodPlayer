package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens at the Galaxy Z Fold 6's two sizes: the cover screen (folded) and the main screen (open, upright).
 * The pictures go to app/screenshots/ for a person to look at. They are not compared with saved copies.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldScreensTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun data() = runBlocking {
        val db = app.container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "Off Menu with Ed Gamble and James Acaster"))
        val other = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "No Such Thing As A Fish"))
        val day = 86_400_000L
        val now = 1_797_000_000_000L
        val ids = db.episodes().insertAll(
            listOf(
                EpisodeEntity(
                    showId = show, guid = "1", title = "Bill Bailey (Christmas Special)", audioUrl = "https://a.example/1.mp3",
                    publishedAt = now - day, durationMs = 4_740_000, download = DownloadState.DONE, analysis = AnalysisState.RUNNING,
                    analysisNote = "Compare", analysisProgress = 0.4f,
                ),
                EpisodeEntity(
                    showId = other, guid = "2", title = "No Such Thing As The Longest Episode Title In The Whole Wide World",
                    audioUrl = "https://b.example/2.mp3", publishedAt = now - 2 * day, durationMs = 3_100_000, positionMs = 900_000,
                    download = DownloadState.DONE, analysis = AnalysisState.DONE,
                    segments = listOf(
                        Segment(0, 150_000, SegmentKind.AD, SegmentSource.COMPARE),
                        Segment(3_000_000, 3_060_000, SegmentKind.OUTRO, SegmentSource.REPEATED)
                    ),
                ),
                EpisodeEntity(
                    showId = show, guid = "3", title = "Phil Ellis", audioUrl = "https://a.example/3.mp3", publishedAt = now - 3 * day,
                    durationMs = 3_900_000, sizeBytes = 60_000_000, downloadedBytes = 24_000_000, download = DownloadState.RUNNING,
                ),
            ),
        )
        app.container.queue.replaceAll(ids)
    }

    private fun shoot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w377dp-h860dp-xxhdpi")
    fun folded() {
        data()
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Phil Ellis")).fetchSemanticsNodes().isNotEmpty() }
        shoot("folded-up-next")
        compose.onNodeWithText("Downloading", substring = true).performClick()
        shoot("folded-up-next-downloading")
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithText("No Such Thing As The Longest", substring = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Play next")).fetchSemanticsNodes().isNotEmpty() }
        shoot("folded-episode")
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Back"))[0].performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Settings"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Advert scans")).fetchSemanticsNodes().isNotEmpty() }
        shoot("folded-settings")
        compose.onAllNodes(androidx.compose.ui.test.hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("No Such Thing As A Fish")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(androidx.compose.ui.test.hasText("No Such Thing As A Fish"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("All played")).fetchSemanticsNodes().isNotEmpty() }
        shoot("folded-podcast")
    }

    @Test
    @Config(qualifiers = "w900dp-h720dp-xhdpi")
    fun unfoldedSideways() {
        data()
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Phil Ellis")).fetchSemanticsNodes().isNotEmpty() }
        shoot("unfolded-sideways-up-next")
    }

    @Test
    @Config(qualifiers = "w794dp-h860dp-xhdpi")
    fun unfolded() {
        data()
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Phil Ellis")).fetchSemanticsNodes().isNotEmpty() }
        shoot("unfolded-up-next")
        compose.onAllNodes(androidx.compose.ui.test.hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("No Such Thing As A Fish")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodes(androidx.compose.ui.test.hasText("No Such Thing As A Fish"))[0].performClick()
        shoot("unfolded-shows")
    }
}
