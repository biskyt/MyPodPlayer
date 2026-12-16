package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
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

/** A started episode's card in Up next shows its found parts on its progress line, as Now playing does (the owner, 2026-12-16). */
@RunWith(RobolectricTestRunner::class)
class PartsProgressUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun aStartedEpisodesCardShowsItsFoundParts() {
        runBlocking {
            val db = app.container.db
            val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
            val id = db.episodes().insertAll(
                listOf(
                    EpisodeEntity(
                        showId = show,
                        guid = "1",
                        title = "An episode",
                        audioUrl = "https://a.example/1.mp3",
                        durationMs = 3_600_000,
                        positionMs = 1_800_000,
                        download = DownloadState.DONE,
                        downloadedBytes = 1,
                        segments = listOf(
                            Segment(0, 60_000, SegmentKind.AD, SegmentSource.COMPARE),
                            Segment(2_400_000, 2_520_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT),
                        ),
                    ),
                ),
            )
            app.container.queue.replaceAll(id)
        }
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("An episode")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(PARTS_PROGRESS), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
