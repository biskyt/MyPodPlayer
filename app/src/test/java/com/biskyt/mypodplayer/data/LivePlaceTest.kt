package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.backup.AppBackup
import com.biskyt.mypodplayer.player.PlaceKeeper
import com.biskyt.mypodplayer.player.PlaybackService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The player's place and the progress of downloads and scans are not saved in the episode table each second (the
 * owner, 2026-12-23): each such save made every open list read again.
 */
@RunWith(RobolectricTestRunner::class)
class LivePlaceTest {
    private val app get() = ApplicationProvider.getApplicationContext<PodApp>()
    private val db get() = app.container.db

    private suspend fun episode(): Long {
        val show = db.shows().insert(ShowEntity(feedUrl = "https://p.example/rss", title = "P"))
        return db.episodes().insertAll(
            listOf(EpisodeEntity(showId = show, guid = "1", title = "E", audioUrl = "https://p.example/1.mp3"))
        ).single()
    }

    @Test
    fun thePlaceIsSavedWithTheEpisodeOnlyAtAPause() = runBlocking {
        val id = episode()
        val live = LiveProgress()
        val places = PlaceKeeper(db, live)
        // While it plays: the episode's own row does not change, so no list reads again.
        places.keep(id, 20_000, at = 1_000)
        assertEquals(0L, db.episodes().get(id)!!.positionMs)
        assertEquals(SavedPlace(id, 20_000, 1_000), db.place().get())
        assertEquals(20_000L, live.of(id).first()?.placeMs)
        // A pause.
        places.save(id, 25_000, at = 2_000)
        assertEquals(25_000L, db.episodes().get(id)!!.positionMs)
        assertEquals(null, db.place().get())
        assertEquals(null, live.of(id).first())
    }

    /** A database in a file, as the app's own: it stays when it is closed, as at the end of the app's process. */
    private fun file() = PodDatabase.open(app, name = "place-test.db")

    private fun <T> PodDatabase.useIt(block: suspend (PodDatabase) -> T): T = try {
        runBlocking { block(this@useIt) }
    } finally {
        close()
    }

    @Test
    fun aPlaceKeptWhileItPlayedBecomesTheEpisodesPlaceAfterARestart() {
        app.deleteDatabase("place-test.db")
        val (first, second) = file().useIt { db ->
            val show = db.shows().insert(ShowEntity(feedUrl = "https://p.example/rss", title = "P"))
            val ids = db.episodes().insertAll(
                (1..2).map { EpisodeEntity(showId = show, guid = "$it", title = "E$it", audioUrl = "https://p.example/$it.mp3") },
            )
            db.episodes().setPosition(ids[0], 60_000, 1_000)
            // The process ended while the first episode played: the pause that saves the place never came.
            db.place().put(SavedPlace(ids[0], 95_000, 2_000))
            // A kept place of the second one, which was marked as not played after it: the mark wins.
            db.place().put(SavedPlace(ids[1], 30_000, 2_000))
            db.episodes().setPlayedAll(listOf(ids[1]), false, 3_000)
            // The first one is a played episode that the user played again: it keeps its place too.
            db.episodes().setPlayedAll(listOf(ids[0]), true, 500)
            ids[0] to ids[1]
        }
        file().useIt { db ->
            assertEquals(95_000L, db.episodes().get(first)!!.positionMs)
            assertEquals(2_000L, db.episodes().get(first)!!.playedAt)
            assertEquals(0L, db.episodes().get(second)!!.positionMs)
            assertEquals(null, db.place().get())
        }
    }

    @Test
    fun aPlayCommandAndABackupGetTheLatestPlace() = runBlocking {
        val c = app.container
        val id = episode()
        c.places.save(id, 600_000, at = 1_000)
        // It plays on for half an hour with no pause: only the kept place moves.
        c.places.keep(id, 2_400_000, at = 2_000)
        assertEquals(600_000L, db.episodes().get(id)!!.positionMs)
        // Play on the episode's own card: it must not go back to the last pause.
        assertEquals(2_400_000L, PlaybackService.itemFor(c, id)!!.startPositionMs)
        c.places.keep(id, 2_405_000, at = 3_000)
        val backup = AppBackup.make(c)
        assertEquals(2_405_000L, backup.shows.single().episodes.single().positionMs)
        // The card still shows the place as it is now.
        assertEquals(2_405_000L, c.live.of(id).first()?.placeMs)
    }

    @Test
    fun aRowShowsWhatIsKnownNow() = runBlocking {
        val id = episode()
        db.episodes().setDownload(id, DownloadState.RUNNING, 100, null)
        val saved = db.episodes().observeRow(id).first()!!
        val live = LiveProgress()
        assertEquals(null, live.of(id).first())
        live.download(id, 700)
        live.place(id, 42_000)
        live.scan(id, LiveProgress.Scan("Compare", 0.5f))
        val row = saved.with(live.of(id).first())
        assertEquals(700L, row.downloadedBytes)
        assertEquals(42_000L, row.positionMs)
        // No scan runs, so the scan's step does not show.
        assertEquals(saved.analysisNote, row.analysisNote)
        // A download that is done shows its saved size, not a late report.
        assertEquals(100L, saved.copy(download = DownloadState.DONE).with(live.of(id).first()).downloadedBytes)
        live.download(id, null)
        live.place(id, null)
        live.scan(id, null)
        assertEquals(null, live.of(id).first())
        assertEquals(saved, saved.with(null))
    }
}
