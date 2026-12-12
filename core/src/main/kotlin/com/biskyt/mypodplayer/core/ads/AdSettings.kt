package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable

/** A show's settings for finding and skipping parts. Each finder and each skip can be on or off. */
@Serializable
data class AdSettings(
    /** Look for adverts and sponsor messages in this show's downloads. */
    val find: Boolean = false,
    val area: Area = Area.WHOLE,
    /** For [Area.EDGES]: the minutes at the start and at the end to search. */
    val firstMinutes: Int = 10,
    val lastMinutes: Int = 10,
    /** Download the parts to search again, to find the adverts that a server put in (a little more data). */
    val compare: Boolean = true,
    /** Read the episode's words: the feed's transcript, or the phone's own speech engine. */
    val transcribe: Boolean = true,
    /** Learn the show's intro and outro once, then find them in each episode. */
    val introOutro: Boolean = true,
    val skipAds: Boolean = true,
    val skipSponsors: Boolean = false,
    val skipIntro: Boolean = false,
    val skipOutro: Boolean = false,
    /** Ask for files with a request that some ad servers fill with fewer adverts (no cookies, a plain user agent). */
    val plainRequests: Boolean = false,
) {
    enum class Area { WHOLE, EDGES, START, END }

    val searchArea get() = when (area) {
        Area.WHOLE -> SearchArea()
        Area.EDGES -> SearchArea(firstMinutes, lastMinutes)
        Area.START -> SearchArea(firstMinutes = firstMinutes)
        Area.END -> SearchArea(lastMinutes = lastMinutes)
    }

    val skipKinds: Set<SegmentKind> get() = buildSet {
        if (skipAds) add(SegmentKind.AD)
        if (skipSponsors) add(SegmentKind.SPONSOR)
        if (skipIntro) add(SegmentKind.INTRO)
        if (skipOutro) add(SegmentKind.OUTRO)
    }
}
