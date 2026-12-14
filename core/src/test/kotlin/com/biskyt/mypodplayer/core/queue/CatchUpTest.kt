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
}
