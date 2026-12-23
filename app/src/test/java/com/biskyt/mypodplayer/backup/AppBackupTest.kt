package com.biskyt.mypodplayer.backup

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.testutil.DAY
import com.biskyt.mypodplayer.testutil.rss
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
class AppBackupTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val c get() = app.container
    private val server = MockWebServer()
    private val now = System.currentTimeMillis()

    /** How many episodes the feed lists: after the backup, the feed drops "Show-6". */
    @Volatile private var episodes = 6

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path == "/feed") MockResponse().setBody(rss("Show", episodes, now - DAY)) else MockResponse().setBody("audio")
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private suspend fun episode(guid: String) = c.db.episodes().forShow(c.db.shows().subscribed().single().id).single { it.guid == guid }

    @Test
    fun aRestoreBringsBackEachStateAndUpNext() = runBlocking {
        val url = server.url("/feed").toString()
        val show = c.feeds.subscribe(url, addNewest = false)
        c.db.shows().update(c.db.shows().get(show)!!.copy(speed = 1.5f, keepDownloads = 2, newSince = 12_345))
        c.settings.update { it.copy(skipBackSeconds = 20, hybridExtra = 5) }
        c.db.episodes().setPlayedAll(listOf(episode("Show-1").id), true, now)
        c.db.episodes().setPosition(episode("Show-6").id, 600_000, now)
        c.queue.replaceAll(listOf(episode("Show-4").id, episode("Show-6").id))

        val bytes = AppBackup.encode(AppBackup.make(c))
        assertTrue("${bytes.size} bytes", bytes.size < 2_000)

        // A new phone: nothing, and the feed no longer lists its newest episode, which has a place.
        c.db.shows().delete(show)
        c.settings.update { Settings() }
        episodes = 5
        val restored = AppBackup.restore(c, AppBackup.decode(bytes.inputStream()))

        assertEquals(1, restored.shows)
        assertEquals(20, c.settings.current().skipBackSeconds)
        assertEquals(1.5f, c.db.shows().subscribed().single().speed)
        assertEquals(12_345L, c.db.shows().subscribed().single().newSince)
        assertEquals(5, c.settings.current().hybridExtra)
        assertTrue(episode("Show-1").played)
        assertEquals(600_000L, episode("Show-6").positionMs)
        assertEquals(listOf(episode("Show-4").id, episode("Show-6").id), c.queue.ids().take(2))
    }

    @Test
    fun theSharedCopyHasNoFeedPasswords() {
        val backup = AppBackup(
            madeAt = 0,
            settings = emptyList(),
            shows = listOf(
                AppBackup.Show(
                    "https://me:secret@feeds.example/private",
                    "Paid",
                    0,
                    playOrder = com.biskyt.mypodplayer.core.queue.PlayOrder.NEWEST_FIRST,
                    autoDownload = true,
                    keepDownloads = 3,
                    ads = com.biskyt.mypodplayer.core.ads.AdSettings(),
                ),
            ),
            queue = listOf(AppBackup.Ref("https://me:secret@feeds.example/private", "1")),
        )
        val shared = BackupFiles.withoutPasswords(backup)
        assertEquals("https://feeds.example/private", shared.shows.single().feedUrl)
        assertEquals("https://feeds.example/private", shared.queue.single().feedUrl)
    }

    @Test
    fun anOlderBackupsNextIsAlwaysNext() {
        fun priority(json: String) = AppBackup.decode(
            java.io.ByteArrayOutputStream().also { out ->
                java.util.zip.GZIPOutputStream(out).use { it.write(json.toByteArray()) }
            }.toByteArray().inputStream(),
        ).shows.single().priority
        fun backup(show: String) =
            """{"madeAt":0,"settings":[],"queue":[],"shows":[{"feedUrl":"https://a.example","title":"A","subscribedAt":0,""" +
                """"playOrder":"NEWEST_FIRST","autoDownload":true,"keepDownloads":3,"ads":{}$show}]}"""
        assertEquals(
            com.biskyt.mypodplayer.core.queue.Priorities.ALWAYS_NEXT,
            priority(backup(""","queueMode":"NEXT","queuePosition":3"""))
        )
        assertEquals(com.biskyt.mypodplayer.core.queue.Priorities.DEFAULT, priority(backup(""","queueMode":"EARLY","queuePosition":5""")))
        assertEquals(1, priority(backup(""","priority":1""")))
    }
}
