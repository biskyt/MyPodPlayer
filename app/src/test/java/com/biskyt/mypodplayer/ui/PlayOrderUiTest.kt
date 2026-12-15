package com.biskyt.mypodplayer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import com.biskyt.mypodplayer.ui.theme.PodTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Podcast Settings › Order: three buttons of the same width, and Hybrid notes where its new releases start (the owner, 2026-12-15). */
@RunWith(RobolectricTestRunner::class)
class PlayOrderUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    @Config(qualifiers = "w377dp-h800dp", fontScale = 2.0f)
    fun theThreeOrdersHaveTheSameWidthAndHybridIsSaved() {
        val db = app.container.db
        val (show, newest) = runBlocking {
            val id = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            db.episodes().insertAll(
                (1..3).map {
                    EpisodeEntity(
                        showId = id,
                        guid = "$it",
                        title = "E$it",
                        audioUrl = "https://a.example/$it.mp3",
                        publishedAt =
                        it * 1000L
                    )
                },
            )
            id to 3000L
        }
        compose.setContent { PodTheme { ShowSettingsSheet(app.container, runBlocking { db.shows().get(show)!! }, null) {} } }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Hybrid")).fetchSemanticsNodes().isNotEmpty() }
        val widths = listOf("Newest first", "Oldest first", "Hybrid").map {
            compose.onAllNodesWithText(it)[0].getBoundsInRoot().let { b -> b.right - b.left }
        }
        assertEquals(1, widths.distinct().size)
        // The sheet still slides in: a tap by its click action, not by touch.
        compose.onAllNodesWithText("Hybrid")[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { runBlocking { db.shows().get(show)!!.playOrder } == PlayOrder.HYBRID }
        assertEquals(newest, runBlocking { db.shows().get(show)!!.newSince })
    }
}
