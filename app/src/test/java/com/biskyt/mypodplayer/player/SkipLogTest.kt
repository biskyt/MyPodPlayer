package com.biskyt.mypodplayer.player

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.core.ads.SkipReport.Kind
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.work.episodesDir
import com.biskyt.mypodplayer.work.transcriptFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkipLogTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val c get() = app.container
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val advert = Segment(60_000, 120_000, SegmentKind.AD, SegmentSource.COMPARE)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun recordsSkipsAndMovesInOrderWithTheirWords() = runBlocking {
        val showId = c.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A show"))
        val episode = EpisodeEntity(
            id = c.db.episodes().insertAll(
                listOf(EpisodeEntity(showId = showId, guid = "1", title = "One", audioUrl = "https://a.example/1.mp3"))
            ).single(),
            showId = showId,
            guid = "1",
            title = "One",
            audioUrl = "https://a.example/1.mp3",
            durationMs = 3_600_000,
            segments = listOf(advert),
        )
        episodesDir(app).mkdirs()
        transcriptFile(
            app,
            episode.id
        ).writeText(Transcript.toVtt(listOf(Cue(55_000, 65_000, "brought to you by"), Cue(400_000, 410_000, "a missed advert"))))
        val show = c.db.shows().get(showId)
        val recorder = SkipRecorder(c, scope, { episode }, { show })

        recorder.skipped(advert, 60_500)
        recorder.skipped(Segment(140_000, 170_000, SegmentKind.AD, SegmentSource.COMPARE), 140_200)
        // "Go back" on the first skip's message, after a second skip.
        recorder.moved(Kind.SEEK, 170_000, 60_000)
        recorder.moved(Kind.SKIP_FORWARD, 370_000, 400_000)
        recorder.moved(Kind.SKIP_FORWARD, 400_500, 430_500)
        recorder.flush()

        val log = waitFor { c.skipLog.read().takeIf { it.split("=== ").size == 5 } }
        val heads = log.lines().filter { it.startsWith("=== ") }.map { it.substringAfter(" · ") }
        assertEquals(
            listOf(
                "The player skipped: 1:00 → 2:00 (+59 s)",
                "The player skipped: 2:20 → 2:50 (+29 s)",
                "Go back after a skip: 2:50 → 1:00 (−110 s)",
                "Skip forward button ×2: 6:10 → 7:10 (+60 s)"
            ),
            heads,
        )
        assertTrue(log, "Episode ${episode.id}: A show · One" in log && "brought to you by" in log && "a missed advert" in log)

        c.scanLog.add("scan lines")
        val shared = logsFile(app, listOf("Skip log" to c.skipLog, "Scan log" to c.scanLog)).readText()
        assertTrue(shared, "Skip forward button" in shared && "scan lines" in shared)
    }

    private fun <T> waitFor(read: () -> T?): T {
        repeat(200) {
            read()?.let { return it }
            Thread.sleep(25)
        }
        error("Timed out")
    }
}
