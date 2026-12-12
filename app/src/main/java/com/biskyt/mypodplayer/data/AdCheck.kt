package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** "Test ad insertion": what the host does with a podcast's newest episode, with and without ad insertion. */
class AdCheck(private val db: PodDatabase, private val http: OkHttpClient) {
    suspend fun run(showId: Long): AdInsertionCheck.Verdict {
        val url = db.episodes().newestAudio(showId) ?: return AdInsertionCheck.Verdict.UNKNOWN
        // The four requests ask for one byte each, at the same time.
        val sizes = withContext(Dispatchers.IO) {
            coroutineScope {
                listOf(false, false, true, true).map { withoutAds -> async { http.fileSize(url, Http.agentFor(withoutAds)) } }.awaitAll()
            }
        }
        return AdInsertionCheck.verdict(appSizes = sizes.take(2), withoutAdsSizes = sizes.drop(2))
    }
}
