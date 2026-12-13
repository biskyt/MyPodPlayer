package com.biskyt.mypodplayer.core.ads

/**
 * Finds adverts that a server put into a download, by comparing it with a second download of the same episode.
 *
 * The two downloads share the show's own audio, in long parts in the same order. The server puts adverts in at
 * breaks, and gives different adverts, or the same adverts in another order, each time. So these parts of the first
 * download are adverts:
 * - a part that the second download does not have;
 * - a short matched part (up to [MAX_UNIT_MS]) with a join on each side, as the same advert in another place.
 *
 * A short part at the very start of both files, or at the very end of both, is the show (a cold open, a sign-off).
 */
object Compare {
    /** Parts shorter than this are joins between parts, not adverts. */
    const val MIN_AD_MS = 6_000L

    /** A matched part up to this long, with a join on each side, is one advert. A longer one is the show. */
    const val MAX_UNIT_MS = 90_000L

    /** An advert break longer than this is not one: the second download is of something else. */
    const val MAX_BREAK_MS = 8 * 60_000L

    /**
     * The adverts in [first] (a whole MP3 download), from [second] (a second download of the file, whole or a part).
     * @param secondFromStart true when [second] starts where the file starts (a whole file, or a first range).
     * @param secondToEnd true when [second] ends where the file ends (a whole file, or a last range).
     */
    fun mp3(first: Mp3Frames.Frames, second: Mp3Frames.Frames, secondFromStart: Boolean, secondToEnd: Boolean): List<Segment> {
        val runs = Aligner(
            aSize = first.size,
            bSize = second.size,
            keyA = { first.hashes[it] },
            keyB = { second.hashes[it] },
            close = { i, j -> first.hashes[i] == second.hashes[j] },
            minRun = MIN_RUN_FRAMES,
            maxMisses = 2,
        ).runs()
        return adverts(runs, first.size, second.size, secondFromStart, secondToEnd, first::timeMs)
    }

    /** As [mp3], for audio fingerprints: used for files that are not MP3, or that the server encodes again. */
    fun fingerprints(first: Fingerprint, second: Fingerprint, secondFromStart: Boolean, secondToEnd: Boolean): List<Segment> {
        val runs = Aligner.fingerprints(first, second, (MIN_RUN_MS / Fingerprint.HOP_MS).toInt(), maxMisses = 4).runs()
        return adverts(runs, first.size, second.size, secondFromStart, secondToEnd, first::timeMs)
    }

    @Suppress("LongParameterList")
    private fun adverts(
        runs: List<Aligner.Run>,
        aSize: Int,
        bSize: Int,
        fromStart: Boolean,
        toEnd: Boolean,
        timeMs: (Int) -> Long,
    ): List<Segment> {
        val parts = gaps(runs, aSize, fromStart, toEnd).map { (from, to) -> timeMs(from) to timeMs(to) }.toMutableList()
        runs.forEachIndexed { k, run ->
            val length = timeMs(run.aEnd) - timeMs(run.a)
            if (length > MAX_UNIT_MS) return@forEachIndexed
            val coldOpen = run.a == 0 && run.b == 0 && fromStart
            val signOff = run.aEnd == aSize && run.b + run.length == bSize && toEnd
            // A run at an open edge of the second download may be cut short by that edge: nothing is known of it.
            val atOpenEdge = (k == 0 && !fromStart) || (k == runs.lastIndex && !toEnd)
            if (!coldOpen && !signOff && !atOpenEdge) parts += timeMs(run.a) to timeMs(run.aEnd)
        }
        // Adverts in one break follow each other: join them, then keep the breaks of an advert's length.
        return Segments.merge(parts.map { (start, end) -> Segment(start, end, SegmentKind.AD, SegmentSource.COMPARE, 0.9f) }, gapMs = 0)
            .filter { it.lengthMs in MIN_AD_MS..MAX_BREAK_MS }
    }

    /**
     * The parts of A between matched runs. A part at the start counts only when both sequences start together, and
     * a part at the end only when both end together: past the second download's ends, nothing is known.
     */
    internal fun gaps(runs: List<Aligner.Run>, aSize: Int, fromStart: Boolean, toEnd: Boolean): List<Pair<Int, Int>> {
        if (runs.isEmpty()) return emptyList()
        val out = mutableListOf<Pair<Int, Int>>()
        if (fromStart && runs.first().a > 0) out += 0 to runs.first().a
        for (k in 1 until runs.size) {
            val gapStart = runs[k - 1].aEnd
            val gapEnd = runs[k].a
            if (gapEnd > gapStart) out += gapStart to gapEnd
        }
        if (toEnd && runs.last().aEnd < aSize) out += runs.last().aEnd to aSize
        return out
    }

    /** About one second of MP3 frames. */
    private const val MIN_RUN_FRAMES = 40
    private const val MIN_RUN_MS = 2_000L
}
