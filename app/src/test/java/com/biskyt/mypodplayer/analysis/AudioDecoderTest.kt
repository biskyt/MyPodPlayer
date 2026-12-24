package com.biskyt.mypodplayer.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The decoder gets many MP3 frames in one buffer (1.1.7), so a decoded buffer is seconds long, and the ends of the
 * wanted part are inside buffers.
 */
class AudioDecoderTest {
    private fun span(fromMs: Long, toMs: Long) = AudioDecoder.Span(fromMs * 1000, toMs * 1000)

    @Test
    fun aBufferInsideThePartIsAllWanted() {
        assertEquals(0 until 44_100, AudioDecoder.inSpan(2_000_000, 44_100, 44_100, span(1_000, 10_000)))
    }

    @Test
    fun aBufferOverThePartsStartGivesOnlyItsFramesFromTheStart() {
        // The buffer starts at 1 s, and the part at 1.5 s: half of a second's frames are before it.
        assertEquals(500 until 1_000, AudioDecoder.inSpan(1_000_000, 1_000, 1_000, span(1_500, 10_000)))
    }

    @Test
    fun aBufferOverThePartsEndGivesOnlyItsFramesToTheEnd() {
        // Frame 250 is at 1.25 s, the part's end: it is the last one wanted.
        assertEquals(0..250, AudioDecoder.inSpan(1_000_000, 1_000, 1_000, span(0, 1_250)))
    }

    @Test
    fun aBufferOutsideThePartGivesNothing() {
        assertEquals(true, AudioDecoder.inSpan(1_000_000, 1_000, 1_000, span(3_000, 4_000)).isEmpty())
        assertEquals(true, AudioDecoder.inSpan(5_000_000, 1_000, 1_000, span(3_000, 4_000)).isEmpty())
    }

    @Test
    fun aPartShorterThanABufferIsCutAtBothEnds() {
        assertEquals(100..200, AudioDecoder.inSpan(0, 1_000, 1_000, span(100, 200)))
    }

    @Test
    fun aDecodeThatStartsAgainLeavesOutWhatWasGiven() {
        // The quick way gave 5 samples and then failed: the usual way decodes from the start, and gives the rest.
        val got = mutableListOf<Short>()
        val rest = AudioDecoder.after(5) { pcm, count -> got += pcm.take(count) }
        rest(shortArrayOf(0, 1, 2), 3)
        rest(shortArrayOf(3, 4, 5, 6), 4)
        rest(shortArrayOf(7, 8), 2)
        assertEquals(listOf<Short>(5, 6, 7, 8), got)
        // With nothing given, all of it comes.
        val all = mutableListOf<Short>()
        AudioDecoder.after(0) { pcm, count -> all += pcm.take(count) }(shortArrayOf(1, 2), 2)
        assertEquals(listOf<Short>(1, 2), all)
    }

    @Test
    fun framesOfAnotherRateOrChannelCountAreAnotherKind() {
        // Headers of real frames: FF FB 90 xx is MPEG 1 layer 3, 128 kbit/s, 44.1 kHz.
        fun kind(second: Int, third: Int, fourth: Int) = AudioDecoder.mp3Kind(second.toByte(), third.toByte(), fourth.toByte())
        val stereo = kind(0xFB, 0x90, 0x00)
        // Joint stereo and another bit rate decode to the same form.
        assertEquals(stereo, kind(0xFB, 0x90, 0x64))
        assertEquals(stereo, kind(0xFB, 0xB0, 0x00))
        // The padding bit and the protection bit change nothing.
        assertEquals(stereo, kind(0xFA, 0x92, 0x00))
        // Mono, 48 kHz and MPEG 2 are other kinds.
        assertEquals(false, stereo == kind(0xFB, 0x90, 0xC0))
        assertEquals(false, stereo == kind(0xFB, 0x94, 0x00))
        assertEquals(false, stereo == kind(0xF3, 0x90, 0x00))
    }

    @Test
    fun aDecoderThatDropsSoundIsFound() {
        val tenMinutes = 600_000_000L
        // The lab's test on the Fold 6: all the sound with 64 frames in a buffer, and 14% of it with 500.
        assertEquals(false, AudioDecoder.lostSound(tenMinutes, tenMinutes))
        assertEquals(true, AudioDecoder.lostSound(tenMinutes, tenMinutes * 14 / 100))
        // A little less is the last frame and the decoder's own delay, not lost sound.
        assertEquals(false, AudioDecoder.lostSound(tenMinutes, tenMinutes - 100_000))
        // A very short part is not judged.
        assertEquals(false, AudioDecoder.lostSound(2_000_000, 0))
    }
}
