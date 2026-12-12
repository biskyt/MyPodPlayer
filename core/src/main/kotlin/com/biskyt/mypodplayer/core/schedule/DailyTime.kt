package com.biskyt.mypodplayer.core.schedule

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The time of the daily check for new episodes, such as 02:00. */
data class DailyTime(val hour: Int = 2, val minute: Int = 0) {
    init {
        require(hour in 0..23 && minute in 0..59) { "Not a time of day: $hour:$minute" }
    }

    /** The next time after [nowMs] at this time of day in [zone]. A time that a clock change skips moves later. */
    fun nextAfter(nowMs: Long, zone: ZoneId): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)
        var next = now.with(LocalTime.of(hour, minute))
        if (!next.isAfter(now)) next = next.plusDays(1).with(LocalTime.of(hour, minute))
        return next.toInstant().toEpochMilli()
    }

    override fun toString() = "%02d:%02d".format(hour, minute)
}
