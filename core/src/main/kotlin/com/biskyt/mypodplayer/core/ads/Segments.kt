package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable

/** What a marked part of an episode is. Each kind has its own skip setting. */
enum class SegmentKind {
    /** An advert that the host's server put into the file (dynamic ad insertion). */
    AD,

    /** A sponsor message that the hosts read themselves, recorded with the show. */
    SPONSOR,
    INTRO,
    OUTRO,
}

/** How the app found a segment. */
enum class SegmentSource {
    /** Two downloads of the same episode were compared, and this part was in only one of them. */
    COMPARE,

    /** The feed's chapters or the file's ID3 chapters mark this part as an advert. */
    CHAPTERS,

    /** The words of the transcript sound like an advert or a sponsor message. */
    TRANSCRIPT,

    /** The same audio is in other episodes of the show (a theme tune, or an advert that the show uses again). */
    REPEATED,

    /** The user marked it. */
    USER,
}

@Serializable
data class Segment(
    val startMs: Long,
    val endMs: Long,
    val kind: SegmentKind,
    val source: SegmentSource,
    /** From 0 to 1: how sure the finder is. */
    val confidence: Float = 1f,
) {
    val lengthMs get() = endMs - startMs

    fun overlaps(other: Segment) = startMs < other.endMs && other.startMs < endMs
}

/** The parts of an episode where the finders look, to keep their work small. */
data class SearchArea(val firstMinutes: Int? = null, val lastMinutes: Int? = null) {
    val whole get() = firstMinutes == null && lastMinutes == null

    /** The parts to search, in milliseconds. A whole search is one part from 0 to [durationMs]. */
    fun ranges(durationMs: Long): List<LongRange> {
        if (whole) return listOf(0L..durationMs)
        val out = mutableListOf<LongRange>()
        firstMinutes?.let { out += 0L..minOf(durationMs, it * MINUTE) }
        lastMinutes?.let { out += maxOf(0L, durationMs - it * MINUTE)..durationMs }
        return merge(out)
    }

    fun contains(segment: Segment, durationMs: Long) = ranges(durationMs).any { segment.startMs < it.last && it.first < segment.endMs }

    private fun merge(ranges: List<LongRange>): List<LongRange> {
        val sorted = ranges.sortedBy { it.first }
        val out = mutableListOf<LongRange>()
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, r.last) else out += r
        }
        return out
    }

    companion object {
        const val MINUTE = 60_000L
    }
}

object Segments {
    /**
     * Joins segments of the same kind that overlap or are less than [gapMs] apart. Where kinds overlap, an advert wins
     * over a sponsor message, and both win over an intro or outro. The result is in time order and has no overlaps.
     */
    fun merge(segments: List<Segment>, gapMs: Long = 2_000): List<Segment> {
        val byKind = segments.filter { it.endMs > it.startMs }.groupBy { it.kind }.mapValues { (_, list) ->
            val out = mutableListOf<Segment>()
            for (s in list.sortedBy { it.startMs }) {
                val last = out.lastOrNull()
                if (last != null && s.startMs <= last.endMs + gapMs) {
                    out[out.lastIndex] = last.copy(
                        endMs = maxOf(last.endMs, s.endMs),
                        confidence = maxOf(last.confidence, s.confidence),
                        source = if (last.confidence >= s.confidence) last.source else s.source,
                    )
                } else {
                    out += s
                }
            }
            out
        }
        var result = listOf<Segment>()
        for (kind in listOf(SegmentKind.AD, SegmentKind.SPONSOR, SegmentKind.INTRO, SegmentKind.OUTRO)) {
            for (s in byKind[kind].orEmpty()) result = result + cut(s, result)
        }
        return result.sortedBy { it.startMs }
    }

    /** The parts of [segment] that no segment in [taken] covers. */
    private fun cut(segment: Segment, taken: List<Segment>): List<Segment> {
        var parts = listOf(segment)
        for (t in taken) {
            parts = parts.flatMap { p ->
                if (!p.overlaps(t)) {
                    listOf(p)
                } else {
                    listOfNotNull(
                        p.copy(endMs = t.startMs).takeIf { it.lengthMs >= MIN_PART_MS },
                        p.copy(startMs = t.endMs).takeIf { it.lengthMs >= MIN_PART_MS },
                    )
                }
            }
        }
        return parts
    }

    /**
     * The segment to skip at [positionMs], if any: one of the [kinds] that holds the position, with more than
     * [minLeftMs] of it still to play. Skipping a segment that ends almost at once only makes the sound jump.
     */
    fun skipAt(segments: List<Segment>, positionMs: Long, kinds: Set<SegmentKind>, minLeftMs: Long = 1_000): Segment? =
        segments.firstOrNull { it.kind in kinds && positionMs >= it.startMs && positionMs < it.endMs - minLeftMs }

    private const val MIN_PART_MS = 3_000L
}
