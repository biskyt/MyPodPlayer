package com.biskyt.mypodplayer.core.ads

import org.junit.Assert.assertEquals
import org.junit.Test

class ShowTimeTest {
    private fun ad(start: Int, end: Int) = Segment(start * 1000L, end * 1000L, SegmentKind.AD, SegmentSource.COMPARE)
    private fun part(start: Int, end: Int, kind: SegmentKind, source: SegmentSource = SegmentSource.TRANSCRIPT) =
        Segment(start * 1000L, end * 1000L, kind, source)

    /**
     * The old copy had a 60 s advert at 0 and a 30 s one at 600 s. The new copy has a 90 s advert at 0 and none in the
     * middle. A sponsor read at 900 s in the old file (810 s of show) is at 900 s in the new one; the intro at 60 s (the
     * show's start) is at 90 s.
     */
    @Test
    fun partsMoveWithTheInsertedAdverts() {
        val old =
            listOf(ad(0, 60), part(60, 75, SegmentKind.INTRO, SegmentSource.REPEATED), ad(600, 630), part(900, 960, SegmentKind.SPONSOR))
        val moved = ShowTime.remap(old, listOf(ad(0, 90)))
        assertEquals(
            listOf(ad(0, 90), part(90, 105, SegmentKind.INTRO, SegmentSource.REPEATED), part(900, 960, SegmentKind.SPONSOR)),
            moved
        )
    }

    /** A part that the old scan found inside an inserted advert goes: the new compare finds the new file's own. */
    @Test
    fun aPartInsideAnOldInsertedAdvertGoes() {
        val old = listOf(ad(100, 160), part(110, 150, SegmentKind.AD))
        assertEquals(listOf(ad(300, 330)), ShowTime.remap(old, listOf(ad(300, 330))))
    }

    /** With no inserted adverts in either copy, every part stays where it is, also the user's own marks. */
    @Test
    fun noInsertedAdvertsChangesNothing() {
        val old = listOf(part(10, 20, SegmentKind.OUTRO, SegmentSource.USER))
        assertEquals(old, ShowTime.remap(old, emptyList()))
        assertEquals(500_000L, ShowTime.toFile(ShowTime.toShow(500_000, emptyList()), emptyList()))
    }
}
