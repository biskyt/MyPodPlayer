package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * "Test ad insertion": whether asking the host for no inserted ads works for a podcast's newest episode, and so the
 * best ad insertion choice. Three copies of the episode's start (12 MB in all), only when the user presses the button.
 */
class AdCheck(private val db: PodDatabase, private val http: OkHttpClient) {
    suspend fun run(showId: Long): AdInsertionCheck.Verdict {
        val url = db.episodes().newestAudio(showId) ?: return AdInsertionCheck.Verdict.UNKNOWN
        // The copies come at the same time, each with its own client: on one, an HTTP/2 host can send all of them on
        // one connection. A copy that fails is null, and it does not count.
        val copies =
            withContext(Dispatchers.IO) {
                List(TRIES) { async { runCatching { copy(http.newConnections(), url, coroutineContext.job) }.getOrNull() } }.awaitAll()
            }
        return AdInsertionCheck.verdict(copies)
    }

    /** The start of the episode, as a download that asks for no ads gets it: its audio frames and the file's size. */
    private fun copy(client: OkHttpClient, url: String, job: Job) =
        client.get(url, agent = Http.libraryAgent, range = "bytes=0-${START_BYTES - 1}").use { r ->
            // A host that sends the whole file is read only as far as the start.
            AdInsertionCheck.Copy(r.fileSize(), Mp3Frames.read(LimitedStream(r.body!!.byteStream(), START_BYTES, job)).hashes)
        }

    private companion object {
        /** Requests: on new connections, a host that inserts ads gave the same copy twice now and then. */
        const val TRIES = 3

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
