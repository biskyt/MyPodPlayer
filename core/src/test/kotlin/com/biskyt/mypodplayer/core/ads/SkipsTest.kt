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
}

class InsertionChoiceTest {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    private fun read(saved: String) = json.decodeFromString(AdSettings.serializer(), saved)

    /** Builds 1 to 16 had two switches, both on by default, saved only when off. */
    @Test
    fun theOldSwitchesBecomeOneChoice() {
        assertEquals(AdSettings.Insertion.DETECT, read("{}").insertion)
        assertEquals(AdSettings.Insertion.DETECT, read("""{"withoutInsertedAds":false}""").insertion)
        assertEquals(AdSettings.Insertion.ASK, read("""{"compare":false}""").insertion)
        assertEquals(AdSettings.Insertion.OFF, read("""{"compare":false,"withoutInsertedAds":false}""").insertion)
        // A choice saved by this build stays.
        assertEquals(AdSettings.Insertion.ASK, read("""{"insertion":"ASK"}""").insertion)
        // What this build saves reads back the same, also with its scan off and the default choice.
        for (saved in listOf(
            AdSettings(),
            AdSettings(find = false)
        )) {
            assertEquals(saved, read(json.encodeToString(AdSettings.serializer(), saved)))
        }
    }

    /** A show with its adverts played (its scan off, or before build 12 its advert skip off) still plays them. */
    @Test
    fun aShowWhoseAdvertsPlayedKeepsThem() {
        assertEquals(
            AdSettings(find = false, insertion = AdSettings.Insertion.OFF, area = AdSettings.Area.START),
            read("""{"area":"START","skipAds":false}""")
        )
        assertEquals(AdSettings(find = false, insertion = AdSettings.Insertion.OFF), read("""{"find":false}"""))
        assertEquals(AdSettings(area = AdSettings.Area.START), read("""{"area":"START","skipSponsors":true}"""))
    }

    /** Detect needs only the cheap compare: the show is scanned with its transcript scan off too. */
    @Test
    fun aScanRunsForEitherChoice() {
        assertEquals(true, AdSettings(find = false, insertion = AdSettings.Insertion.DETECT).scans)
        assertEquals(false, AdSettings(find = false, insertion = AdSettings.Insertion.ASK).scans)
        assertEquals(true, AdSettings(find = true, insertion = AdSettings.Insertion.OFF).scans)
        assertEquals(true, AdSettings(insertion = AdSettings.Insertion.ASK).askWithoutAds)
    }

    /** A choice turned off stops the skips of the parts that it found before. */
    @Test
    fun onlyThePartsOfTheChoicesThatAreOnAreSkipped() {
        val inserted = Segment(0, 60_000, SegmentKind.AD, SegmentSource.COMPARE)
        val sponsor = Segment(100_000, 160_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT)
        val intro = Segment(200_000, 230_000, SegmentKind.INTRO, SegmentSource.REPEATED)
        val all = listOf(inserted, sponsor, intro)
        assertEquals(all, AdSettings().skippable(all))
        assertEquals(listOf(inserted), AdSettings(find = false).skippable(all))
        assertEquals(listOf(sponsor, intro), AdSettings(insertion = AdSettings.Insertion.ASK).skippable(all))
        assertEquals(emptyList<Segment>(), AdSettings(find = false, insertion = AdSettings.Insertion.OFF).skippable(all))
    }

    /** The check suggests Ask or Detect, never Off: Off is the user's own choice. */
    @Test
    fun theCheckSuggestsAskOrDetect() {
        assertEquals(AdSettings.Insertion.ASK, AdInsertionCheck.Verdict.ASKING_WORKS.best)
        assertEquals(AdSettings.Insertion.DETECT, AdInsertionCheck.Verdict.INSERTED.best)
        assertEquals(null, AdInsertionCheck.Verdict.UNKNOWN.best)
    }
}
