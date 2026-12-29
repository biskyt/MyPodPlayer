package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The reads that the lists repeat use an index (database version 11). Each write to a table makes every open list
 * read again. Without an index, each such read went through every episode's row.
 */
@RunWith(RobolectricTestRunner::class)
class IndexTest {
    private val db get() = ApplicationProvider.getApplicationContext<PodApp>().container.db

    /** The steps of SQLite's plan for [sql]. */
    private fun plan(sql: String): List<String> = db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { c ->
        generateSequence { if (c.moveToNext()) c.getString(c.getColumnIndexOrThrow("detail")) else null }.toList()
    }

    private fun assertNoScanOfEveryEpisode(sql: String) {
        val steps = plan(sql)
        assertFalse("$sql reads every episode: $steps", steps.any { EVERY_EPISODE.containsMatchIn(it) })
        assertTrue("$sql uses no index: $steps", steps.any { "INDEX" in it })
    }

    @Test
    fun theReadsOfTheDownloadsUseTheirIndex() {
        // Each poster's count on Podcasts, and the stored bytes on Up next.
        assertNoScanOfEveryEpisode(Reads.DOWNLOADED_COUNTS)
        assertNoScanOfEveryEpisode(Reads.STORED_BYTES)
        // Android Auto's Downloaded tab.
        assertNoScanOfEveryEpisode(Reads.SHOWS_WITH_DOWNLOADS)
        // When the app opens: the downloads outside Up next, and the files to keep.
        assertNoScanOfEveryEpisode(Reads.DOWNLOADS_NOT_QUEUED)
        assertNoScanOfEveryEpisode(Reads.SHOWS_TO_QUEUE)
        assertNoScanOfEveryEpisode(Reads.WITH_FILES)
        assertNoScanOfEveryEpisode(Reads.UNSCANNED)
    }

    @Test
    fun theReadsOfTheScansUseTheirIndex() {
        assertNoScanOfEveryEpisode(Reads.NEXT_SCAN)
        assertNoScanOfEveryEpisode(Reads.SCANNING)
        assertNoScanOfEveryEpisode(Reads.UNFINISHED)
    }

    @Test
    fun aPodcastsPageComesInItsOrderFromTheIndex() {
        val sql = Reads.SHOW_ROWS.replace(":showId", "1")
        assertNoScanOfEveryEpisode(sql)
        // No sort after the read: the index gives the show's episodes by date.
        val steps = plan(sql)
        assertFalse(steps.toString(), steps.any { "ORDER BY" in it })
    }

    private companion object {
        /** A plan's step that goes through the whole episode table ("SCAN TABLE episode" in older SQLite). */
        val EVERY_EPISODE = Regex("^SCAN (TABLE )?(episode|e)( |$)")
    }
}
