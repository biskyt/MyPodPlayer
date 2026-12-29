package com.biskyt.mypodplayer.testutil

import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.Settings
import kotlinx.coroutines.runBlocking

/** The app with an in-memory database, and WorkManager's test version (work runs only when a test says so). */
class TestApp : PodApp() {
    override fun makeContainer(): AppContainer {
        lookUpNioClasses()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            this,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        return AppContainer(this, PodDatabase.open(this, inMemory = true))
    }

    override fun startDailyCheck() = Unit

    /** Robolectric ends the app after each test: its databases close too, else Android warns of a leak. */
    override fun onTerminate() {
        // Work that resumed late must not run in the next test (createUiComposeRule).
        stopMainThreadEffects()
        // The settings file is one for the whole test process: each test starts from the defaults.
        runBlocking { container.settings.update { Settings() } }
        container.db.close()
        WorkManagerTestInitHelper.closeWorkDatabase()
        super.onTerminate()
    }
}
