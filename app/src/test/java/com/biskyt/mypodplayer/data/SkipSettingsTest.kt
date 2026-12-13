package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Skips
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SkipSettingsTest {
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container

    @Test
    fun theSkipSwitchesAndTheNpuFailureAreSaved() = runBlocking {
        val skips = Skips(adverts = false, intros = true, outros = true)
        container.settings.update { it.copy(skips = skips, npuFailedFor = 42) }
        val saved = container.settings.current()
        assertEquals(skips, saved.skips)
        assertEquals(42L, saved.npuFailedFor)
    }

    @Test
    fun aShowSavedWithItsAdvertsPlayingHasItsScanOff() {
        val converters = Converters()
        assertEquals(AdSettings.Scan.NONE, converters.textToAds("""{"find":true,"skipAds":false}""").scan)
        assertEquals(AdSettings.Scan.LIGHT, converters.textToAds("""{"find":true,"skipSponsors":true}""").scan)
    }
}
