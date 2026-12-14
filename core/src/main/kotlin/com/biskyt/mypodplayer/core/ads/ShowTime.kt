package com.biskyt.mypodplayer.core.ads

/**
 * Moves found parts to a new download of the same episode (the owner, 2026-12-14). With dynamic ad insertion, each
 * download has other inserted adverts, so every part after the first one is at another time in the file. The show's
 * own audio is the same in each copy. So a part's place in the show ("show time") is its time in the file less the
 * inserted adverts before it ([SegmentSource.COMPARE]). A new compare gives the new file's inserted adverts, and the
 * other parts go back into file time with them. So no transcript is needed again.
 */
object ShowTime {
    /**
     * The parts of [old] (with its compare's parts) at their places in a new file whose inserted adverts are
     * [inserted]. A part inside an old inserted advert is left out: the new compare finds that file's own. The new
     * inserted adverts are in the result too.
     */
    fun remap(old: List<Segment>, inserted: List<Segment>): List<Segment> {
        val oldInserted = old.filter { it.source == SegmentSource.COMPARE }.sortedBy { it.startMs }
        val newInserted = inserted.sortedBy { it.startMs }
        val moved = old.filter { it.source != SegmentSource.COMPARE && oldInserted.none { ad -> it.within(ad) } }
            .map { s ->
                val start = toFile(toShow(s.startMs, oldInserted), newInserted)
                s.copy(startMs = start, endMs = start + s.lengthMs)
            }
        return (moved + newInserted).sortedBy { it.startMs }
    }

    /** The show time of [fileMs]: less the inserted adverts that end before it (or the part of one that it is in). */
    fun toShow(fileMs: Long, inserted: List<Segment>): Long =
        fileMs - inserted.sumOf { ad -> (minOf(fileMs, ad.endMs) - ad.startMs).coerceAtLeast(0) }

    /** The file time of [showMs] in a file with [inserted] adverts (in time order): after each one before it in the show. */
    fun toFile(showMs: Long, inserted: List<Segment>): Long {
        var fileMs = showMs
        for (ad in inserted) {
            if (ad.startMs <= fileMs) fileMs += ad.lengthMs else break
        }
        return fileMs
    }

    private fun Segment.within(ad: Segment) = startMs >= ad.startMs && endMs <= ad.endMs
}
