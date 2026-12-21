package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.player.LastPlayed
import com.biskyt.mypodplayer.player.PlaybackService
import com.biskyt.mypodplayer.work.extension
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QueueAndFilesTest {
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container

    @Test
    fun aMoveUsesIdsSoAChangedQueueStillMovesTheRightEpisode() = runBlocking {
        val show = container.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = container.db.episodes().insertAll(
            (1..5).map { EpisodeEntity(showId = show, guid = "$it", title = "E$it", audioUrl = "https://a.example/$it.mp3") },
        )
        container.queue.replaceAll(ids)
        // The user drags E5 to just before E2, while the first episode leaves the queue (it was played).
        container.queue.remove(ids[0])
        container.queue.moveBefore(ids[4], ids[1])
        assertEquals(listOf(ids[4], ids[1], ids[2], ids[3]), container.queue.ids())
        container.queue.moveBefore(ids[4], null)
        assertEquals(listOf(ids[1], ids[2], ids[3], ids[4]), container.queue.ids())
    }

    private fun episode(show: Long, n: Int) =
        EpisodeEntity(showId = show, guid = "$show-$n", title = "E$n", audioUrl = "https://a.example/$show/$n.mp3", publishedAt = n * 1000L)

    @Test
    fun everyDownloadIsInTheQueueInItsShowsOrder() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val b = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B"))
        val aIds = db.episodes().insertAll((1..3).map { episode(a, it) })
        val bId = db.episodes().insertAll(listOf(episode(b, 1))).single()
        // The downloads start together. The show plays newest first, and B takes its turn after A's first episode.
        container.download(aIds + bId)
        assertEquals(listOf(aIds[2], bId, aIds[1], aIds[0]), container.queue.ids())

        // An episode taken out of the queue loses its download, so no download is left out of the queue.
        container.removeFromQueue(aIds[0])
        assertEquals(DownloadState.REMOVED, db.episodes().get(aIds[0])!!.download)
        container.queueAllDownloads()
        assertEquals(listOf(aIds[2], bId, aIds[1]), container.queue.ids())
    }

    /**
     * A new episode that a check finds takes its show's first place in Up next, as a download does (the owner,
     * 2026-12-15: a new priority 1 episode stayed behind its show's older episode until a rebuild).
     */
    @Test
    fun aNewEpisodeTakesItsShowsFirstPlace() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", priority = 1))
        val b = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B"))
        val old = db.episodes().insertAll(listOf(episode(a, 1))).single()
        val bIds = db.episodes().insertAll((1..3).map { episode(b, it) })
        container.download(listOf(old) + bIds)
        val before = container.queue.ids()
        // The check finds A's newer episode: A plays newest first, so it goes where A's older one was.
        val new = db.episodes().insertAll(listOf(episode(a, 2))).single()
        container.queue.addNew(listOf(db.episodes().get(new)!!))
        val after = container.queue.ids()
        assertEquals(before.indexOf(old), after.indexOf(new))
        assertEquals(true, after.indexOf(old) > after.indexOf(new))
    }

    /** An episode that the user moved stays where they put it when a newer episode of its show comes in (2026-12-15). */
    @Test
    fun aMovedEpisodeKeepsItsPlaceWhenANewerOneComesIn() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", priority = 1))
        val b = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B"))
        val old = db.episodes().insertAll(listOf(episode(a, 1))).single()
        val bIds = db.episodes().insertAll((1..3).map { episode(b, it) })
        container.download(bIds + old)
        // The user plays A's older episode next.
        container.queue.playNext(db.episodes().get(old)!!)
        assertEquals(old, container.queue.ids().first())
        val new = db.episodes().insertAll(listOf(episode(a, 2))).single()
        container.queue.addNew(listOf(db.episodes().get(new)!!))
        assertEquals(old, container.queue.ids().first())
        assertEquals(true, new in container.queue.ids())
    }

    /**
     * A newer episode never takes the place of the older episode that plays, also when it is paused after a restart
     * (the owner, 2026-12-15: a new Romesh episode came in above the Paloma episode that they had started).
     */
    @Test
    fun aNewerEpisodeDoesNotGoAboveTheEpisodeThatPlays() = runBlocking {
        val db = container.db
        val r = db.shows().insert(ShowEntity(feedUrl = "https://r.example/rss", title = "R", priority = 2))
        val f = db.shows().insert(ShowEntity(feedUrl = "https://f.example/rss", title = "F"))
        val older = db.episodes().insertAll(listOf(episode(r, 1))).single()
        val fIds = db.episodes().insertAll((1..2).map { episode(f, it) })
        container.download(listOf(older) + fIds)
        // The older one plays, and then the app's process ends: it is the last played, paused.
        LastPlayed.set(ApplicationProvider.getApplicationContext(), older)
        assertEquals(older, container.queue.ids().first())
        val newer = db.episodes().insertAll(listOf(episode(r, 2))).single()
        container.queue.addNew(listOf(db.episodes().get(newer)!!))
        val ids = container.queue.ids()
        assertEquals(older, ids.first())
        // The episode that plays counts as R's turn: F's next episode (F 2, newest first) comes before R's newer one.
        assertTrue(ids.indexOf(fIds.last()) < ids.indexOf(newer))
    }

    @Test
    fun aDownloadThatIsNotQueuedGoesInWhenTheAppOpens() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = db.episodes().insertAll((1..2).map { episode(a, it) })
        ids.forEach { db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        container.queueAllDownloads()
        assertEquals(ids.reversed(), container.queue.ids())
    }

    @Test
    fun scanAllPutsEveryDownloadWithNoFinishedScanInTheScanQueue() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = db.episodes().insertAll(
            (1..4).map { EpisodeEntity(showId = show, guid = "$it", title = "E$it", audioUrl = "https://a.example/$it.mp3") },
        )
        ids.take(3).forEach { db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        db.episodes().setSegments(ids[0], emptyList(), null, null)
        db.episodes().setAnalysis(ids[1], AnalysisState.WAITING, null)
        // Episode 3 was never scanned, and episode 4 is not downloaded.
        assertEquals(2, container.scanAllDownloads())
        assertEquals(AnalysisState.DONE, db.episodes().get(ids[0])!!.analysis)
        assertEquals(AnalysisState.WAITING, db.episodes().get(ids[2])!!.analysis)
        assertEquals(AnalysisState.NONE, db.episodes().get(ids[3])!!.analysis)
    }

    @Test
    fun oneWorkerScansEachWaitingDownloadInTurn() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = db.episodes().insertAll((1..3).map { episode(show, it) })
        // Two downloads wait for a scan. Their files are not there, so each scan fails with its reason.
        ids.take(2).forEach { db.episodes().setDownloaded(it, 1, "/missing/$it.mp3") }
        db.episodes().setScansWaiting(ids.take(2))
        // The third one's download went: its scan does not wait any more.
        db.episodes().setScansWaiting(listOf(ids[2]))
        container.deleteDownload(ids[2], byUser = true)
        val worker = androidx.work.testing.TestListenableWorkerBuilder<com.biskyt.mypodplayer.work.AnalysisWorker>(
            ApplicationProvider.getApplicationContext(),
        ).build()
        assertEquals(androidx.work.ListenableWorker.Result.success(), worker.doWork())
        assertEquals(listOf(AnalysisState.FAILED, AnalysisState.FAILED, AnalysisState.NONE), ids.map { db.episodes().get(it)!!.analysis })
    }

    @Test
    fun stopScansSetsWaitingAndRunningScansBackAndKeepsFinishedOnes() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = db.episodes().insertAll((1..3).map { episode(show, it) })
        ids.forEach { db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        db.episodes().setSegments(ids[0], emptyList(), null, null)
        db.episodes().setAnalysis(ids[1], AnalysisState.RUNNING, null)
        db.episodes().setAnalysis(ids[2], AnalysisState.WAITING, null)
        container.stopAllScans()
        // The stopped worker then writes its state: it must not undo the stop.
        db.episodes().scanWaitsAgain(ids[1])
        assertEquals(listOf(AnalysisState.DONE, AnalysisState.NONE, AnalysisState.NONE), ids.map { db.episodes().get(it)!!.analysis })
    }

    @Test
    fun savedDefaultsWithAQueueModeGetAPriority() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun read(saved: String) = json.decodeFromString<ShowDefaults>(withPriority(saved))
        // "Next" is "Always next" now. Other modes, also the "Off" of the first builds, are the default priority.
        assertEquals(Priorities.ALWAYS_NEXT, read("""{"queueMode":"NEXT"}""").priority)
        val defaults = read("""{"playOrder":"OLDEST_FIRST","queueMode":"OFF","keepDownloads":7}""")
        assertEquals(Priorities.DEFAULT, defaults.priority)
        assertEquals(7, defaults.keepDownloads)
        assertEquals(com.biskyt.mypodplayer.core.queue.PlayOrder.OLDEST_FIRST, defaults.playOrder)
    }

    @Test
    fun theEpisodeThatPlaysStaysInItsPlaceAndTheNextOneFollowsIt() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = db.episodes().insertAll((1..4).map { episode(show, it) })
        ids.take(3).forEach { db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        container.queue.replaceAll(ids)
        container.queue.startPlaying(db.episodes().get(ids[1])!!)
        assertEquals(ids, container.queue.ids())
        assertEquals(ids[2], container.queue.nextAfter(ids[1]))
        // The fourth one still downloads: it keeps its place, and the player goes on to the next download. After the
        // last one, the queue goes on from its top: the episodes above the one played first are not left out.
        assertEquals(ids[0], container.queue.nextAfter(ids[2]))
        assertEquals(ids[3], container.queue.ids().last())
        // Play next goes after the episode that plays, so that it really plays next.
        val extra = db.episodes().insertAll(listOf(episode(show, 5))).single()
        container.queue.playNext(db.episodes().get(extra)!!)
        assertEquals(listOf(ids[0], ids[1], extra, ids[2], ids[3]), container.queue.ids())
        container.queue.remove(extra)
        // A preview from the podcast's page streams and stays out of Up next, and nothing plays after it.
        val other = db.episodes().insertAll(listOf(episode(show, 6))).single()
        container.queue.startPlaying(db.episodes().get(other)!!)
        assertEquals(ids, container.queue.ids())
        assertEquals(null, container.queue.nextAfter(other))
        // An episode in Up next that still downloads cannot play, from anywhere: the player gives no item. A preview can.
        assertEquals(true, container.queue.waitsForDownload(ids[3]))
        assertEquals(null, PlaybackService.itemFor(container, ids[3]))
        assertEquals(false, container.queue.waitsForDownload(other))
        assertEquals(other.toString(), PlaybackService.itemFor(container, other)!!.mediaItems.single().mediaId)
        // Play next on the preview that plays puts it in Up next, after the episode played before it, and downloads it.
        container.queue.playNext(db.episodes().get(other)!!)
        assertEquals(other, container.queue.ids().first())
        assertEquals(DownloadState.QUEUED, db.episodes().get(other)!!.download)
    }

    @Test
    fun anEpisodeThatGoesIntoUpNextDownloads() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", autoDownload = false))
        val (first, second) = db.episodes().insertAll((1..2).map { episode(show, it) })
        // Every way in starts the download, also for a show with sync off: here Play next and a whole new queue.
        container.queue.playNext(db.episodes().get(first)!!)
        assertEquals(DownloadState.QUEUED, db.episodes().get(first)!!.download)
        container.queue.replaceAll(listOf(first, second))
        assertEquals(DownloadState.QUEUED, db.episodes().get(second)!!.download)
    }

    @Test
    fun rebuildKeepsTheEpisodeThatPlaysAtTheTopAndUndoesMoves() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val b = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B"))
        val aIds = db.episodes().insertAll((1..3).map { episode(a, it) })
        val bIds = db.episodes().insertAll((1..2).map { episode(b, it) })
        // The user's own order: B's older episode first, and A's episodes out of their show's order (newest first).
        container.queue.replaceAll(listOf(bIds[0], aIds[0], aIds[1], bIds[1], aIds[2]))
        container.queue.startPlaying(db.episodes().get(aIds[1])!!)
        container.queue.rebuild()
        // The episode that plays is at the top. The rest take turns from it, each show newest first. With the same
        // turn, the shows keep the order of their old places (B was first).
        assertEquals(listOf(aIds[1], bIds[1], aIds[2], bIds[0], aIds[0]), container.queue.ids())
        val turns = db.queue().items().map { it.turn }
        assertEquals(turns.sorted(), turns)
        // A show's first turn is the current one (the owner, 2026-12-15): none comes before the episode that plays.
        assertEquals(true, turns.drop(1).all { it >= turns[0] })
    }

    @Test
    fun rebuildPutsAnotherShowBetweenAHighPrioritysEpisodes() = runBlocking {
        val db = container.db
        // As in the owner's Up next (2026-12-14): Romesh at priority 2 has more turns than Fish at priority 3.
        val r = db.shows().insert(ShowEntity(feedUrl = "https://r.example/rss", title = "R", priority = 2))
        val f = db.shows().insert(ShowEntity(feedUrl = "https://f.example/rss", title = "F", priority = 3))
        val rIds = db.episodes().insertAll((1..4).map { episode(r, it) })
        val fIds = db.episodes().insertAll((1..2).map { episode(f, it) })
        container.queue.replaceAll(rIds + fIds)
        container.queue.rebuild()
        val shows = container.queue.ids().map { id -> if (id in rIds) 'R' else 'F' }.joinToString("")
        // R plays more often, but never twice in a row while F has an episode left.
        assertEquals("RFRFRR", shows)
    }

    @Test
    fun aHybridShowDownloadsNewReleasesFirstAndPastItsLimit() = runBlocking {
        val db = container.db
        // The back catalogue is E1 to E6. New releases start at E10 (the owner, 2026-12-15). Episodes to keep 3, and
        // 3 extra for Hybrid (the default).
        val show = db.shows().insert(
            ShowEntity(feedUrl = "https://h.example/rss", title = "H", playOrder = PlayOrder.HYBRID, newSince = 10_000),
        )
        val old = db.episodes().insertAll((1..6).map { episode(show, it) })
        container.topUpDownloads(setOf(show))
        assertEquals(old.take(3), container.queue.ids())
        // E3 plays. E2 has a scan of its file, of 100 bytes.
        container.queue.startPlaying(db.episodes().get(old[2])!!)
        db.episodes().setDownload(old[1], DownloadState.DONE, 100, null)
        val part = Segment(0, 30_000, SegmentKind.AD, SegmentSource.TRANSCRIPT)
        db.episodes().setSegments(old[1], listOf(part), null, 100)

        // E1 is played, and E10 comes out before the next run. E10 downloads and goes next after the episode that plays
        // (the queue above it stays as it is). The total is 3 again, so E4 does not download.
        val e10 = db.episodes().insertAll(listOf(episode(show, 10))).single()
        container.markPlayed(old[0])
        assertEquals(DownloadState.QUEUED, db.episodes().get(e10)!!.download)
        assertEquals(DownloadState.NONE, db.episodes().get(old[3])!!.download)
        assertEquals(listOf(old[1], old[2], e10), container.queue.ids())

        // Four more releases: they go past the limit by up to 3. Then the total of 7 is more than 6, so the old download
        // that plays last goes: E2, as E3 plays (the owner: it finishes).
        val more = db.episodes().insertAll((11..14).map { episode(show, it) })
        container.topUpDownloads(setOf(show))
        assertTrue(more.all { db.episodes().get(it)!!.download == DownloadState.QUEUED })
        val e2 = db.episodes().get(old[1])!!
        assertEquals(DownloadState.NONE, e2.download)
        assertTrue(old[1] !in container.queue.ids())
        assertTrue(old[2] in container.queue.ids())
        // E2 keeps its found parts, so a later download of the same file needs no new scan.
        assertEquals(listOf(part), e2.segments)
        db.episodes().setDownload(old[1], DownloadState.DONE, 100, null)
        container.downloaded(old[1])
        assertTrue(db.episodes().get(old[1])!!.analysis != AnalysisState.WAITING)
    }

    @Test
    fun deletingAFailedDownloadKeepsItOutOfUpNext() = runBlocking {
        val db = container.db
        // The owner (2026-12-21): only downloads are in Up next. A failed download's Delete takes it out for good: the
        // next try after 6 hours must not bring it back.
        val show = db.shows().insert(ShowEntity(feedUrl = "https://f.example/rss", title = "F"))
        val id = db.episodes().insertAll(listOf(episode(show, 1))).single()
        container.queue.replaceAll(listOf(id))
        db.episodes().setDownloadFailed(id, "No answer", 0)
        container.removeFromQueue(id)
        assertEquals(emptyList<Long>(), container.queue.ids())
        assertEquals(DownloadState.REMOVED, db.episodes().get(id)!!.download)
        container.topUpDownloads(setOf(show))
        assertEquals(emptyList<Long>(), container.queue.ids())
    }

    @Test
    fun aPriorityChangeDoesNotLeaveAnotherShowTwiceInARow() = runBlocking {
        val db = container.db
        // As in the owner's Up next (2026-12-15): G's episode stood between two of R's. G's new priority takes it out
        // of there (G played last at turn 200), and R's two episodes must not come together.
        val r = db.shows().insert(ShowEntity(feedUrl = "https://r.example/rss", title = "R"))
        val f = db.shows().insert(ShowEntity(feedUrl = "https://f.example/rss", title = "F"))
        val g = db.shows().insert(ShowEntity(feedUrl = "https://g.example/rss", title = "G", lastTurn = 200))
        val (r1, r2) = db.episodes().insertAll((1..2).map { episode(r, it) })
        val f1 = db.episodes().insertAll(listOf(episode(f, 1))).single()
        val g1 = db.episodes().insertAll(listOf(episode(g, 1))).single()
        container.queue.replaceAll(listOf(r1, g1, r2, f1))
        db.shows().update(db.shows().get(g)!!.copy(priority = 5))
        container.queue.takeNewTurns(listOf(g))
        assertEquals(listOf(r1, f1, r2, g1), container.queue.ids())
    }

    @Test
    fun theUsersOwnOrderStaysAndARemovalDoesNotLeaveAShowTwiceInARow() = runBlocking {
        val db = container.db
        val a = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val b = db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "B"))
        val (a1, a2) = db.episodes().insertAll((1..2).map { episode(a, it) })
        val (b1, b2) = db.episodes().insertAll((1..2).map { episode(b, it) })
        container.queue.replaceAll(listOf(a1, b1, a2, b2))
        container.queue.startPlaying(db.episodes().get(a1)!!)
        // The user wants A 2 next. A new episode of B goes in by the rules, and A 2 stays next.
        container.queue.playNext(db.episodes().get(a2)!!)
        assertEquals(listOf(a1, a2, b1, b2), container.queue.ids())
        val b3 = db.episodes().insertAll(listOf(episode(b, 3))).single()
        container.queue.addByRule(db.episodes().get(b3)!!)
        assertEquals(listOf(a1, a2), container.queue.ids().take(2))
        // A removal that leaves two of one show together puts another show's episode between them.
        container.queue.replaceAll(listOf(a1, b1, a2, b2))
        container.queue.stoppedPlaying()
        container.queue.remove(b1)
        assertEquals(listOf(a1, b2, a2), container.queue.ids())
    }

    @Test
    fun aScanFromTheMenuHasItsOwnLevel() = runBlocking {
        val db = container.db
        val show = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val id = db.episodes().insertAll(listOf(episode(show, 1))).single()
        container.queue.replaceAll(listOf(id))
        container.analyse(id, AdSettings.Scan.FULL)
        val e = db.episodes().get(id)!!
        assertEquals(AdSettings.Scan.FULL, e.scanLevel)
        assertEquals(AnalysisState.WAITING, e.analysis)
        // The backup keeps it, so that the episode's found parts still skip after a restore.
        assertEquals(AdSettings.Scan.FULL, db.episodes().withState().single { it.id == id }.scanLevel)
        // A new scan level for the podcast is the user's choice for every episode: "No scan" stops this one's skips too.
        container.saveShow(show) { it.copy(ads = it.ads.copy(scan = AdSettings.Scan.NONE)) }
        assertEquals(null, db.episodes().get(id)!!.scanLevel)
    }

    /**
     * A new download of a scanned episode (after a restore, say) needs no heavy scan when its parts still fit (the
     * owner, 2026-12-14): the same size keeps them, "Detect" only compares and moves them, and else it scans again.
     */
    @Test
    fun aNewDownloadKeepsMovesOrRescansItsParts() = runBlocking {
        val db = container.db
        fun show(name: String, insertion: AdSettings.Insertion) =
            ShowEntity(feedUrl = "https://$name.example/rss", title = name, ads = AdSettings(insertion = insertion))
        val parts =
            listOf(
                Segment(0, 30_000, SegmentKind.AD, SegmentSource.COMPARE),
                Segment(60_000, 90_000, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT)
            )
        suspend fun scanned(showId: Long): Long {
            val id = db.episodes().insertAll(listOf(episode(showId, 1))).single()
            db.episodes().setDownloaded(id, 1_000, "/x/$id.mp3")
            db.episodes().setSegments(id, parts, null, 1_000)
            return id
        }
        val detect = scanned(db.shows().insert(show("d", AdSettings.Insertion.DETECT)))
        val ask = scanned(db.shows().insert(show("a", AdSettings.Insertion.ASK)))

        // The same file again: the parts stay, and nothing scans.
        container.downloaded(detect)
        assertEquals(AnalysisState.DONE, db.episodes().get(detect)!!.analysis)

        // Another file on "Detect": only the compare runs, and the parts move.
        db.episodes().setDownloaded(detect, 2_000, "/x/$detect.mp3")
        container.downloaded(detect)
        assertEquals(true, db.episodes().get(detect)!!.moveMarkers)
        assertEquals(AnalysisState.WAITING, db.episodes().get(detect)!!.analysis)

        // Another file with no compare: a full new scan at the podcast's level.
        db.episodes().setDownloaded(ask, 2_000, "/x/$ask.mp3")
        container.downloaded(ask)
        assertEquals(false, db.episodes().get(ask)!!.moveMarkers)
        assertEquals(AnalysisState.WAITING, db.episodes().get(ask)!!.analysis)
    }

    @Test
    fun aFileNameExtensionComesFromThePathElseTheType() {
        assertEquals("mp3", extension("https://cdn.example/show/ep1.mp3?x=1", null))
        assertEquals("m4a", extension("https://cdn.example/ep.M4A", "audio/mp4"))
        // A tracking address: the last path part has no extension.
        assertEquals("mp3", extension("https://dts.podtrac.com/redirect.mp3/host.example.com/ep", "audio/mpeg"))
        assertEquals("m4a", extension("https://track.example/redirect/host.example/ep", "audio/x-m4a"))
    }

    @Test
    fun transcriptsOnThePhoneAreOnByDefault() {
        // Whisper needs no permission: it reads the downloaded episode, on the phone.
        assertEquals(true, Settings().whisper)
    }
}

class ShowDefaultsTest {
    @org.junit.Test
    fun theDefaultsCarryEverySetting() {
        // A show that differs from the defaults in each setting: the defaults made from it give it back.
        val show = ShowEntity(
            feedUrl = "https://a.example/rss",
            title = "A",
            playOrder = com.biskyt.mypodplayer.core.queue.PlayOrder.OLDEST_FIRST,
            priority = 1,
            autoDownload = false,
            keepDownloads = 7,
            speed = 1.5f,
            ads = com.biskyt.mypodplayer.core.ads.AdSettings(
                insertion = com.biskyt.mypodplayer.core.ads.AdSettings.Insertion.OFF,
                scan = com.biskyt.mypodplayer.core.ads.AdSettings.Scan.FULL
            ),
        )
        // The same subscription time: each takes the clock's time, which can move between the two.
        val plain = ShowEntity(feedUrl = show.feedUrl, title = show.title, subscribedAt = show.subscribedAt)
        org.junit.Assert.assertEquals(show, ShowDefaults.of(show).applyTo(plain))
        org.junit.Assert.assertEquals(ShowDefaults(), ShowDefaults.of(plain))
    }
}
