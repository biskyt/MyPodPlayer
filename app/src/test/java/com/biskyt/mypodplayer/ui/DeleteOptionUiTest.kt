package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import org.robolectric.annotation.Config

/** One Delete in an episode's menu, also for a failed download in Up next, and no "Remove from Up next" (the owner, 2026-12-21). */
@RunWith(RobolectricTestRunner::class)
class DeleteOptionUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun has(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun aFailedDownloadInUpNextHasOneDelete() {
        runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            val id = db.episodes().insertAll(
                listOf(EpisodeEntity(showId = show, guid = "1", title = "A failed one", audioUrl = "https://a.example/1.mp3")),
            ).single()
            db.episodes().setDownloadFailed(id, "No answer", System.currentTimeMillis())
            app.container.queue.replaceAll(listOf(id))
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { has("A failed one") }
        compose.onAllNodes(hasContentDescription("More"))[0].performClick()
        compose.waitUntil(5_000) { has("Delete") }
        check(!has("Remove from Up next")) { "Remove from Up next is still offered" }
        check(!has("Delete the download")) { "Delete the download is still offered" }
    }
}
