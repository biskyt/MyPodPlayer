package com.biskyt.mypodplayer.importer

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.testutil.DAY
import com.biskyt.mypodplayer.testutil.rss
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PodcastAddictTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val container get() = app.container
    private val server = MockWebServer()
    private val now = System.currentTimeMillis()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/fish" -> MockResponse().setBody(rss("Fish", 4, now - DAY))
                "/menu" -> MockResponse().setBody(rss("Menu", 3, now - DAY))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    /** A database with the columns that Podcast Addict's backup has (version 143), and only those the import reads. */
    private fun backupDb(): File {
        val file = File(app.cacheDir, "addict-test.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE podcasts (_id INTEGER PRIMARY KEY, name TEXT NOT NULL, custom_name TEXT, feed_url TEXT, " +
                    "subscribed_status INTEGER NOT NULL, is_virtual INTEGER(1) DEFAULT 0)",
            )
            db.execSQL(
                "CREATE TABLE episodes (_id INTEGER PRIMARY KEY, podcast_id INTEGER, guid TEXT, name TEXT, url TEXT, " +
                    "download_url TEXT, seen_status INTEGER, position_to_resume INTEGER, playbackDate INTEGER NOT NULL DEFAULT -1)",
            )
            db.execSQL(
                "CREATE TABLE ordered_list (rank INTEGER NOT NULL, id INTEGER NOT NULL, type INTEGER NOT NULL, filter INTEGER DEFAULT -1)"
            )
            db.execSQL("INSERT INTO podcasts VALUES (47, 'Fish', 'Fish', '${server.url("/fish")}', 1, 0)")
            db.execSQL("INSERT INTO podcasts VALUES (295, 'Menu', '', '${server.url("/menu")}', 2, 0)")
            db.execSQL("INSERT INTO podcasts VALUES (300, 'Gone', 'Gone', '${server.url("/gone")}', 1, 0)")
            db.execSQL("INSERT INTO podcasts VALUES (400, 'Old', 'Old', 'https://old.example/rss', 0, 0)")
            db.execSQL("INSERT INTO podcasts VALUES (500, 'No address', NULL, NULL, 1, 0)")
            // Fish 1 and 2 played; Fish 3 half way, by its address only (another guid); Menu 2 by its title.
            db.execSQL("INSERT INTO episodes VALUES (1, 47, 'Fish-1', 'Fish 1', '', '', 1, 0, 1000)")
            db.execSQL("INSERT INTO episodes VALUES (2, 47, 'Fish-2', 'Fish 2', '', '', 1, 0, 2000)")
            db.execSQL("INSERT INTO episodes VALUES (3, 47, 'other', 'x', 'https://cdn.example/Fish/3.mp3', '', 0, 600000, 3000)")
            db.execSQL("INSERT INTO episodes VALUES (4, 47, 'Fish-4', 'Fish 4', '', '', 0, 0, -1)")
            db.execSQL("INSERT INTO episodes VALUES (5, 295, 'menu-old-guid', 'MENU 2', '', '', 0, 0, -1)")
            db.execSQL("INSERT INTO episodes VALUES (6, 295, 'deleted', 'Not in the feed', '', '', 1, 0, 5)")
            // Old rows can hold NULL: this one has no guid and no name, and matches by its address.
            db.execSQL("INSERT INTO episodes VALUES (7, 295, NULL, NULL, 'https://cdn.example/Menu/1.mp3', NULL, 1, 0, 6)")
            // The playlist (type 1) by rank, and a list of another type that the import leaves.
            db.execSQL("INSERT INTO ordered_list VALUES (2, 3, 1, -1)")
            db.execSQL("INSERT INTO ordered_list VALUES (1, 5, 1, -1)")
            db.execSQL("INSERT INTO ordered_list VALUES (5, 4, 1, -1)")
            db.execSQL("INSERT INTO ordered_list VALUES (0, 2, 3, 0)")
        }
        return file
    }

    @Test
    fun readsTheSubscribedShowsAndThePlaylist() {
        val backup = PodcastAddict.read(backupDb())
        assertEquals(listOf("Fish", "Menu", "Gone"), backup.shows.map { it.title })
        assertEquals(listOf(5L, 3L, 4L), backup.playlist)
        assertEquals(7, backup.episodes.size)
    }

    @Test
    fun takesTheDatabaseOutOfTheZip() {
        val db = backupDb().readBytes()
        val zip = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { z ->
                z.putNextEntry(ZipEntry("com.bambuna.podcastaddict_preferences.xml"))
                z.write("<map/>".toByteArray())
                z.putNextEntry(ZipEntry("podcastAddict.db"))
                z.write(db)
            }
        }.toByteArray()
        val out = PodcastAddict.extract(zip.inputStream(), app.cacheDir)
        assertTrue(out.readBytes().contentEquals(db))
    }

    @Test
    fun importsPlayedMarksPlacesAndTheQueue() = runBlocking {
        val report = PodcastAddict.import(container, PodcastAddict.read(backupDb()))
        assertEquals(2, report.shows)
        assertEquals(listOf("Gone"), report.failedShows)
        assertEquals(3, report.played)
        assertEquals(1, report.resumed)
        assertEquals(1, report.notFound)
        val episodes = container.db.shows().subscribed().flatMap { container.db.episodes().forShow(it.id) }.associateBy { it.title }
        assertEquals(setOf("Fish 1", "Fish 2", "Menu 1"), episodes.values.filter { it.played }.map { it.title }.toSet())
        assertEquals(600_000L, episodes.getValue("Fish 3").positionMs)
        // The playlist's order: Menu 2, Fish 3, Fish 4. Menu 3 downloads too, so it goes in: its show plays newest
        // first, so it takes Menu 2's place, and Menu 2 the show's next place. Fish's episodes do not move.
        val queue = container.queue.ids().map { id -> episodes.values.first { it.id == id }.title }
        assertEquals(listOf("Menu 3", "Fish 3", "Menu 2", "Fish 4"), queue)
    }
}
