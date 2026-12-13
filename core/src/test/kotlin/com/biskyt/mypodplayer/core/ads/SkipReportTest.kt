package com.biskyt.mypodplayer.core.ads

import com.biskyt.mypodplayer.core.ads.SkipReport.Kind
import com.biskyt.mypodplayer.core.ads.SkipReport.Move
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipReportTest {
    private val advert = Segment(60_000, 120_000, SegmentKind.AD, SegmentSource.COMPARE, 0.9f)

    @Test
    fun joinsPressesOfOneButtonCloseTogether() {
        val first = Move(Kind.SKIP_FORWARD, 0, 30_000)
        assertTrue(SkipReport.joins(first, 1_000, Move(Kind.SKIP_FORWARD, 30_500, 60_500), 3_000))
        // Too late, another button, or a move from somewhere else.
        assertFalse(SkipReport.joins(first, 1_000, Move(Kind.SKIP_FORWARD, 30_500, 60_500), 6_000))
        assertFalse(SkipReport.joins(first, 1_000, Move(Kind.SKIP_BACK, 30_000, 20_000), 2_000))
        assertFalse(SkipReport.joins(first, 1_000, Move(Kind.SKIP_FORWARD, 200_000, 230_000), 2_000))
        assertFalse(SkipReport.joins(Move(Kind.SEEK, 0, 9_000), 1_000, Move(Kind.SEEK, 9_000, 20_000), 2_000))
    }

    @Test
    fun anEntryHasTheFoundPartsAndTheWordsRoundTheMove() {
        val episode = SkipReport.Episode(7, "A show", "Episode 1", 3_600_000, "done", "Scan for adverts: all.")
        val far = Segment(3_000_000, 3_060_000, SegmentKind.OUTRO, SegmentSource.REPEATED)
        val cues = listOf(
            Cue(150_000, 160_000, "far before"),
            Cue(185_000, 195_000, "this episode is brought to you by"),
            Cue(205_000, 215_000, "use the code pod"),
            Cue(300_000, 310_000, "back to the show"),
            Cue(900_000, 910_000, "much later"),
        )
        val text = SkipReport.entry(
            "13 Dec 10:00:00",
            episode,
            Move(Kind.SKIP_FORWARD, 200_000, 290_000, count = 3),
            listOf(advert, far),
            cues
        )
        assertTrue(text, text.startsWith("=== 13 Dec 10:00:00 · Skip forward button ×3: 3:20 → 4:50 (+90 s)"))
        assertTrue(text, "ad 1:00–2:00 (60 s, compare, 0.90)" in text)
        assertFalse(text, "outro" in text)
        assertTrue(text, "this episode is brought to you by" in text && "back to the show" in text)
        assertFalse(text, "far before" in text || "much later" in text)
        // The marks come in their places among the words.
        assertTrue(text, text.indexOf("<< FROM 3:20") in text.indexOf("brought to you")..text.indexOf("use the code"))
        assertTrue(text, text.indexOf(">> TO 4:50") in text.indexOf("use the code")..text.indexOf("back to the show"))
    }

    @Test
    fun saysWhenThereAreNoWords() {
        val episode = SkipReport.Episode(7, "A show", "Episode 1", 3_600_000, "none", "Scan for adverts: off.")
        val move = Move(Kind.SEEK, 0, 60_000)
        assertTrue("Transcript: none kept" in SkipReport.entry("t", episode, move, emptyList(), null))
        assertTrue("outside the scanned parts" in SkipReport.entry("t", episode, move, emptyList(), listOf(Cue(900_000, 910_000, "x"))))
    }
}
