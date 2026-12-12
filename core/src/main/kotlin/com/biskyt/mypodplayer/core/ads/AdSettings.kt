package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable

/**
 * A show's settings for finding parts. Each finder can be on or off. What the player skips is one choice for the whole
 * app ([Skips]): to play a show's adverts, turn off its scan ([find]).
 */
@Serializable
data class AdSettings(
    /** Scan this podcast's downloads for adverts and sponsor messages. On by default (the owner, 2026-12-12). */
    val find: Boolean = true,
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
    /**
     * Ask for the file as a download tool does. Some hosts then put no adverts in it (Acast and AdsWizz did, on
     * 2026-12-12: the same bytes each time, with no advert breaks). On by default (the owner, 2026-12-12).
     */
    val withoutInsertedAds: Boolean = true,
) {
    enum class Area { WHOLE, EDGES, START, END }

    companion object {
        /**
         * Settings saved before the skip switches were one choice for the whole app (build 12). A show whose adverts
         * the user chose to hear ("skipAds" off) keeps them: its scan goes off, as the new rule says.
         */
        fun fromSaved(saved: String, decoded: AdSettings) = if ("\"skipAds\":false" in saved) decoded.copy(find = false) else decoded
    }

    val searchArea get() = when (area) {
        Area.WHOLE -> SearchArea()
        Area.EDGES -> SearchArea(firstMinutes, lastMinutes)
        Area.START -> SearchArea(firstMinutes = firstMinutes)
        Area.END -> SearchArea(lastMinutes = lastMinutes)
    }
}
