package com.biskyt.mypodplayer.core.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class CatchUpTest {
    private val episodes = listOf(
        CatchUpEpisode(id = 1, publishedAt = 100, played = true),
        CatchUpEpisode(id = 4, publishedAt = 400, played = false),
        CatchUpEpisode(id = 2, publishedAt = 200, played = false),
        CatchUpEpisode(id = 3, publishedAt = 300, played = false),
    )

    @Test
    fun theOldestUnplayedEpisodeGoesInFirst() {
        assertEquals(listOf(2L), CatchUp.toQueue(episodes, queued = emptySet(), playing = null, want = 1))
    }

    @Test
    fun nothingMoreWhileTheShowHasEnoughQueued() {
        assertEquals(emptyList<Long>(), CatchUp.toQueue(episodes, queued = setOf(2L), playing = null, want = 1))
    }

    @Test
    fun theEpisodeThatPlaysNowIsSkipped() {
        assertEquals(listOf(3L, 4L), CatchUp.toQueue(episodes, queued = emptySet(), playing = 2, want = 2))
    }

    @Test
    fun theNewestUnplayedEpisode() {
        assertEquals(4L, CatchUp.newest(episodes))
        assertEquals(null, CatchUp.newest(episodes.map { it.copy(played = true) }))
    }

    @Test
    fun theQueuedEpisodesAreReadyFirstThenTheShowsOrder() {
        // Episode 3 is in the queue: it comes first, then the others by the show's order.
        assertEquals(listOf(3L, 4L), CatchUp.ready(episodes, queue = listOf(9L, 3L), order = PlayOrder.NEWEST_FIRST, keep = 2))
        assertEquals(listOf(3L, 2L), CatchUp.ready(episodes, queue = listOf(3L), order = PlayOrder.OLDEST_FIRST, keep = 2))
        // Played episodes are never ready.
        assertEquals(listOf(2L, 3L, 4L), CatchUp.ready(episodes, queue = emptyList(), order = PlayOrder.OLDEST_FIRST, keep = 10))
        // Everything in Up next is downloaded: queued episodes past the number to keep are ready too.
        assertEquals(listOf(4L, 3L, 2L), CatchUp.ready(episodes, queue = listOf(4L, 3L, 2L), order = PlayOrder.NEWEST_FIRST, keep = 1))
    }

    @Test
    fun aShowsOrderLeavesOutPlayedEpisodes() {
        // Episode 1 is the oldest. Episode 2 is played.
        val episodes = listOf(3L, 1L, 2L).map { CatchUpEpisode(it, publishedAt = it * 1000, played = it == 2L) }
        assertEquals(listOf(3L, 1L), CatchUp.inOrder(episodes, PlayOrder.NEWEST_FIRST).map { it.id })
        assertEquals(listOf(1L, 3L), CatchUp.inOrder(episodes, PlayOrder.OLDEST_FIRST).map { it.id })
    }

    /** A Hybrid show: back catalogue 1 to 6 (released at 100 to 600), new releases from 1000 on. */
    private fun hybrid(newIds: List<Long>, played: Set<Long> = emptySet()) = (1L..6L).map { CatchUpEpisode(it, it * 100, it in played) } +
        newIds.map { CatchUpEpisode(it, 1000 + it, it in played) }

    private fun plan(
        episodes: List<CatchUpEpisode>,
        have: Set<Long>,
        playing: Long? = null,
        placed: Set<Long> = emptySet(),
        blocked: Set<Long> = emptySet(),
    ) = CatchUp.hybridPlan(episodes, have, blocked, placed + setOfNotNull(playing), HybridLimit(keep = 3, extra = 3, newSince = 1000))

    @Test
    fun hybridPutsNewReleasesFirstThenTheBackCatalogueFromItsStart() {
        val episodes = hybrid(listOf(10L, 11L), played = setOf(1L))
        assertEquals(listOf(11L, 10L, 2L, 3L, 4L, 5L, 6L), CatchUp.inOrder(episodes, PlayOrder.HYBRID, 1000).map { it.id })
        // With no start of the new releases, only the newest episode is new.
        assertEquals(listOf(11L, 2L, 3L), CatchUp.inOrder(episodes, PlayOrder.HYBRID, null).map { it.id }.take(3))
    }

    @Test
    fun hybridFillsTheBackCatalogueToTheLimitOnly() {
        // Nothing on the phone: the back catalogue from its start, up to Episodes to keep.
        assertEquals(HybridPlan(listOf(1L, 2L, 3L), emptyList()), plan(hybrid(emptyList()), have = emptySet()))
    }

    @Test
    fun anOldEpisodePlayedAndANewReleaseInTheSameRun() {
        // The owner's case (2026-12-15): 1 played, 2 and 3 on the phone, and a new release. The new one downloads, and
        // then the total is 3 again, so no old one downloads.
        val episodes = hybrid(listOf(10L), played = setOf(1L))
        assertEquals(HybridPlan(listOf(10L), emptyList()), plan(episodes, have = setOf(2L, 3L)))
        // With no new release, the next old one downloads.
        assertEquals(HybridPlan(listOf(4L), emptyList()), plan(hybrid(emptyList(), played = setOf(1L)), have = setOf(2L, 3L)))
    }

    @Test
    fun newReleasesGoPastTheLimitByTheExtraThenOldOnesGo() {
        // 3 old on the phone and 4 new releases: up to 3 + 3 new ones, newest first, and the total of 7 is more than
        // 6, so the old one that plays last goes.
        val episodes = hybrid(listOf(10L, 11L, 12L, 13L))
        assertEquals(HybridPlan(listOf(13L, 12L, 11L, 10L), listOf(3L)), plan(episodes, have = setOf(1L, 2L, 3L)))
        // 7 new releases: only 6 download, and every old one goes.
        val many = hybrid((10L..16L).toList())
        assertEquals(HybridPlan((16L downTo 11L).toList(), listOf(3L, 2L, 1L)), plan(many, have = setOf(1L, 2L, 3L)))
    }

    @Test
    fun theEpisodeThatPlaysAndTheUsersOwnStayWhenNewReleasesCome() {
        // The owner (2026-12-15): an old episode that plays is allowed to finish. One that the user put in Up next stays.
        val many = hybrid((10L..16L).toList())
        assertEquals(listOf(2L), plan(many, have = setOf(1L, 2L, 3L), playing = 3L, placed = setOf(1L)).remove)
    }

    @Test
    fun aBlockedEpisodeDoesNotDownload() {
        // The user deleted episode 1: the back catalogue goes on from 2.
        assertEquals(listOf(2L, 3L, 4L), plan(hybrid(emptyList()), have = emptySet(), blocked = setOf(1L)).download)
        // No back catalogue left: only new releases.
        val allPlayed = hybrid(listOf(10L), played = (1L..6L).toSet())
        assertEquals(HybridPlan(listOf(10L), emptyList()), plan(allPlayed, have = emptySet()))
    }
}
