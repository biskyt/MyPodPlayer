package com.biskyt.mypodplayer.core.search

import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A show found by a search or in a chart. */
@Serializable
data class FoundShow(
    val title: String,
    val author: String,
    val feedUrl: String,
    val imageUrl: String? = null,
    val genre: String? = null,
    val episodeCount: Int? = null,
)

/**
 * The Apple Podcasts directory: a free search with no key, the largest directory of public feeds. It gives each
 * show's own RSS address, and the app reads the feed itself from there.
 */
object ItunesDirectory {
    private val json = Json { ignoreUnknownKeys = true }

    fun searchUrl(term: String, country: String, limit: Int = 40): String =
        "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=$limit" +
            "&country=${country.lowercase()}&term=${URLEncoder.encode(term.trim(), "UTF-8")}"

    fun lookupUrl(ids: List<String>, country: String): String =
        "https://itunes.apple.com/lookup?entity=podcast&country=${country.lowercase()}&id=${ids.joinToString(",")}"

    /** Apple's chart of the top shows in a country. It gives ids only: [lookupUrl] then gives their feeds. */
    fun topChartUrl(country: String, limit: Int = 50): String =
        "https://rss.marketingtools.apple.com/api/v2/${country.lowercase()}/podcasts/top/$limit/podcasts.json"

    fun parseSearch(body: String): List<FoundShow> = json.decodeFromString<SearchReply>(body).results.mapNotNull { r ->
        val feed = r.feedUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        FoundShow(
            title = r.collectionName ?: r.trackName ?: return@mapNotNull null,
            author = r.artistName.orEmpty(),
            feedUrl = feed,
            imageUrl = r.artworkUrl600 ?: r.artworkUrl100,
            genre = r.primaryGenreName,
            episodeCount = r.trackCount,
        )
    }

    fun parseChartIds(body: String): List<String> = json.decodeFromString<ChartReply>(body).feed.results.map { it.id }

    @Serializable
    private data class SearchReply(val results: List<Result> = emptyList())

    @Serializable
    private data class Result(
        val collectionName: String? = null,
        val trackName: String? = null,
        val artistName: String? = null,
        val feedUrl: String? = null,
        val artworkUrl600: String? = null,
        val artworkUrl100: String? = null,
        val primaryGenreName: String? = null,
        val trackCount: Int? = null,
    )

    @Serializable
    private data class ChartReply(val feed: ChartFeed)

    @Serializable
    private data class ChartFeed(val results: List<ChartEntry> = emptyList())

    @Serializable
    private data class ChartEntry(val id: String)
}
