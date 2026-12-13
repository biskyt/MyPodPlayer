package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.work.DownloadWorker
import com.biskyt.mypodplayer.work.Jobs
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DownloadRecoveryTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val container get() = app.container
    private val server = MockWebServer()
    private val audio = ByteArray(10_000) { (it % 251).toByte() }
    private var status = 200
    private var rangeStatus = 206
    private val ranges = mutableListOf<String?>()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                ranges += request.getHeader("Range")
                if (status != 200) return MockResponse().setResponseCode(status)
                val range = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
                if (range != null && rangeStatus != 206) return MockResponse().setResponseCode(rangeStatus)
                return if (range == null) {
                    MockResponse().setBody(Buffer().write(audio))
                } else {
                    MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $range-${audio.size - 1}/${audio.size}")
                        .setBody(Buffer().write(audio.copyOfRange(range, audio.size)))
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun episode(insertion: AdSettings.Insertion = AdSettings.Insertion.DETECT): Long = runBlocking {
        val show = container.db.shows().insert(
            ShowEntity(feedUrl = "https://a.example/rss", title = "A", ads = AdSettings(insertion = insertion))
        )
        container.db.episodes().insertAll(
            listOf(EpisodeEntity(showId = show, guid = "1", title = "E", audioUrl = server.url("/e.mp3").toString()))
        ).single()
    }

    private fun part(id: Long) = File(app.getExternalFilesDir(null) ?: app.filesDir, "episodes/$id.mp3.part")

    private fun worker(id: Long, attempt: Int = 0) =
        TestListenableWorkerBuilder<DownloadWorker>(app).setInputData(workDataOf(Jobs.EPISODE to id)).setRunAttemptCount(attempt).build()

    @Test
    fun aDownloadThatStoppedGoesOnFromItsPart() = runBlocking {
        val id = episode()
        part(id).apply { parentFile!!.mkdirs() }.writeBytes(audio.copyOfRange(0, 4_000))
        File(part(id).path.removeSuffix(".part") + ".size").writeText(audio.size.toString())
        assertEquals(ListenableWorker.Result.success(), worker(id).doWork())
        assertEquals(listOf<String?>("bytes=4000-"), ranges)
        val done = container.db.episodes().get(id)!!
        assertEquals(DownloadState.DONE, done.download)
        assertArrayEquals(audio, File(done.filePath!!).readBytes())
    }

    @Test
    fun aPartOfAnotherFileStartsAgain() = runBlocking {
        val id = episode()
        part(id).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(4_000) { 9 })
        // The host now gives a file of another size: an advert went in or out, so the part must not be joined to it.
        File(part(id).path.removeSuffix(".part") + ".size").writeText("12345")
        assertEquals(ListenableWorker.Result.success(), worker(id).doWork())
        assertEquals(listOf("bytes=4000-", null), ranges)
        assertArrayEquals(audio, File(container.db.episodes().get(id)!!.filePath!!).readBytes())
    }

    @Test
    fun theLastTrySavesWhyItFailedAndAnOldFailureIsTriedAgain() = runBlocking {
        val id = episode()
        status = 503
        assertEquals(ListenableWorker.Result.retry(), worker(id).doWork())
        assertEquals(DownloadState.QUEUED, container.db.episodes().get(id)!!.download)
        assertEquals(ListenableWorker.Result.failure(), worker(id, attempt = 4).doWork())
        val failed = container.db.episodes().get(id)!!
        assertEquals(DownloadState.FAILED, failed.download)
        assertEquals("The host answered with error 503.", failed.downloadError)

        // A failure from 7 hours ago is tried again by the top-up; a new one is not.
        container.topUpDownloads()
        assertEquals(DownloadState.FAILED, container.db.episodes().get(id)!!.download)
        container.db.episodes().setDownloadFailed(id, "old", System.currentTimeMillis() - 7 * 3_600_000L)
        container.topUpDownloads()
        assertEquals(DownloadState.QUEUED, container.db.episodes().get(id)!!.download)
    }

    @Test
    fun aRangeThatTheHostRefusesStartsAgain() = runBlocking {
        // Asked without adverts: a 4xx gets one more try with the app's own user agent.
        val id = episode(AdSettings.Insertion.ASK)
        rangeStatus = 416
        part(id).apply { parentFile!!.mkdirs() }.writeBytes(audio.copyOfRange(0, 4_000))
        File(part(id).path.removeSuffix(".part") + ".size").writeText(audio.size.toString())
        assertEquals(ListenableWorker.Result.success(), worker(id).doWork())
        // A 4xx gets one more try with the app's own user agent, then the whole file comes again.
        assertEquals(listOf("bytes=4000-", "bytes=4000-", null), ranges)
        assertArrayEquals(audio, File(container.db.episodes().get(id)!!.filePath!!).readBytes())
    }

    @Test
    fun aDeleteDuringTheDownloadStays() = runBlocking {
        val id = episode()
        container.db.episodes().setDownload(id, DownloadState.RUNNING, 4_000, null)
        part(id).apply { parentFile!!.mkdirs() }.writeBytes(audio.copyOfRange(0, 4_000))
        val size = File(part(id).path.removeSuffix(".part") + ".size").apply { writeText(audio.size.toString()) }
        container.deleteDownload(id, byUser = true)
        // The stopped worker then writes its state: it must not undo the delete.
        container.db.episodes().requeue(id, 4_000)
        container.db.episodes().setDownloadProgress(id, 5_000)
        val after = container.db.episodes().get(id)!!
        assertEquals(DownloadState.REMOVED, after.download)
        assertEquals(0L, after.downloadedBytes)
        assertEquals(false, part(id).exists())
        assertEquals(false, size.exists())
    }
}
