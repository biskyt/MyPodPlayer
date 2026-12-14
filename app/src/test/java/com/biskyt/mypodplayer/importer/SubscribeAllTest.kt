package com.biskyt.mypodplayer.importer

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.feed.Opml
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

/** The OPML import's and the restore's subscribe: an id for each feed that worked, and the titles of those that failed. */
@RunWith(RobolectricTestRunner::class)
class SubscribeAllTest {
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container
    private val server = MockWebServer()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/good" -> MockResponse().setBody(rss("Good", 2, System.currentTimeMillis() - DAY))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun givesTheIdsThatWorkedAndTheTitlesThatFailed() = runBlocking {
        val feeds = listOf(
            7L to Opml.Entry("Good", server.url("/good").toString()),
            9L to Opml.Entry("Gone", server.url("/gone").toString()),
        )
        val (ids, failed) = subscribeAll(container, feeds, addNewest = false) {}
        assertEquals(setOf(7L), ids.keys)
        assertEquals("Good", container.db.shows().get(ids.getValue(7L))?.title)
        assertEquals(listOf("Gone"), failed)
    }
}
