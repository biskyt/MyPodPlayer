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
        // Before build 12, a show whose adverts played gets no scan, and its own "Do not skip" for adverts (1.0.5).
        assertEquals(
            AdSettings(scan = AdSettings.Scan.NONE, skips = SkipOverrides(adverts = false)),
            read("""{"area":"START","skipAds":false}"""),
        )
    }

    /** What this build saves reads back the same, and a new show has Ask and a light scan. */
    @Test
    fun savedSettingsReadBack() {
        assertEquals(AdSettings(ask, AdSettings.Scan.LIGHT), AdSettings())
        for (saved in listOf(
            AdSettings(),
            AdSettings(scan = AdSettings.Scan.NONE),
            AdSettings(AdSettings.Insertion.DETECT, AdSettings.Scan.FULL),
            AdSettings(skips = SkipOverrides(adverts = false, intros = true)),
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

    /**
     * The player skips every found part of a kind that is on, whatever found it (the owner, 2026-12-14): a compare's find
     * from an earlier "Detect" still skips on a podcast that now asks for no ads.
     */
    @Test
    fun everyFoundPartOfAKindThatIsOnIsSkipped() {
        val inserted = Segment(0, 60_000, SegmentKind.AD, SegmentSource.COMPARE)
        val intro = Segment(100_000, 130_000, SegmentKind.INTRO, SegmentSource.REPEATED)
        val parts = listOf(inserted, intro)
        assertEquals(inserted, Segments.skipAt(parts, 10_000, Skips().kinds))
        // Intros are off by default.
        assertEquals(null, Segments.skipAt(parts, 110_000, Skips().kinds))
    }

    /** A show set to hear its adverts before 1.0.5 ("Off" and "No scan", or no advert skip) keeps hearing them. */
    @Test
    fun aShowThatHeardItsAdvertsKeepsHearingThem() {
        val heard = SkipOverrides(adverts = false)
        assertEquals(heard, read("""{"insertion":"OFF","scan":"NONE","v":3}""").skips)
        assertEquals(heard, read("""{"skipAds":false}""").skips)
        assertEquals(SkipOverrides(), read("""{"insertion":"ASK","scan":"LIGHT","v":3}""").skips)
        // A value saved by 1.0.5 is as the user left it.
        assertEquals(SkipOverrides(), read("""{"insertion":"OFF","scan":"NONE","v":4}""").skips)
    }

    /** A show's own skip choices win over Settings › Skip; with none, Settings decides (the owner, 2026-12-14). */
    @Test
    fun aShowsOwnChoicesWinOverSettings() {
        val app = Skips(adverts = true, intros = false, outros = true, promos = true)
        assertEquals(app, app.with(SkipOverrides()))
        val own = app.with(SkipOverrides(adverts = false, intros = true))
        assertEquals(Skips(adverts = false, intros = true, outros = true, promos = true), own)
        assertEquals(setOf(SegmentKind.INTRO, SegmentKind.OUTRO, SegmentKind.PROMO), own.kinds)
    }

    /** The check suggests Ask or Detect, never Off: Off is the user's own choice. */
    @Test
    fun theCheckSuggestsAskOrDetect() {
        assertEquals(AdSettings.Insertion.ASK, AdInsertionCheck.Verdict.ASKING_WORKS.best)
        assertEquals(AdSettings.Insertion.DETECT, AdInsertionCheck.Verdict.INSERTED.best)
        assertEquals(null, AdInsertionCheck.Verdict.UNKNOWN.best)
    }
}
