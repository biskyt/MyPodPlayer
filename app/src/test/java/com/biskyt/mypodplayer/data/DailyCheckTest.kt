package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.work.Jobs
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DailyCheckTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    private fun daily() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(Jobs.DAILY).get()

    @Test
    fun aNewTimeReplacesTheSchedule() {
        app.container.jobs.scheduleDailyCheck(DailyTime(2, 0), changed = false)
        val first = daily().single { it.state == WorkInfo.State.ENQUEUED }
        // Opening the app again keeps the schedule.
        app.container.jobs.scheduleDailyCheck(DailyTime(2, 0), changed = false)
        assertEquals(first.id, daily().single { it.state == WorkInfo.State.ENQUEUED }.id)
        // A new time starts a new schedule, with its first run within a day.
        app.container.jobs.scheduleDailyCheck(DailyTime(5, 30), changed = true)
        val next = daily().single { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(next.id != first.id)
        // The first run is at 05:30 next, not a day later or an hour early.
        val expected = DailyTime(5, 30).nextAfter(System.currentTimeMillis(), ZoneId.systemDefault())
        assertTrue(abs(next.nextScheduleTimeMillis - expected) < 60_000)
    }
}
