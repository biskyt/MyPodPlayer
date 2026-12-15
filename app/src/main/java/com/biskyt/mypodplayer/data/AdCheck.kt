package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * "Test ad insertion": whether asking the host for no inserted ads works for a podcast's newest episode, and so the
 * best ad insertion choice. Three copies of the episode's start (12 MB in all), only when the user presses the button.
 */
class AdCheck(private val db: PodDatabase, private val http: OkHttpClient) {
    /** The wait between two copies. Tests set 0. */
    internal var gapMs = GAP_MS

    suspend fun run(showId: Long): AdInsertionCheck.Verdict {
        val url = db.episodes().newestAudio(showId) ?: return AdInsertionCheck.Verdict.UNKNOWN
        // One copy after another, each on a new connection (the owner, 2026-12-15). Asked for at the same time,
        // Megaphone sent the same ads in each copy, so the check said "no ad insertion" for every podcast. A copy that
        // fails is null, and it does not count.
        val copies = withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            (0 until TRIES).map { n ->
                if (n > 0) delay(gapMs)
                runCatching { copy(http.newConnections(), url, job) }.getOrNull()
            }
        }
        return AdInsertionCheck.verdict(copies)
    }

    /**
     * The start of the episode, asked for with the downloader's own request ([getAudio], as a podcast on "Ask" downloads):
     * its audio frames and the file's size.
     */
    private fun copy(client: OkHttpClient, url: String, job: Job) =
        client.getAudio(url, askWithoutAds = true, range = "bytes=0-${START_BYTES - 1}").use { r ->
            // A host that sends the whole file is read only as far as the start.
            AdInsertionCheck.Copy(r.fileSize(), Mp3Frames.read(LimitedStream(r.body!!.byteStream(), START_BYTES, job)).hashes)
        }

    private companion object {
        /** Requests: on new connections, a host that inserts ads gave the same copy twice now and then. */
        const val TRIES = 3

        /** The wait between two copies. */
        const val GAP_MS = 2_000L

        /** About 4 minutes at 128 kbit/s: the ads before the show. */
        const val START_BYTES = 4L shl 20
    }
}

/**
 * Gives at most [left] bytes of [input], so that a host that sends the whole file is read only as far as the start.
 * It stops when [job] is cancelled: the user closed Podcast Settings.
 */
internal class LimitedStream(input: InputStream, private var left: Long, private val job: Job? = null) : FilterInputStream(input) {
    override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        job?.ensureActive()
        if (left <= 0) return -1
        return super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
    }
}
