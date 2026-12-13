package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * "Test ad insertion": what the host does with a podcast's newest episode, with the app's request and with the request
 * that asks for no inserted adverts, and so the best ad insertion choice.
 */
class AdCheck(private val db: PodDatabase, private val http: OkHttpClient) {
    suspend fun run(showId: Long): AdInsertionCheck.Verdict {
        val url = db.episodes().newestAudio(showId) ?: return AdInsertionCheck.Verdict.UNKNOWN
        // The requests ask for one byte each, at the same time, each on a new connection.
        val asks = List(TRIES) { false } + List(TRIES) { true }
        val sizes = withContext(Dispatchers.IO) {
            coroutineScope { asks.map { ask -> async { http.newConnections().fileSize(url, Http.agentFor(ask)) } }.awaitAll() }
        }
        return AdInsertionCheck.verdict(app = sizes.take(TRIES), withoutAds = sizes.drop(TRIES))
    }

    private companion object {
        /** Requests of each kind: a host gave the same copy twice now and then. */
        const val TRIES = 3
    }
}
