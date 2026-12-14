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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A show's settings for adverts (the owner, 2026-12-13): what the download does about inserted adverts ([insertion]),
 * how much of each download is scanned ([scan]), and the show's own skip choices ([skips]). [insertion] and [scan]
 * decide only what the next download and scan look for. The player skips every found part of a kind that is on, in
 * Settings › Skip or in [skips], whatever found it (the owner, 2026-12-14): to play a show's adverts, set its adverts
 * to "Don't skip".
 */
@OptIn(ExperimentalSerializationApi::class)
@KeepGeneratedSerializer
@Serializable(with = SavedAdSettings::class)
data class AdSettings(
    /** What the app does about adverts that the host puts into the file. Ask by default (the owner, 2026-12-13). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val insertion: Insertion = Insertion.ASK,
    /** How much of each download is scanned after it downloads. Light by default. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val scan: Scan = Scan.LIGHT,
    /** The show's own skip choices, over Settings › Skip (the owner, 2026-12-14). */
    val skips: SkipOverrides = SkipOverrides(),
) {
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

    /** How much of a download is scanned (the owner, 2026-12-13). Each level does what the one before it does: keep the order. */
    enum class Scan {
        /** No scan: only the compare of "Detect", if the show has it. */
        NONE,

        /** The sound only: chapters, and the learnt intro and outro. No transcript. */
        AUDIO,

        /** A transcript of the start, the end, the music and the compare's finds ([LightScan]), and the classifier. */
        LIGHT,

        /** A transcript of the whole episode, and the classifier. */
        FULL,
    }

    /** Downloads ask the host for no inserted adverts. */
    val askWithoutAds get() = insertion == Insertion.ASK

    /** A download is scanned: for inserted adverts, or at its scan level. */
    val scans get() = scan >= Scan.AUDIO || insertion == Insertion.DETECT

    /**
     * The settings for one episode: a scan that the user started from the episode's menu has its own level
     * (`EpisodeEntity.scanLevel`). The ad insertion choice stays.
     */
    fun forEpisode(level: Scan?) = if (level == null) this else copy(scan = level)

    /** The scan makes a transcript. */
    val transcribes get() = scan >= Scan.LIGHT
}

/**
 * Reads [AdSettings] as older builds saved them, wherever they are read: the database, the default settings and
 * backups. Older builds wrote a value only when it was not its default.
 * - Before build 12, each show had its own skip switches. A show whose adverts the user chose to hear ("skipAds" off)
 *   gets no scan.
 * - Before build 17, two switches, both on by default: "Request without ad insertion" (`withoutInsertedAds`) and
 *   "Compare two downloads" (`compare`). They become one choice: Ask, unless the request was off.
 * - Builds 17 and 18 saved the choice with Detect as the default, and Off for a show with its scan off. The owner
 *   wants Ask (2026-12-13): a value with a choice but no format ("v") becomes Ask, once.
 * - Before build 21, "Scan for adverts" (`find`) with its search area (`area`) and "Read transcript" (`transcribe`):
 *   off is no scan, no transcript is an audio scan, and the rest is the new default, a light scan.
 * Each value saved now has the format's number ("v", [FORMAT]), so the next read knows it is not from an older build.
 */
@OptIn(ExperimentalSerializationApi::class)
object SavedAdSettings : JsonTransformingSerializer<AdSettings>(AdSettings.generatedSerializer()) {
    /** 2: build 19, with Ask as the default. 3: build 21, with the scan levels. 4: 1.0.5, with the show's own skips. */
    const val FORMAT = 4

    private val OLD_KEYS =
        setOf("find", "area", "firstMinutes", "lastMinutes", "transcribe", "introOutro", "skipAds", "withoutInsertedAds", "compare")

    override fun transformSerialize(element: JsonElement): JsonElement =
        if (element is JsonObject) JsonObject(element + ("v" to JsonPrimitive(FORMAT))) else element

    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonObject) return element
        val format = element["v"]?.jsonPrimitive?.intOrNull ?: 1
        if (format >= FORMAT) return element
        val levels = if (format >= 3) element else levels(element, format)
        // Until 1.0.5, "Off" with "No scan" was how to hear a show's adverts: the old finds did not skip. Since 1.0.5 every
        // find skips by its kind, so such a show gets its own "Do not skip" for adverts, once.
        // Before build 12, a show's own advert skip turned off ("skipAds") was the same choice.
        val heard = element["skipAds"]?.jsonPrimitive?.booleanOrNull == false ||
            levels["insertion"]?.jsonPrimitive?.content == AdSettings.Insertion.OFF.name &&
            levels["scan"]?.jsonPrimitive?.content == AdSettings.Scan.NONE.name
        if (!heard || "skips" in levels) return levels
        return JsonObject(levels + ("skips" to JsonObject(mapOf("adverts" to JsonPrimitive(false)))))
    }

    /** A value of format 1 or 2 with one ad insertion choice and a scan level, as format 3 has them. */
    private fun levels(element: JsonObject, format: Int): JsonObject {
        fun off(key: String) = element[key]?.jsonPrimitive?.booleanOrNull == false
        val played = off("skipAds") || off("find")
        val insertion = when {
            format >= 2 -> element["insertion"]?.jsonPrimitive?.content ?: AdSettings.Insertion.ASK.name
            "insertion" in element || !off("withoutInsertedAds") -> AdSettings.Insertion.ASK.name
            !off("compare") && !played -> AdSettings.Insertion.DETECT.name
            else -> AdSettings.Insertion.OFF.name
        }
        val scan = when {
            played -> AdSettings.Scan.NONE
            off("transcribe") -> AdSettings.Scan.AUDIO
            // "All" was the default, and a default was never saved: no user chose it, so the new default applies.
            else -> AdSettings.Scan.LIGHT
        }
        return JsonObject(
            element.filterKeys { it !in OLD_KEYS } + mapOf("insertion" to JsonPrimitive(insertion), "scan" to JsonPrimitive(scan.name))
        )
    }
}
