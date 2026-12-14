package com.biskyt.mypodplayer.core.feed

/** A podcast feed as read from its RSS file. */
data class Feed(
    val title: String,
    val author: String = "",
    val description: String = "",
    val imageUrl: String? = null,
    val link: String? = null,
    /** The feed's new address, from `itunes:new-feed-url` or `podcast:newFeedUrl`, if the show moved. */
    val newFeedUrl: String? = null,
    val episodes: List<FeedEpisode> = emptyList(),
)

/** One episode (an RSS item with an audio enclosure). */
data class FeedEpisode(
    /** The item's `guid`, or its audio address when it has no guid. */
    val guid: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    /** Publication time in milliseconds since 1970, or null when the feed gives none that can be read. */
    val publishedAt: Long? = null,
    val durationMs: Long? = null,
    val imageUrl: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    /** A Podcasting 2.0 chapters file (`podcast:chapters`, JSON). */
    val chaptersUrl: String? = null,
    /** The transcripts the feed gives (`podcast:transcript`), best first. */
    val transcripts: List<TranscriptLink> = emptyList(),
    val link: String? = null,
    /** `itunes:episodeType`: full, trailer or bonus. */
    val type: String? = null,
)

data class TranscriptLink(val url: String, val type: String, val language: String? = null)
