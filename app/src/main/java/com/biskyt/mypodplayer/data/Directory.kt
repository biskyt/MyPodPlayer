package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.search.FoundShow
import com.biskyt.mypodplayer.core.search.ItunesDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** The Apple Podcasts directory: search and the top shows of a country. */
class Directory(private val http: OkHttpClient) {
    suspend fun search(term: String, country: String): List<FoundShow> = withContext(Dispatchers.IO) {
        ItunesDirectory.parseSearch(http.text(ItunesDirectory.searchUrl(term, country)))
    }

    suspend fun top(country: String): List<FoundShow> = withContext(Dispatchers.IO) {
        val ids = ItunesDirectory.parseChartIds(http.text(ItunesDirectory.topChartUrl(country)))
        ItunesDirectory.parseSearch(http.text(ItunesDirectory.lookupUrl(ids, country)))
    }
}
