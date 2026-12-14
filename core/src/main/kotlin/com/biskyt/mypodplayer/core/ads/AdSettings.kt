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
 * A show's settings for adverts (the owner, 2026-12-13): first what the download does about inserted adverts
 * ([insertion]), then how much of each download is scanned ([scan]). What the player skips is one choice for the whole
 * app ([Skips]): to play a show's adverts, choose "Off" for both.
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
     * (`EpisodeEntity.scanLevel`), for that scan and for the skips of what it found. The ad insertion choice stays.
     */
    fun forEpisode(level: Scan?) = if (level == null) this else copy(scan = level)

    /** The scan makes a transcript. */
    val transcribes get() = scan >= Scan.LIGHT

    /**
     * The found parts that the player can skip: the compare's only with [Insertion.DETECT], the transcript's only with
     * a light or full scan, and the chapters' and the intro and outro's from the audio scan up. A part that the user
     * marked always. So a choice turned down stops the skips of the parts that it found before.
     */
    fun skippable(segments: List<Segment>) = segments.filter {
        when (it.source) {
            SegmentSource.COMPARE -> insertion == Insertion.DETECT
            SegmentSource.TRANSCRIPT -> transcribes
            SegmentSource.USER -> true
            SegmentSource.CHAPTERS, SegmentSource.REPEATED -> scan >= Scan.AUDIO
        }
    }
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
    /** 2: build 19, with Ask as the default. 3: build 21, with the scan levels. */
    const val FORMAT = 3

    private val OLD_KEYS =
        setOf("find", "area", "firstMinutes", "lastMinutes", "transcribe", "introOutro", "skipAds", "withoutInsertedAds", "compare")

    override fun transformSerialize(element: JsonElement): JsonElement =
        if (element is JsonObject) JsonObject(element + ("v" to JsonPrimitive(FORMAT))) else element

    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonObject) return element
        val format = element["v"]?.jsonPrimitive?.intOrNull ?: 1
        if (format >= FORMAT) return element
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
