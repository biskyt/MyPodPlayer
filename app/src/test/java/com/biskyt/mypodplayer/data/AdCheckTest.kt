package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AdCheckTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val server = MockWebServer()
    private val agents = mutableListOf<String?>()
    private var copies = 0
    private var active = 0
    private var mostAtOnce = 0

    @After
    fun tearDown() = server.shutdown()

    /** An MP3 of [frames] frames (128 kbit/s, 44.1 kHz). [ad] changes the frames from 100 to 200: another ad. */
    private fun mp3(frames: Int, ad: Int = 0): ByteArray {
        val frame = 417
        return ByteArray(frames * frame).also { b ->
            for (i in 0 until frames) {
                val at = i * frame
                b[at] = 0xFF.toByte()
                b[at + 1] = 0xFB.toByte()
                b[at + 2] = 0x90.toByte()
                b[at + 3] = 0x64
                b[at + 4] = (if (i in 100..200) ad else i).toByte()
                b[at + 5] = (i shr 8).toByte()
            }
        }
    }

    /** Serves a copy for each request: [file] gives the copy's bytes, as a part (206) or the whole file (200). */
    private fun serve(whole: Boolean = false, file: (Int) -> ByteArray) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val bytes = synchronized(this@AdCheckTest) {
                    agents += request.getHeader("User-Agent")
                    mostAtOnce = maxOf(mostAtOnce, ++active)
                    file(copies++)
                }
                // A copy takes a moment, so copies asked for at the same time would overlap here.
                Thread.sleep(100)
                synchronized(this@AdCheckTest) { active-- }
                if (whole) return MockResponse().setBody(Buffer().write(bytes))
                val end = minOf(bytes.size, 4 shl 20) - 1
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-$end/${bytes.size}")
                    .setBody(Buffer().write(bytes, 0, end + 1))
            }
        }
        server.start()
    }

    private fun check(): AdInsertionCheck.Verdict = runBlocking {
        val c = app.container
        val show = c.db.shows().insert(ShowEntity(feedUrl = server.url("/rss").toString(), title = "A"))
        c.db.episodes().insertAll(listOf(EpisodeEntity(showId = show, guid = "1", title = "E", audioUrl = server.url("/e.mp3").toString())))
        c.adCheck.gapMs = 0
        c.adCheck.run(show)
    }

    @Test
    fun theSameCopyEachTimeMeansAskingWorks() {
        serve { mp3(3_000) }
        assertEquals(AdInsertionCheck.Verdict.ASKING_WORKS, check())
        // Three copies, each asked as a download that asks for no ads, one after another (the owner, 2026-12-15: at
        // the same time, Megaphone sent the same ads in each copy).
        assertEquals(List(3) { Http.libraryAgent }, agents)
        assertEquals(1, mostAtOnce)
    }

    @Test
    fun otherAdsOfTheSameLengthMeanTheHostInserts() {
        serve { n -> mp3(3_000, ad = n) }
        assertEquals(AdInsertionCheck.Verdict.INSERTED, check())
    }

    /** A host that sends the whole file for a range: the check reads only its start, and still has its size. */
    @Test
    fun aHostThatSendsTheWholeFileIsReadOnlyAsFarAsTheStart() {
        serve(whole = true) { mp3(12_000) }
        assertEquals(AdInsertionCheck.Verdict.ASKING_WORKS, check())
    }

    @Test
    fun theLimitStopsAtItsByte() {
        val read = LimitedStream(ByteArrayInputStream(ByteArray(100)), 40).readBytes()
        assertEquals(40, read.size)
    }
}
