package com.biskyt.mypodplayer

import android.app.Application
import kotlinx.coroutines.launch

open class PodApp : Application() {
    lateinit var container: AppContainer
        private set

    /** Tests give an in-memory database. */
    protected open fun makeContainer() = AppContainer(this)

    override fun onCreate() {
        super.onCreate()
        container = makeContainer()
        startDailyCheck()
    }

    /** Tests leave this out, and schedule the check themselves where they need it. */
    protected open fun startDailyCheck() {
        container.scope.launch {
            val s = container.settings.current()
            container.jobs.scheduleDailyCheck(s.checkTime, changed = false)
            container.jobs.scheduleBackup(s.backupEvery, changed = false)
            container.resumeUnfinished()
        }
    }
}
