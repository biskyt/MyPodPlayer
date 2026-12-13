package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.testutil.DAY
import com.biskyt.mypodplayer.testutil.rss
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A podcast started part-way through, or marked all played and not played again. */
@RunWith(RobolectricTestRunner::class)
class MarkShowPlayedTest {
    private val server = MockWebServer()
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container
    private val now = System.currentTimeMillis()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(rss("A", 6, now - DAY))
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private suspend fun episode(showId: Long, title: String) = container.db.episodes().forShow(showId).single { it.title == title }

    private suspend fun played(showId: Long) = container.db.episodes().forShow(showId).filter { it.played }.map { it.title }.sorted()

    private suspend fun queueTitles() = container.queue.ids().map { container.db.episodes().get(it)!!.title }

    @Test
    fun thisAndOlderAreNotQueuedOrDownloaded() = runBlocking {
        // Three downloads by default, newest first: A 6, A 5 and A 4.
        val show = container.feeds.subscribe(server.url("/a").toString())
        assertEquals(listOf("A 6", "A 5", "A 4"), queueTitles())

        val marked = container.markShowPlayed(show, true, upTo = episode(show, "A 5").publishedAt)

        assertEquals(5, marked)
        assertEquals(listOf("A 1", "A 2", "A 3", "A 4", "A 5"), played(show))
        assertEquals(listOf("A 6"), queueTitles())
        assertEquals(DownloadState.NONE, episode(show, "A 4").download)
        assertEquals(DownloadState.NONE, episode(show, "A 5").download)
    }

    @Test
    fun allPlayedThenAllNotPlayed() = runBlocking {
        val show = container.feeds.subscribe(server.url("/a").toString())
        val playing = episode(show, "A 6").id

        // The episode that plays now stays as it is.
        assertEquals(5, container.markShowPlayed(show, true, except = playing))
        assertEquals(listOf("A 1", "A 2", "A 3", "A 4", "A 5"), played(show))
        assertEquals(listOf("A 6"), queueTitles())

        // Not played again: the downloads come back into the queue, by the show's rule.
        assertEquals(5, container.markShowPlayed(show, false))
        assertEquals(emptyList<String>(), played(show))
        assertEquals(listOf("A 6", "A 5", "A 4"), queueTitles())
        // Nothing left to mark.
        assertEquals(0, container.markShowPlayed(show, false))
    }

    @Test
    fun keptDownloadsGoBackIntoUpNext() = runBlocking {
        container.settings.update { it.copy(deletePlayed = false) }
        val show = container.feeds.subscribe(server.url("/a").toString())

        container.markShowPlayed(show, true)
        assertEquals(emptyList<String>(), queueTitles())
        assertEquals(true, episode(show, "A 4").download in IN_QUEUE)

        // The downloads that stayed on the phone are in Up next again.
        container.markShowPlayed(show, false)
        assertEquals(listOf("A 6", "A 5", "A 4"), queueTitles())
    }
}
