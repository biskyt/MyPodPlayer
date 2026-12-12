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
            container.jobs.scheduleDailyCheck(container.settings.current().checkTime, changed = false)
            container.resumeUnfinished()
        }
    }
}
