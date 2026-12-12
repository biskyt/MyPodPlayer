package com.biskyt.mypodplayer.core.schedule

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyTimeTest {
    private val london = ZoneId.of("Europe/London")

    private fun at(text: String) = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun laterTodayOrTomorrow() {
        assertEquals(at("2026-12-12T02:00Z[Europe/London]"), DailyTime(2, 0).nextAfter(at("2026-12-12T01:00Z[Europe/London]"), london))
        assertEquals(at("2026-12-13T02:00Z[Europe/London]"), DailyTime(2, 0).nextAfter(at("2026-12-12T02:00Z[Europe/London]"), london))
    }

    @Test
    fun aSkippedTimeMovesLater() {
        // 29 March 2026: the clocks go from 01:00 to 02:00 in London, so 01:30 does not exist.
        val next = DailyTime(1, 30).nextAfter(at("2026-03-29T00:00Z[Europe/London]"), london)
        assertEquals(at("2026-03-29T02:30+01:00[Europe/London]"), next)
    }
}
