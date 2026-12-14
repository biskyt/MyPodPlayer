package com.biskyt.mypodplayer.core.ads

import org.junit.Assert.assertEquals
import org.junit.Test

class SkipsTest {
    /** Adverts and sponsor messages are one switch; the show's own promotions are on by default too. */
    @Test
    fun advertsCoverSponsorMessages() {
        assertEquals(setOf(SegmentKind.AD, SegmentKind.SPONSOR, SegmentKind.PROMO), Skips().kinds)
    }

    @Test
    fun eachKindHasItsOwnSwitch() {
        assertEquals(
            setOf(SegmentKind.INTRO, SegmentKind.OUTRO),
            Skips(adverts = false, intros = true, outros = true, promos = false).kinds
        )
        assertEquals(setOf(SegmentKind.PROMO), Skips(adverts = false).kinds)
        assertEquals(emptySet<SegmentKind>(), Skips(adverts = false, promos = false).kinds)
    }
}

class InsertionChoiceTest {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    private fun read(saved: String) = json.decodeFromString(AdSettings.serializer(), saved)

    private val ask = AdSettings.Insertion.ASK

    /** Builds 1 to 16: two insertion switches, both on by default, saved only when off. */
    @Test
    fun theOldSwitchesBecomeOneChoice() {
        assertEquals(ask, read("{}").insertion)
        assertEquals(ask, read("""{"compare":false}""").insertion)
        assertEquals(AdSettings.Insertion.DETECT, read("""{"withoutInsertedAds":false}""").insertion)
        assertEquals(AdSettings.Insertion.OFF, read("""{"compare":false,"withoutInsertedAds":false}""").insertion)
    }

    /** Builds 17 and 18 had Detect as the default, and Off for a show with its scan off: the owner wants Ask. */
    @Test
    fun theChoicesOfBuilds17And18BecomeAsk() {
        assertEquals(ask, read("""{"insertion":"DETECT"}""").insertion)
        assertEquals(ask, read("""{"insertion":"OFF","find":false}""").insertion)
        // Build 19's own choice stays.
        assertEquals(AdSettings.Insertion.OFF, read("""{"insertion":"OFF","v":2}""").insertion)
    }

    /** Before build 21: "Scan for adverts", its area and "Read transcript" become a scan level. */
    @Test
    fun theOldScanSwitchesBecomeALevel() {
        assertEquals(AdSettings.Scan.LIGHT, read("{}").scan)
        assertEquals(AdSettings.Scan.LIGHT, read("""{"v":2}""").scan)
        assertEquals(AdSettings.Scan.LIGHT, read("""{"area":"EDGES","firstMinutes":5,"v":2}""").scan)
        assertEquals(AdSettings.Scan.AUDIO, read("""{"transcribe":false,"v":2}""").scan)
        assertEquals(AdSettings.Scan.NONE, read("""{"find":false,"insertion":"DETECT","v":2}""").scan)
        assertEquals(AdSettings.Insertion.DETECT, read("""{"find":false,"insertion":"DETECT","v":2}""").insertion)
        // Before build 12, a show whose adverts played gets no scan.
        assertEquals(AdSettings(scan = AdSettings.Scan.NONE), read("""{"area":"START","skipAds":false}"""))
    }

    /** What this build saves reads back the same, and a new show has Ask and a light scan. */
    @Test
    fun savedSettingsReadBack() {
        assertEquals(AdSettings(ask, AdSettings.Scan.LIGHT), AdSettings())
        for (saved in listOf(
            AdSettings(),
            AdSettings(scan = AdSettings.Scan.NONE),
            AdSettings(AdSettings.Insertion.DETECT, AdSettings.Scan.FULL)
        )) {
            assertEquals(saved, read(json.encodeToString(AdSettings.serializer(), saved)))
        }
    }

    /** Detect needs only the cheap compare: the show is scanned with no scan level too. */
    @Test
    fun aScanRunsForEitherChoice() {
        assertEquals(true, AdSettings(AdSettings.Insertion.DETECT, AdSettings.Scan.NONE).scans)
        assertEquals(false, AdSettings(scan = AdSettings.Scan.NONE).scans)
        assertEquals(true, AdSettings(AdSettings.Insertion.OFF, AdSettings.Scan.AUDIO).scans)
        assertEquals(false, AdSettings(scan = AdSettings.Scan.AUDIO).transcribes)
        assertEquals(true, AdSettings().askWithoutAds)
    }

    /** A choice turned off stops the skips of the parts that it found before. */
    @Test
    fun onlyThePartsOfTheChoicesThatAreOnAreSkipped() {
        val inserted = Segment(0, 60_000, SegmentKind.AD, SegmentSource.COMPARE)
        val sponsor = Segment(100_000, 160_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT)
        val intro = Segment(200_000, 230_000, SegmentKind.INTRO, SegmentSource.REPEATED)
        val all = listOf(inserted, sponsor, intro)
        assertEquals(all, AdSettings(AdSettings.Insertion.DETECT).skippable(all))
        assertEquals(listOf(inserted), AdSettings(AdSettings.Insertion.DETECT, AdSettings.Scan.NONE).skippable(all))
        assertEquals(listOf(sponsor, intro), AdSettings().skippable(all))
        assertEquals(emptyList<Segment>(), AdSettings(AdSettings.Insertion.OFF, AdSettings.Scan.NONE).skippable(all))
        // The audio scan keeps its own finds, not a light scan's transcript finds; the user's own marks always.
        val mine = Segment(300_000, 330_000, SegmentKind.AD, SegmentSource.USER)
        assertEquals(listOf(intro, mine), AdSettings(scan = AdSettings.Scan.AUDIO).skippable(all + mine))
        assertEquals(listOf(mine), AdSettings(AdSettings.Insertion.OFF, AdSettings.Scan.NONE).skippable(all + mine))
    }

    /** A scan that the user started from an episode's menu skips its finds, also on a podcast with no scan. */
    @Test
    fun anEpisodesOwnScanLevelSkipsItsFinds() {
        val sponsor = Segment(100_000, 160_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT)
        val off = AdSettings(AdSettings.Insertion.OFF, AdSettings.Scan.NONE)
        assertEquals(emptyList<Segment>(), off.forEpisode(null).skippable(listOf(sponsor)))
        assertEquals(listOf(sponsor), off.forEpisode(AdSettings.Scan.LIGHT).skippable(listOf(sponsor)))
        // The ad insertion choice stays the podcast's.
        assertEquals(AdSettings.Insertion.OFF, off.forEpisode(AdSettings.Scan.FULL).insertion)
        assertEquals(AdSettings.Scan.FULL, off.forEpisode(AdSettings.Scan.FULL).scan)
    }

    /** The check suggests Ask or Detect, never Off: Off is the user's own choice. */
    @Test
    fun theCheckSuggestsAskOrDetect() {
        assertEquals(AdSettings.Insertion.ASK, AdInsertionCheck.Verdict.ASKING_WORKS.best)
        assertEquals(AdSettings.Insertion.DETECT, AdInsertionCheck.Verdict.INSERTED.best)
        assertEquals(null, AdInsertionCheck.Verdict.UNKNOWN.best)
    }
}
