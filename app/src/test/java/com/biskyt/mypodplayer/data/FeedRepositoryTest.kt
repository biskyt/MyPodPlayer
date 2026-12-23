package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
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

@RunWith(RobolectricTestRunner::class)
class FeedRepositoryTest {
    private val server = MockWebServer()
    private val feeds = mutableMapOf<String, String>()

    /** The feeds that the host gives with an ETag (the feed's text's hash): it answers 304 to a request with that tag. */
    private val tagged = mutableSetOf<String>()

    /** The start of each tag. */
    private var tagStart = ""

    /** Each request's feed, and its If-None-Match header (null: a request for the whole file). */
    private val asked = mutableListOf<Pair<String, String?>>()
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container
    private val now = System.currentTimeMillis()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.path!!.trimStart('/')
                val feed = feeds[name] ?: return MockResponse().setResponseCode(404)
                if (name !in tagged) return MockResponse().setBody(feed)
                val tag = "\"$tagStart${feed.hashCode()}\""
                asked += name to request.getHeader("If-None-Match")
                return if (request.getHeader("If-None-Match") == tag) {
                    MockResponse().setResponseCode(304)
                } else {
                    MockResponse().setBody(feed).addHeaderLenient("ETag", tag)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun url(name: String) = server.url("/$name").toString()

    private fun queueTitles() = runBlocking { container.queue.ids().map { container.db.episodes().get(it)!!.title } }

    @Test
    fun subscribingQueuesTheEpisodesThatDownload() = runBlocking {
        // Three downloads by default: each goes into the queue as it starts, newest first.
        feeds["a"] = rss("A", 5, now - DAY)
        val id = container.feeds.subscribe(url("a"))
        assertEquals(5, container.db.episodes().forShow(id).size)
        assertEquals(listOf("A 5", "A 4", "A 3"), queueTitles())
    }

    @Test
    fun aCheckTakesAnEpisodesNewAddressAndKeepsItsState() = runBlocking {
        feeds["a"] = rss("A", 2, now - DAY)
        val id = container.feeds.subscribe(url("a"))
        val old = container.db.episodes().forShow(id).single { it.title == "A 1" }
        container.db.episodes().setPosition(old.id, 5_000, now)
        // The host moves its files: the same episodes (the same guids), at new addresses.
        feeds["a"] = rss("A", 2, now - DAY, audioBase = "https://new.example/a")
        assertEquals(0, container.feeds.refreshAll())
        val new = container.db.episodes().get(old.id)!!
        assertEquals("https://new.example/a/1.mp3", new.audioUrl)
        assertEquals(old.copy(audioUrl = new.audioUrl, positionMs = 5_000, playedAt = now), new)
    }

    @Test
    fun aCheckAsksOnlyForAChangedFeed() = runBlocking {
        tagged += "a"
        feeds["a"] = rss("A", 2, now - DAY)
        val id = container.feeds.subscribe(url("a"))
        // The first check reads the whole file, and keeps the host's tag.
        assertEquals(0, container.feeds.refreshAll())
        val tag = container.db.shows().get(id)!!.etag
        assertEquals(listOf(null, null), asked.map { it.second })

        // Not changed: no file comes, the check has no error, and its time is saved.
        container.db.shows().update(container.db.shows().get(id)!!.copy(checkedAt = 0, checkError = "old"))
        assertEquals(0, container.feeds.refreshAll())
        assertEquals(tag, asked.last().second)
        val checked = container.db.shows().get(id)!!
        assertEquals(null, checked.checkError)
        assertEquals(true, checked.checkedAt > 0)

        // A new episode: the host sends the new file, and the app keeps the new tag.
        feeds["a"] = rss("A", 3, now)
        assertEquals(1, container.feeds.refreshAll())
        assertEquals(3, container.db.episodes().forShow(id).size)
        assertEquals(true, container.db.shows().get(id)!!.etag != tag)

        // A week after the last whole read, the check reads the whole file again: a host can say "not changed" wrongly.
        container.db.shows().update(container.db.shows().get(id)!!.copy(fetchedAt = now - FULL_CHECK_MS - DAY))
        assertEquals(0, container.feeds.refreshAll())
        assertEquals(null, asked.last().second)
    }

    @Test
    fun aTagThatARequestCannotSendIsNotKept() = runBlocking {
        // HTTP permits such a tag in a reply, but OkHttp refuses it in a request: the checks would fail from then on.
        tagged += "a"
        tagStart = "épisode-"
        feeds["a"] = rss("A", 2, now - DAY)
        val id = container.feeds.subscribe(url("a"))
        repeat(2) { assertEquals(0, container.feeds.refreshAll()) }
        val show = container.db.shows().get(id)!!
        assertEquals(null, show.checkError)
        assertEquals(null, show.etag)
    }

    @Test
    fun newEpisodesGoInTurns() = runBlocking {
        // One episode to keep, so that only the first and the new episodes go in (each one downloads).
        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(keepDownloads = 1)) }
        // The feed helper dates episodes a day apart back from the newest: A 1 stays at now - 3 days below.
        feeds["a"] = rss("A", 1, now - 3 * DAY)
        feeds["b"] = rss("B", 1, now - DAY)
        feeds["c"] = rss("C", 1, now - DAY)
        container.feeds.subscribe(url("a"))
        container.feeds.subscribe(url("b"))
        val c = container.feeds.subscribe(url("c"))
        assertEquals(listOf("A 1", "B 1", "C 1"), queueTitles())
        // C plays always next: its episode goes to the top.
        container.saveShow(c) { it.copy(priority = Priorities.ALWAYS_NEXT) }
        assertEquals(listOf("C 1", "A 1", "B 1"), queueTitles())

        // A brings three new episodes at once: they take turns with B, in A's own order (newest first), so A 4 takes
        // A 1's place (the owner, 2026-12-15). C brings one: it goes to the top, before C 1, as C plays newest first.
        feeds["a"] = rss("A", 4, now)
        feeds["c"] = rss("C", 2, now)
        assertEquals(4, container.refreshAll())
        assertEquals(listOf("C 2", "C 1", "A 4", "B 1", "A 3", "A 2", "A 1"), queueTitles())

        // Later, a new episode of C still plays next.
        container.queue.ids().take(5).forEach { container.removeFromQueue(it) }
        feeds["c"] = rss("C", 3, now + 1000)
        container.refreshAll()
        assertEquals(listOf("C 3", "A 2", "A 1"), queueTitles())
    }

    /**
     * A new feed address (the user's own ad-free feed) lists the episodes that only it has, and does not put the whole
     * back catalogue in Up next: only the usual downloads go in (the owner, 2026-12-15).
     */
    @Test
    fun aNewFeedListsItsEpisodesAndDoesNotQueueThemAll() = runBlocking {
        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(keepDownloads = 1)) }
        feeds["a"] = rss("A", 1, now - DAY)
        val id = container.feeds.subscribe(url("a"))
        assertEquals(listOf("A 1"), queueTitles())
        // The ad-free feed has other guids: all five of its episodes are new to the app.
        feeds["free"] = rss("Free", 5, now - DAY, prefix = "F")
        container.feeds.changeFeed(id, url("free"))
        assertEquals(6, container.db.episodes().forShow(id).size)
        assertEquals(listOf("A 1"), queueTitles())
    }

    @Test
    fun aFailedFeedKeepsItsErrorAndOthersStillUpdate() = runBlocking {
        feeds["a"] = rss("A", 1, now - DAY)
        feeds["b"] = rss("B", 1, now - DAY)
        val a = container.feeds.subscribe(url("a"))
        container.feeds.subscribe(url("b"))
        feeds.remove("a")
        feeds["b"] = rss("B", 2, now)
        assertEquals(1, container.refreshAll())
        assertEquals("HTTP 404 from ${server.hostName}", container.db.shows().get(a)!!.checkError)
    }
}

@RunWith(RobolectricTestRunner::class)
class OldestFirstTest {
    private val server = MockWebServer()
    private var feed = ""
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container
    private val now = System.currentTimeMillis()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody(feed)
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun queueTitles() = runBlocking { container.queue.ids().map { container.db.episodes().get(it)!!.title } }

    @Test
    fun catchingUpPlaysTheOldestUnplayedEpisodeAndThenTheNext() = runBlocking {
        // One episode to keep, so that only the catch-up rule fills the queue (each one downloads).
        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(keepDownloads = 1)) }
        feed = rss("Old", 4, now - DAY)
        val show = container.feeds.subscribe(server.url("/old").toString())
        assertEquals(listOf("Old 4"), queueTitles())

        // The user catches up: the oldest goes in. The newest's download stays in Up next (each download is in it), until
        // the user deletes it.
        container.feeds.setPlayOrder(show, PlayOrder.OLDEST_FIRST)
        assertEquals(listOf("Old 1", "Old 4"), queueTitles())
        container.removeFromQueue(container.queue.ids().last())
        assertEquals(listOf("Old 1"), queueTitles())

        // Played: the next oldest follows.
        val first = container.queue.ids().single()
        container.markPlayed(first)
        assertEquals(listOf("Old 2"), queueTitles())

        // A new episode waits its turn in date order.
        feed = rss("Old", 5, now)
        container.refreshAll()
        assertEquals(listOf("Old 2"), queueTitles())

        // Back to newest first: the newest unplayed episode goes in first, and Old 2's download stays.
        container.feeds.setPlayOrder(show, PlayOrder.NEWEST_FIRST)
        assertEquals(listOf("Old 5", "Old 2"), queueTitles())
    }
}
