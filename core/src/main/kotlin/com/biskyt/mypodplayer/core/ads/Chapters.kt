package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A chapter of an episode: from the feed's chapters file or from the file's own ID3 tag. */
@Serializable
data class Chapter(val startMs: Long, val title: String, val endMs: Long? = null)

object Chapters {
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads a Podcasting 2.0 chapters file (JSON, times in seconds). */
    fun parseJson(body: String): List<Chapter> = json.decodeFromString<ChaptersFile>(body).chapters
        .filter { it.toc != false }
        .map { Chapter((it.startTime * 1000).toLong(), it.title.orEmpty().trim(), it.endTime?.let { e -> (e * 1000).toLong() }) }
        .sortedBy { it.startMs }

    /** Reads the chapters (`CHAP` frames) of an ID3v2.3 or ID3v2.4 tag at the start of [data]. */
    @Suppress("ReturnCount")
    fun parseId3(data: ByteArray): List<Chapter> {
        val size = Id3.tagSize(data)
        val version = data.getOrNull(3)?.toInt()
        if (size == 0 || (version != 3 && version != 4)) return emptyList()
        val tagEnd = size.coerceAtMost(data.size)
        val out = mutableListOf<Chapter>()
        var pos = 10
        // Frames follow each other until the padding (zero bytes) or a frame that does not fit.
        while (pos + 10 <= tagEnd && data[pos] != 0.toByte()) {
            val id = String(data, pos, 4, Charsets.ISO_8859_1)
            val size = if (version == 4) Id3.syncsafe(data, pos + 4) else int(data, pos + 4)
            val body = pos + 10
            if (size <= 0 || body + size > tagEnd) break
            if (id == "CHAP") readChap(data, body, body + size, version)?.let(out::add)
            pos = body + size
        }
        return out.sortedBy { it.startMs }
    }

    private fun readChap(data: ByteArray, from: Int, to: Int, version: Int): Chapter? {
        var pos = from
        while (pos < to && data[pos] != 0.toByte()) pos++
        pos++
        if (pos + 16 > to) return null
        val start = int(data, pos).toLong() and 0xffffffffL
        val end = int(data, pos + 4).toLong() and 0xffffffffL
        pos += 16
        var title = ""
        while (pos + 10 <= to) {
            val id = String(data, pos, 4, Charsets.ISO_8859_1)
            val size = if (version == 4) Id3.syncsafe(data, pos + 4) else int(data, pos + 4)
            if (size <= 0 || pos + 10 + size > to) break
            if (id == "TIT2") title = text(data, pos + 10, size)
            pos += 10 + size
        }
        return Chapter(start, title, end.takeIf { it in (start + 1) until 0xffffffffL })
    }

    private fun text(data: ByteArray, from: Int, size: Int): String {
        val charset = when (data[from].toInt()) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return String(data, from + 1, size - 1, charset).trimEnd('\u0000').trim()
    }

    private fun int(d: ByteArray, p: Int) =
        (d[p].toInt() and 0xff shl 24) or (d[p + 1].toInt() and 0xff shl 16) or (d[p + 2].toInt() and 0xff shl 8) or
            (d[p + 3].toInt() and 0xff)

    private val adTitle = Regex(
        "\\b(ads?|advert|adverts|advertisement|advertising|sponsors?|sponsored|sponsorship|promo|promotion|commercials?|" +
            "ad break|mid-?roll|pre-?roll|post-?roll|a word from)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** The chapters whose titles say they are adverts or sponsor messages. */
    fun adSegments(chapters: List<Chapter>, durationMs: Long): List<Segment> = chapters.mapIndexedNotNull { i, chapter ->
        if (!adTitle.containsMatchIn(chapter.title)) return@mapIndexedNotNull null
        val end = chapter.endMs ?: chapters.getOrNull(i + 1)?.startMs ?: durationMs
        val kind = if (chapter.title.contains("sponsor", ignoreCase = true)) SegmentKind.SPONSOR else SegmentKind.AD
        Segment(chapter.startMs, end, kind, SegmentSource.CHAPTERS, confidence = 0.95f).takeIf { it.lengthMs > 0 }
    }

    @Serializable
    private data class ChaptersFile(val chapters: List<JsonChapter> = emptyList())

    @Serializable
    private data class JsonChapter(val startTime: Double, val title: String? = null, val endTime: Double? = null, val toc: Boolean? = null)
}
