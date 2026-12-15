package com.biskyt.mypodplayer.ui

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

/** Podcasts shows each podcast's downloads on its poster, and its page can list only them (the owner, 2026-12-15). */
@RunWith(RobolectricTestRunner::class)
class DownloadedFilterUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun has(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun episode(show: Long, n: Int, download: DownloadState) = EpisodeEntity(
        showId = show,
        guid = "$n",
        title = "Episode $n",
        audioUrl = "https://a.example/$n.mp3",
        publishedAt = n * 1000L,
        download = download,
        downloadedBytes = if (download == DownloadState.DONE) 1 else 0,
    )

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun postersCountDownloadsAndThePageFiltersThem() {
        runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B show"))
            db.episodes().insertAll(
                listOf(
                    episode(show, 1, DownloadState.DONE),
                    episode(show, 2, DownloadState.NONE),
                    episode(show, 3, DownloadState.DONE),
                ),
            )
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { has("Podcasts") }
        compose.onAllNodes(hasText("Podcasts"))[0].performClick()
        compose.waitUntil(5_000) { has("B show") }
        // Only the podcast with downloads has the mark.
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasContentDescription("2 episodes downloaded")).fetchSemanticsNodes().size == 1
        }
        compose.onAllNodes(hasText("A show"))[0].performClick()
        compose.waitUntil(5_000) { has("2 downloaded") && has("Episode 2") }
        compose.onAllNodes(hasText("Downloaded (2)"))[0].performClick()
        compose.waitUntil(5_000) { !has("Episode 2") }
        check(has("Episode 1") && has("Episode 3"))
        compose.onAllNodes(hasText("All"))[0].performClick()
        compose.waitUntil(5_000) { has("Episode 2") }
    }
}
