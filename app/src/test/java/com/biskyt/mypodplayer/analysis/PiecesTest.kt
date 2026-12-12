package com.biskyt.mypodplayer.analysis

import org.junit.Assert.assertEquals
import org.junit.Test

class PiecesTest {
    @Test
    fun aLongRangeIsCutIntoPiecesOfTenMinutes() {
        val minute = 60_000L
        assertEquals(listOf(0L..10 * minute, 10 * minute..20 * minute, 20 * minute..25 * minute), pieces(0L..25 * minute))
        assertEquals(listOf(5_000L..9_000L), pieces(5_000L..9_000L))
    }
}
