package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.work.episodesDir
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LeftoversTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val db get() = app.container.db

    private fun file(name: String, old: Boolean = true) = File(episodesDir(app).apply { mkdirs() }, name).apply {
        writeText("x")
        if (old) setLastModified(System.currentTimeMillis() - 60 * 60_000L)
    }

    @Test
    fun onlyTheFilesThatNothingUsesGo() = runBlocking {
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        fun episode(guid: String, download: DownloadState, analysis: AnalysisState = AnalysisState.NONE) = EpisodeEntity(
            showId = show,
            guid = guid,
            title = guid,
            audioUrl = "https://a.example/$guid.mp3",
            download = download,
            analysis = analysis
        )
        val ids = db.episodes().insertAll(
            listOf(
                episode("done", DownloadState.DONE),
                episode("queued", DownloadState.QUEUED),
                episode("scanning", DownloadState.DONE, AnalysisState.RUNNING),
                episode("removed", DownloadState.REMOVED),
            ),
        )
        val (done, queued, scanning) = ids
        val removed = ids[3]
        val kept = listOf(
            file("$done.mp3"),
            file("$done.vtt"),
            file("$queued.mp3.part"),
            file("$queued.mp3.size"),
            file("$scanning.mp3.compare"),
            // A new file can belong to work that started a moment ago.
            file("9999.mp3.part", old = false),
        )
        val gone = listOf(file("$done.mp3.compare"), file("$removed.mp3"), file("$removed.vtt"), file("9998.mp3"))

        app.container.removeLeftovers()

        assertEquals(kept.map { true }, kept.map { it.exists() })
        assertEquals(gone.map { false }, gone.map { it.exists() })
    }
}
