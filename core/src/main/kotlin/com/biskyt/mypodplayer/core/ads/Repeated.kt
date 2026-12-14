package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable

/**
 * Finds audio that a show uses in many episodes: its theme tune at the start and end, and adverts that it plays in
 * each episode. This is worked out once for each show, from two episodes. After that, each new episode only needs a
 * search for the saved clips ([findClips]), which is much less work.
 */
object Repeated {
    /** A piece of audio that the show uses again, with the kind of part it is. */
    @Serializable
    data class Clip(val kind: SegmentKind, val values: IntArray) {
        override fun equals(other: Any?) = other is Clip && kind == other.kind && values.contentEquals(other.values)

        override fun hashCode() = 31 * kind.hashCode() + values.contentHashCode()
    }

    const val MIN_CLIP_MS = 4_000L
    const val MAX_INTRO_MS = 3 * 60_000L

    /** How far from the start an intro can begin, or from the end an outro can end. */
    const val EDGE_MS = 5 * 60_000L

    /**
     * The intro and outro clips that both episodes have. Give the fingerprint of each episode's start
     * ([EDGE_MS] or more) and end. Each list is empty or holds one clip.
     */
    fun learn(startA: Fingerprint, startB: Fingerprint, endA: Fingerprint, endB: Fingerprint): List<Clip> {
        val intro = shared(startA, startB).firstOrNull { run -> startA.timeMs(run.a) <= EDGE_MS }
        val outro = shared(endA, endB).lastOrNull { run -> endA.timeMs(endA.size - run.aEnd) <= EDGE_MS }
        return listOfNotNull(
            intro?.let { Clip(SegmentKind.INTRO, startA.values.copyOfRange(it.a, it.aEnd)) },
            outro?.let { Clip(SegmentKind.OUTRO, endA.values.copyOfRange(it.a, it.aEnd)) },
        )
    }

    /** The parts of [episode] that sound like one of the [clips]: at least 70% of a clip, in order. */
    fun findClips(episode: Fingerprint, clips: List<Clip>, offsetMs: Long = 0): List<Segment> = clips.flatMap { clip ->
        val clipPrint = Fingerprint(clip.values)
        val runs = shared(episode, clipPrint)
        // A clip can be found as a few runs, where the sound over it differs a little. Join runs that follow each other.
        val groups = mutableListOf<MutableList<Aligner.Run>>()
        for (run in runs) {
            val last = groups.lastOrNull()?.last()
            if (last != null &&
                run.b >= last.b &&
                run.a - last.aEnd < clip.values.size / 2
            ) {
                groups.last() += run
            } else {
                groups += mutableListOf(run)
            }
        }
        groups.mapNotNull { group ->
            val covered = group.sumOf { it.length }
            if (covered < clip.values.size * FOUND_SHARE) return@mapNotNull null
            Segment(
                startMs = offsetMs + episode.timeMs(group.first().a - group.first().b),
                endMs = offsetMs + episode.timeMs(group.last().aEnd + (clip.values.size - group.last().b - group.last().length)),
                kind = clip.kind,
                source = SegmentSource.REPEATED,
                confidence = (covered.toFloat() / clip.values.size).coerceAtMost(1f),
            ).let { it.copy(startMs = maxOf(offsetMs, it.startMs)) }
        }
    }

    private fun shared(a: Fingerprint, b: Fingerprint) =
        Aligner.fingerprints(a, b, (MIN_CLIP_MS / Fingerprint.HOP_MS).toInt(), maxMisses = 6)
            .runs().filter { it.length * Fingerprint.HOP_MS <= MAX_INTRO_MS }

    private const val FOUND_SHARE = 0.7
}
