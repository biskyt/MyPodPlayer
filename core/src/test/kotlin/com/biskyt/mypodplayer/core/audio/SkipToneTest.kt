package com.biskyt.mypodplayer.core.audio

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
}
