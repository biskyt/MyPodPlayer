package com.biskyt.mypodplayer.core.ads

/**
 * The parts that a light scan transcribes (the owner, 2026-12-13): the first and last [EDGE_MS], [PAD_MS] round each
 * stretch of music, and round each part that the compare found. On the 22 test episodes this held 90% of the adverts
 * (74% with no compare), in 39% of the audio.
 */
object LightScan {
    const val EDGE_MS = 5 * 60_000L
    const val PAD_MS = 120_000L

    /**
     * A window of this much with at least [MUSIC_S] seconds of music is a music area. The limit was 5 s until 1.1.8:
     * with the thinner music map ([MusicMap.Builder]), some adverts' areas fell under it, and 4 s kept them.
     */
    private const val WINDOW_MS = 30_000L
    private const val MUSIC_S = 4

    fun ranges(durationMs: Long, music: MusicMap?, found: List<Segment>): List<LongRange> {
        val wanted = ArrayList<LongRange>()
        wanted += 0L..minOf(EDGE_MS, durationMs)
        wanted += maxOf(0L, durationMs - EDGE_MS)..durationMs
        if (music != null) {
            var at = 0L
            while (at < durationMs) {
                if (music.seconds(at, at + WINDOW_MS) >= MUSIC_S) wanted += (at - PAD_MS)..(at + WINDOW_MS + PAD_MS)
                at += WINDOW_MS
            }
        }
        for (s in found) wanted += (s.startMs - PAD_MS)..(s.endMs + PAD_MS)
        return wanted.map { maxOf(0L, it.first)..minOf(durationMs, it.last) }.merged()
    }
}

/** The ranges, sorted, with the ones that overlap joined, and empty ones left out. */
fun List<LongRange>.merged(): List<LongRange> {
    val out = ArrayList<LongRange>()
    for (r in filter { it.last > it.first }.sortedBy { it.first }) {
        val last = out.lastOrNull()
        if (last != null && r.first <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, r.last) else out += r
    }
    return out
}
