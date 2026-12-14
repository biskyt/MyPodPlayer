package com.biskyt.mypodplayer.core.audio

import com.biskyt.mypodplayer.core.ads.SegmentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipToneTest {
    @Test
    fun theToneIsShortQuietAndFades() {
        val pcm = SkipTone.pcm(44_100)
        assertEquals(44_100 * SkipTone.MS / 1000, pcm.size)
        // Never louder than the set level, and silent at both ends (no click).
        assertTrue(pcm.maxOf { kotlin.math.abs(it.toInt()) } <= (SkipTone.LEVEL * Short.MAX_VALUE).toInt())
        assertEquals(0, pcm.first().toInt())
        assertTrue(kotlin.math.abs(pcm.last().toInt()) < 50)
    }

    @Test
    fun theBeepsTellWhatWasSkipped() {
        assertEquals(1, SkipTone.beeps(SegmentKind.INTRO))
        assertEquals(1, SkipTone.beeps(SegmentKind.OUTRO))
        assertEquals(2, SkipTone.beeps(SegmentKind.AD))
        assertEquals(3, SkipTone.beeps(SegmentKind.SPONSOR))
        val beep = 44_100 * SkipTone.MS / 1000
        val gap = 44_100 * SkipTone.GAP_MS / 1000
        assertEquals(3 * beep + 2 * gap, SkipTone.pcm(44_100, 3).size)
        // Silence between the beeps.
        assertEquals(0, SkipTone.pcm(44_100, 2)[beep + gap / 2].toInt())
    }
}
