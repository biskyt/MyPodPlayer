package com.biskyt.mypodplayer.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsSaveTest {
    private val settings get() = ApplicationProvider.getApplicationContext<PodApp>().container.settings

    @Test
    fun onlyChoicesThatDifferFromTheDefaultsAreSaved() = runBlocking {
        settings.update { Settings() }
        settings.update { it.copy(skipBackSeconds = 20) }
        assertEquals(setOf("skip_back_s"), settings.savedNames())
        // Back at the default: the saved value goes, so a later new default applies.
        settings.update { it.copy(skipBackSeconds = Settings().skipBackSeconds) }
        assertEquals(emptySet<String>(), settings.savedNames())
        assertEquals(Settings().skipBackSeconds, settings.current().skipBackSeconds)
    }

    @Test
    fun oldSavesAtTheirDefaultsAreTidiedOnce() = runBlocking {
        // A build-12 save: every setting written, skip back at the old 15 s default under its old key.
        val old = mutablePreferencesOf(
            intPreferencesKey("skip_back") to 15,
            intPreferencesKey("skip_forward") to Settings().skipForwardSeconds,
            booleanPreferencesKey("wifi_only") to false,
        )
        assertTrue(KeepOnlyChoices.shouldMigrate(old))
        val tidied = KeepOnlyChoices.migrate(old)
        // Only the real choice stays.
        assertEquals(setOf("wifi_only"), tidied.asMap().keys.map { it.name }.toSet())
        assertFalse(KeepOnlyChoices.shouldMigrate(tidied))
    }

    @Test
    fun aRestoreTakesOnlyKnownSettingsThatRead() = runBlocking {
        settings.restore(
            listOf(
                SavedSetting("skip_back_s", 'i', "20"),
                SavedSetting("skip_forward", 'i', "30.0"),
                SavedSetting("a_later_setting", 's', "x"),
            ),
        )
        assertEquals(20, settings.current().skipBackSeconds)
        assertEquals(setOf("skip_back_s"), settings.savedNames())
    }
}
