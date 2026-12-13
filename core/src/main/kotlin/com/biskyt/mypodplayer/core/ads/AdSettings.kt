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
    /** What the app does about adverts that the host puts into the file. Ask by default (the owner, 2026-12-13). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val insertion: Insertion = Insertion.ASK,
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
 *   "Compare two downloads" (`compare`). They become one choice: Ask, unless the request was off. Ask skips nothing,
 *   so a show whose adverts played still plays them.
 * - Builds 17 and 18 saved the choice with Detect as the default, and Off for a show with its scan off. The owner
 *   wants Ask (2026-12-13): a value with a choice but no format ("v") becomes Ask, once.
 * Each value saved now has the format's number ("v", [FORMAT]), so the next read knows it is not from an older build.
 */
@OptIn(ExperimentalSerializationApi::class)
object SavedAdSettings : JsonTransformingSerializer<AdSettings>(AdSettings.generatedSerializer()) {
    /** 2: build 19, with Ask as the default. */
    const val FORMAT = 2

    override fun transformSerialize(element: JsonElement): JsonElement =
        if (element is JsonObject) JsonObject(element + ("v" to JsonPrimitive(FORMAT))) else element

    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonObject || "v" in element) return element
        fun off(key: String) = element[key]?.jsonPrimitive?.booleanOrNull == false
        val played = off("skipAds") || off("find")
        val insertion = when {
            "insertion" in element || !off("withoutInsertedAds") -> AdSettings.Insertion.ASK
            !off("compare") && !played -> AdSettings.Insertion.DETECT
            else -> AdSettings.Insertion.OFF
        }
        return JsonObject(
            element + mapOf("insertion" to JsonPrimitive(insertion.name)) +
                if (played) mapOf("find" to JsonPrimitive(false)) else emptyMap(),
        )
    }
}
