package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A show's settings for adverts. Ad insertion ([insertion]) and the scan ([find]) are separate choices: the compare
 * that finds inserted adverts is cheap, and a transcript is not (the owner, 2026-12-13). What the player skips is one
 * choice for the whole app ([Skips]): to play a show's adverts, turn off both.
 */
@OptIn(ExperimentalSerializationApi::class)
@KeepGeneratedSerializer
@Serializable(with = SavedAdSettings::class)
data class AdSettings(
    /**
     * What the app does about adverts that the host puts into the file. Always saved, also at its default: a saved
     * value with no choice is from an older build ([SavedAdSettings]).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val insertion: Insertion = Insertion.DETECT,
    /**
     * Scan this podcast's downloads for sponsor messages, intros and outros: the chapters, the transcript and the
     * show's own clips. On by default (the owner, 2026-12-12).
     */
    val find: Boolean = true,
    val area: Area = Area.WHOLE,
    /** For [Area.EDGES]: the minutes at the start and at the end to search. */
    val firstMinutes: Int = 10,
    val lastMinutes: Int = 10,
    /** Read the episode's words: the feed's transcript, or the phone's own speech engine. */
    val transcribe: Boolean = true,
    /** Learn the show's intro and outro once, then find them in each episode. */
    val introOutro: Boolean = true,
) {
    enum class Area { WHOLE, EDGES, START, END }

    /** One of three, as the owner chose (2026-12-13): a host that answers the request has no adverts to find. */
    enum class Insertion {
        /**
         * Ask the host for the file as a download tool does. Some hosts then put no adverts in it (Acast and AdsWizz
         * did, on 2026-12-12: the same bytes each time, with no advert breaks).
         */
        ASK,

        /** Download the episode a second time and compare: the parts that differ are the inserted adverts. */
        DETECT,
        OFF,
    }

    /** Downloads ask the host for no inserted adverts. */
    val askWithoutAds get() = insertion == Insertion.ASK

    /** A download is scanned: for inserted adverts, or for the parts that [find] finds. */
    val scans get() = find || insertion == Insertion.DETECT

    /**
     * The found parts that the player can skip: the compare's only with [Insertion.DETECT], and the other finders'
     * only with [find]. So a choice turned off stops the skips of the parts that it found before.
     */
    fun skippable(segments: List<Segment>) = segments.filter {
        if (it.source ==
            SegmentSource.COMPARE
        ) {
            insertion == Insertion.DETECT
        } else {
            find
        }
    }

    val searchArea get() = when (area) {
        Area.WHOLE -> SearchArea()
        Area.EDGES -> SearchArea(firstMinutes, lastMinutes)
        Area.START -> SearchArea(firstMinutes = firstMinutes)
        Area.END -> SearchArea(lastMinutes = lastMinutes)
    }
}

/**
 * Reads [AdSettings] as older builds saved them, wherever they are read: the database, the default settings and
 * backups. Older builds wrote a value only when it was not its default.
 * - Before build 12, each show had its own skip switches. A show whose adverts the user chose to hear ("skipAds" off)
 *   keeps them: its scan and its ad insertion go off.
 * - Before build 17, two switches, both on by default: "Request without ad insertion" (`withoutInsertedAds`) and
 *   "Compare two downloads" (`compare`). They become one choice. A show with its scan off played its adverts: its
 *   ad insertion goes off too, so that it still does.
 */
@OptIn(ExperimentalSerializationApi::class)
object SavedAdSettings : JsonTransformingSerializer<AdSettings>(AdSettings.generatedSerializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonObject || "insertion" in element) return element
        fun off(key: String) = element[key]?.jsonPrimitive?.booleanOrNull == false
        val played = off("skipAds") || off("find")
        val insertion = when {
            played -> AdSettings.Insertion.OFF
            !off("compare") -> AdSettings.Insertion.DETECT
            !off("withoutInsertedAds") -> AdSettings.Insertion.ASK
            else -> AdSettings.Insertion.OFF
        }
        return JsonObject(
            element + mapOf("insertion" to JsonPrimitive(insertion.name)) +
                if (played) mapOf("find" to JsonPrimitive(false)) else emptyMap()
        )
    }
}
