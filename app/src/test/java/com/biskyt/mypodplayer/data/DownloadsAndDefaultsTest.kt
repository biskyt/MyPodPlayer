package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.testutil.DAY
import com.biskyt.mypodplayer.testutil.rss
import com.biskyt.mypodplayer.work.DownloadWorker
import com.biskyt.mypodplayer.work.Jobs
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
class DownloadsAndDefaultsTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val container get() = app.container
    private val server = MockWebServer()
    private val now = System.currentTimeMillis()
    private val agents = mutableListOf<String>()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                if (path ==
                    "/feed"
                ) {
                    return MockResponse().setBody(rss("Show", 6, now - DAY, audioBase = server.url("/audio").toString().trimEnd('/')))
                }
                agents += request.getHeader("User-Agent").orEmpty()
                // This host refuses a download tool's request, as one host in the owner's feeds did.
                if (request.getHeader("User-Agent").orEmpty().startsWith("okhttp/")) return MockResponse().setResponseCode(403)
                return MockResponse().setBody("audio")
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun downloading(show: Long) = runBlocking {
        container.db.episodes().forShow(show).filter { it.download == DownloadState.QUEUED }.map { it.title }.sorted()
    }

    @Test
    fun theNextEpisodesAreKeptDownloadedInTheShowsOrder() = runBlocking {
        // An import adds a show with nothing new: its unplayed episodes still download, two as the defaults say.
        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(keepDownloads = 2)) }
        val show = container.feeds.subscribe(server.url("/feed").toString(), addNewest = false)
        // The import tops up once its played marks are in.
        container.topUpDownloads()
        assertEquals(listOf("Show 5", "Show 6"), downloading(show))

        // Catching up: the oldest unplayed episodes download, and only the next ones are kept.
        container.feeds.setPlayOrder(show, PlayOrder.OLDEST_FIRST)
        assertEquals(listOf("Show 1", "Show 2", "Show 5", "Show 6"), downloading(show))
    }

    @Test
    fun aDownloadThatTheUserDeletesIsNotDownloadedAgain() = runBlocking {
        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(keepDownloads = 1)) }
        val show = container.feeds.subscribe(server.url("/feed").toString(), addNewest = false)
        container.topUpDownloads()
        val newest = container.db.episodes().forShow(show).single { it.download == DownloadState.QUEUED }
        container.deleteDownload(newest.id, byUser = true)
        container.topUpDownloads()
        assertEquals(DownloadState.REMOVED, container.db.episodes().get(newest.id)!!.download)
        assertEquals(emptyList<String>(), downloading(show))
    }

    @Test
    fun newShowsStartWithTheDefaultsAndTheyCanGoToEveryShow() = runBlocking {
        val first = container.feeds.subscribe(server.url("/feed").toString())
        assertEquals(PlayOrder.NEWEST_FIRST, container.db.shows().get(first)!!.playOrder)
        assertEquals(com.biskyt.mypodplayer.core.ads.AdSettings.Insertion.DETECT, container.db.shows().get(first)!!.ads.insertion)

        container.settings.update { it.copy(showDefaults = it.showDefaults.copy(playOrder = PlayOrder.OLDEST_FIRST, keepDownloads = 5)) }
        container.applyDefaultsToAll()
        val show = container.db.shows().get(first)!!
        assertEquals(PlayOrder.OLDEST_FIRST, show.playOrder)
        assertEquals(5, show.keepDownloads)
        // Catching up with five kept: the queued downloads (Show 4 to 6) stay, and the oldest two join them. Each
        // download is in the queue, oldest first.
        assertEquals(
            listOf("Show 1", "Show 2", "Show 4", "Show 5", "Show 6"),
            container.queue.ids().map { container.db.episodes().get(it)!!.title }.take(5),
        )
    }

    @Test
    fun aHostThatRefusesADownloadToolGetsTheAppsOwnRequest() = runBlocking {
        val show = container.feeds.subscribe(server.url("/feed").toString(), addNewest = false)
        container.saveShow(show) { it.copy(ads = it.ads.copy(insertion = com.biskyt.mypodplayer.core.ads.AdSettings.Insertion.ASK)) }
        val episode = container.db.episodes().forShow(show).first()
        val worker = TestListenableWorkerBuilder<DownloadWorker>(app).setInputData(workDataOf(Jobs.EPISODE to episode.id)).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(DownloadState.DONE, container.db.episodes().get(episode.id)!!.download)
        assertEquals(listOf(Http.libraryAgent, Http.userAgent), agents)
        // The host took the app's own request: the compare must use the other one.
        assertEquals(false, container.db.episodes().get(episode.id)!!.requestWithoutAds)
    }
}
