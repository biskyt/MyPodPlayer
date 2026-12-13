package com.biskyt.mypodplayer.core.ads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFindersTest {
    @Test
    fun readsSrtAndVtt() {
        val srt = "1\n00:00:01,500 --> 00:00:04,000\nHello <i>there</i>\nfriend\n\n2\n01:02:03,000 --> 01:02:04,250\nBye\n"
        assertEquals(
            listOf(Cue(1_500, 4_000, "Hello there friend"), Cue(3_723_000, 3_724_250, "Bye")),
            Transcript.parse(srt, "application/srt"),
        )
        val vtt = "WEBVTT\n\n00:05.000 --> 00:06.000\nShort time\n"
        assertEquals(listOf(Cue(5_000, 6_000, "Short time")), Transcript.parse(vtt, "text/vtt"))
    }

    @Test
    fun joinsOneWordJsonSegments() {
        val body = """{"segments":[{"startTime":0,"endTime":0.4,"body":"Hello"},{"startTime":0.4,"endTime":0.9,"body":"world."},
            {"startTime":1.0,"endTime":1.5,"body":"Next"}]}"""
        assertEquals(listOf(Cue(0, 900, "Hello world."), Cue(1_000, 1_500, "Next")), Transcript.parseJson(body))
    }

    @Test
    fun findsASponsorRead() {
        val cues = listOf(
            Cue(0, 60_000, "So that was the history of the thing."),
            Cue(60_000, 66_000, "This episode is brought to you by Acme mattresses."),
            Cue(66_000, 80_000, "They are great, I sleep on one every night."),
            Cue(80_000, 92_000, "Go to acme dot com slash pod and use code POD for 20 percent off."),
            Cue(92_000, 96_000, "Anyway, back to the show."),
            Cue(96_000, 200_000, "Where we talk about history and more history."),
        )
        val found = SponsorFinder.find(cues)
        assertEquals(listOf(Segment(60_000, 92_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT, 0.9f)), found)
    }

    @Test
    fun aMentionWithNoOfferIsNotAnAdvert() {
        val cues = listOf(Cue(0, 5_000, "Today's sponsor of the war was the king of France."), Cue(5_000, 60_000, "He paid for ships."))
        assertTrue(SponsorFinder.find(cues).isEmpty())
    }

    @Test
    fun chaptersMarkAdverts() {
        val body = """{"version":"1.2.0","chapters":[{"startTime":0,"title":"Intro"},{"startTime":60.5,"title":"Ad Break"},
            {"startTime":150,"title":"Main"},{"startTime":900,"title":"Our sponsors"}]}"""
        val chapters = Chapters.parseJson(body)
        assertEquals(
            listOf(
                Segment(60_500, 150_000, SegmentKind.AD, SegmentSource.CHAPTERS, 0.95f),
                Segment(900_000, 1_000_000, SegmentKind.SPONSOR, SegmentSource.CHAPTERS, 0.95f),
            ),
            Chapters.adSegments(chapters, 1_000_000),
        )
    }

    @Test
    fun readsId3Chapters() {
        fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val title = byteArrayOf(3) + "Sponsor".toByteArray()
        val tit2 = "TIT2".toByteArray() + be(title.size) + byteArrayOf(0, 0) + title
        val chapBody = "ch1".toByteArray() + byteArrayOf(0) + be(5_000) + be(35_000) + be(-1) + be(-1) + tit2
        val chap = "CHAP".toByteArray() + be(chapBody.size) + byteArrayOf(0, 0) + chapBody
        val size = chap.size
        val header = "ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, (size shr 7).toByte(), (size and 0x7f).toByte())
        val tag = header + chap
        assertEquals(listOf(Chapter(5_000, "Sponsor", 35_000)), Chapters.parseId3(tag + ByteArray(20)))
    }

    @Test
    fun mergeJoinsNearbyPartsAndAdvertsWin() {
        val merged = Segments.merge(
            listOf(
                Segment(0, 10_000, SegmentKind.AD, SegmentSource.COMPARE),
                Segment(11_000, 20_000, SegmentKind.AD, SegmentSource.COMPARE),
                Segment(15_000, 40_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT, 0.7f),
            ),
        )
        assertEquals(
            listOf(
                Segment(0, 20_000, SegmentKind.AD, SegmentSource.COMPARE),
                Segment(20_000, 40_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT, 0.7f),
            ),
            merged,
        )
        assertEquals(merged[1], Segments.skipAt(merged, 25_000, setOf(SegmentKind.SPONSOR)))
        assertEquals(null, Segments.skipAt(merged, 39_500, setOf(SegmentKind.SPONSOR)))
    }

    @Test
    fun edgesSearchArea() {
        assertEquals(listOf(0L..600_000L, 3_000_000L..3_600_000L), SearchArea(10, 10).ranges(3_600_000))
        assertEquals(listOf(0L..900_000L), SearchArea(10, 10).ranges(900_000))
    }
}

class ResamplerTest {
    @Test
    fun stereoToMonoAtALowerRate() {
        val r = Resampler(16_000, 2, 8_000)
        // Two frames make one output sample: the mean of the left and right channels, then of the two frames.
        val out = mutableListOf<Short>()
        r.add(shortArrayOf(100, 300, 500, 700, 10, 10, 30, 30), 4) { pcm, n -> out += pcm.take(n) }
        assertEquals(listOf<Short>(400, 20), out)
    }

    @Test
    fun aRateThatDoesNotDivideKeepsItsLength() {
        val r = Resampler(44_100, 1, 8_000)
        var total = 0
        repeat(10) { r.add(ShortArray(4_410), 4_410) { _, n -> total += n } }
        assertTrue(total in 7_999..8_000)
    }
}

class AdInsertionCheckTest {
    @Test
    fun verdicts() {
        // The owner's Acast podcast, 2026-12-12: the app's request varied, the other one gave the same smaller file.
        assertEquals(
            AdInsertionCheck.Verdict.BLOCKED,
            AdInsertionCheck.verdict(listOf(77_066_198, 76_152_776), listOf(68_548_547, 68_548_547)),
        )
        assertEquals(AdInsertionCheck.Verdict.INSERTED_BOTH_WAYS, AdInsertionCheck.verdict(listOf(5, 6), listOf(7, 8)))
        assertEquals(AdInsertionCheck.Verdict.NONE_FOUND, AdInsertionCheck.verdict(listOf(9, 9), listOf(9, 9)))
        // Another file for each request, but no change between requests: no inserted adverts.
        assertEquals(AdInsertionCheck.Verdict.NONE_FOUND, AdInsertionCheck.verdict(listOf(1_000, 1_000), listOf(1_200, 1_200)))
        assertEquals(AdInsertionCheck.Verdict.NONE_FOUND, AdInsertionCheck.verdict(listOf(1_200, 1_200), listOf(1_000, 1_000)))
        assertEquals(AdInsertionCheck.Verdict.UNKNOWN, AdInsertionCheck.verdict(listOf(0, 9), listOf(9, 9)))
        // A failed request (0) does not count. A host that refuses every request without adverts can only be compared.
        assertEquals(AdInsertionCheck.Verdict.INSERTED_BOTH_WAYS, AdInsertionCheck.verdict(listOf(5, 0, 6), listOf(0, 0, 0)))
        assertEquals(AdInsertionCheck.Verdict.NONE_FOUND, AdInsertionCheck.verdict(listOf(9, 9, 9), listOf(0, 0, 0)))
        assertEquals(AdInsertionCheck.Verdict.BLOCKED, AdInsertionCheck.verdict(listOf(7, 8, 9), listOf(5, 0, 5)))
    }
}

class TranscriptVttTest {
    @org.junit.Test
    fun aKeptTranscriptReadsBackAsTheSameCues() {
        val cues = listOf(Cue(0, 2_500, "Hello there."), Cue(3_723_004, 3_725_000, "This episode is brought to you by Acme."))
        val vtt = Transcript.toVtt(cues)
        org.junit.Assert.assertTrue(vtt.startsWith("WEBVTT"))
        org.junit.Assert.assertTrue("01:02:03.004 --> 01:02:05.000" in vtt)
        org.junit.Assert.assertEquals(cues, Transcript.parseTimed(vtt))
    }
}
