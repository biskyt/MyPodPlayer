package com.biskyt.mypodplayer.core.ads

import org.junit.Assert.assertEquals
import org.junit.Test

class SkipsTest {
    @Test
    fun advertsCoverSponsorMessages() {
        assertEquals(setOf(SegmentKind.AD, SegmentKind.SPONSOR), Skips().kinds)
    }

    @Test
    fun eachKindHasItsOwnSwitch() {
        assertEquals(setOf(SegmentKind.INTRO, SegmentKind.OUTRO), Skips(adverts = false, intros = true, outros = true).kinds)
        assertEquals(emptySet<SegmentKind>(), Skips(adverts = false).kinds)
    }

    @Test
    fun aShowWhoseAdvertsPlayedBeforeKeepsThem() {
        // Saved before build 12, when each show had its own skip switches.
        val saved = """{"area":"START","skipAds":false}"""
        val decoded = AdSettings(area = AdSettings.Area.START)
        assertEquals(decoded.copy(find = false), AdSettings.fromSaved(saved, decoded))
    }

    @Test
    fun otherSavedShowsKeepTheirScan() {
        val decoded = AdSettings(area = AdSettings.Area.START)
        assertEquals(decoded, AdSettings.fromSaved("""{"area":"START","skipSponsors":true}""", decoded))
    }
}
