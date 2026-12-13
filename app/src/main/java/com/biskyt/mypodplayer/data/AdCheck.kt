package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * "Test ad insertion": whether asking the host for no inserted ads works for a podcast's newest episode, and so the
 * best ad insertion choice.
 */
class AdCheck(private val db: PodDatabase, private val http: OkHttpClient) {
    suspend fun run(showId: Long): AdInsertionCheck.Verdict {
        val url = db.episodes().newestAudio(showId) ?: return AdInsertionCheck.Verdict.UNKNOWN
        // One byte each, with the agent that asks for no ads, at the same time. Each has its own client: on one, an
        // HTTP/2 host can get all three on one connection. A refused request gives 0, and it does not count.
        val sizes = withContext(Dispatchers.IO) {
            List(TRIES) { async { http.newConnections().fileSize(url, Http.libraryAgent) } }.awaitAll()
        }
        return AdInsertionCheck.verdict(sizes)
    }

    private companion object {
        /** Requests: on new connections, a host that inserts ads gave the same copy twice now and then. */
        const val TRIES = 3
    }
}
