package com.biskyt.mypodplayer.core.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueuePlannerTest {
    private var nextId = 1L

    private fun id(show: Char) = show.code.toLong()

    private fun shows(queue: List<QueueItem>) = queue.joinToString("") { it.showId.toInt().toChar().toString() }

    /** Each show's priority: A, B and C have the default unless a test says otherwise. */
    private var priorities = mapOf<Char, Int>()
    private val rules = { show: Long -> ShowRule(priorities[show.toInt().toChar()] ?: Priorities.DEFAULT) }

    private fun add(queue: List<QueueItem>, show: Char) = QueuePlanner.insert(queue, QueueItem(nextId++, id(show)), rules).queue

    private fun build(shows: String) = shows.fold(emptyList<QueueItem>()) { q, show -> add(q, show) }

    @Test
    fun showsWithTheSamePriorityTakeTurns() {
        // Each show's second episode waits until every other show has played once.
        assertEquals("ABCABC", shows(build("AABBCC")))
        assertEquals("ABCDAB", shows(add(build("ABCAB"), 'D')))
    }

    @Test
    fun aHigherPriorityPlaysMoreOftenInItsShare() {
        priorities = mapOf('H' to 1, 'L' to 5)
        val q = build("HL".repeat(20))
        // 8 of priority 1 for each of priority 5.
        val first18 = q.take(18)
        assertEquals(16, first18.count { it.showId == id('H') })
        assertEquals(2, first18.count { it.showId == id('L') })
        // Priority 3 gets 3 for each of priority 5.
        priorities = mapOf('M' to 3, 'L' to 5)
        assertEquals(6, build("ML".repeat(10)).take(8).count { it.showId == id('M') })
    }

    @Test
    fun nothingWaitsForEverBehindNewEpisodes() {
        priorities = mapOf('H' to 1, 'L' to 5)
        var q = build("HHHL")
        val low = q.single { it.showId == id('L') }.episodeId
        // Each time an episode plays, a new priority 1 episode comes in. The low one still plays soon.
        var plays = 0
        while (q.first().episodeId != low) {
            q = QueuePlanner.insert(q.drop(1), QueueItem(nextId++, id('H')), rules, now = q.first().turn).queue
            plays++
            assertTrue("waited $plays plays", plays <= 8)
        }
    }

    @Test
    fun alwaysNextGoesToTheTopAndStaysThere() {
        priorities = mapOf('N' to Priorities.ALWAYS_NEXT, 'M' to Priorities.ALWAYS_NEXT, 'H' to 1)
        var q = add(build("ABC"), 'N')
        assertEquals("NABC", shows(q))
        // New episodes of other shows, even priority 1, go after it.
        q = add(add(q, 'H'), 'H')
        assertEquals('N', shows(q).first())
        // A second "always next" episode waits behind the first.
        q = add(q, 'M')
        assertEquals("NM", shows(q).take(2))
    }

    @Test
    fun alwaysNextGoesToTheTopWhileAnEpisodePlays() {
        priorities = mapOf('N' to Priorities.ALWAYS_NEXT)
        // A plays, so the current turn is A's: B and C have the same turn.
        val q = build("ABC")
        val playing = q.first()
        val rest = QueuePlanner.insert(q.drop(1), QueueItem(nextId++, id('N')), rules, now = playing.turn).queue
        assertEquals("NBC", shows(rest))
    }

    @Test
    fun anEpisodeInTheQueueIsNotAddedTwice() {
        val start = build("AB")
        val again = QueuePlanner.insert(start, start[0], rules)
        assertFalse(again.added)
        assertEquals(start, again.queue)
    }

    @Test
    fun aMovedEpisodeKeepsItsPlaceAndNewOnesGoInAroundIt() {
        var q = build("ABCABC")
        // The user moves the last C to the top: it takes the top's turn.
        q = QueuePlanner.place(q, q.last(), 0)
        assertEquals("CABCAB", shows(q))
        assertEquals(q.map { it.turn }.sorted(), q.map { it.turn })
        q = add(q, 'D')
        assertEquals("CABCDAB", shows(q))
    }

    @Test
    fun tidyMakesFairTurns() {
        priorities = mapOf('C' to Priorities.ALWAYS_NEXT)
        assertEquals("CCABAB", shows(QueuePlanner.tidy(build("AABBCC"), rules)))
    }

    @Test
    fun anEpisodeGoesBeforeTheLaterEpisodesOfItsShowAndNothingMoves() {
        val queue = listOf(QueueItem(13, 1, 40), QueueItem(20, 2, 40), QueueItem(21, 2, 80))
        // Show 1 plays 11, 12, 13: 11 and 12 go before 13, with its turn. 14 goes in by the rule, after 21.
        val items = listOf(12L, 11L, 14L).map { QueueItem(it, 1) }
        val result = QueuePlanner.insertInOrder(queue, items, rank = { it.toInt() }, rules = rules)
        assertEquals(listOf(11L, 12L, 13L, 20L, 21L, 14L), result.queue.map { it.episodeId })
    }

    @Test
    fun aBatchOfOneShowTakesTurnsWithTheOthers() {
        // A show with nothing queued gets its downloads together, newest first: they take turns with B's episodes.
        val items = listOf(103L, 102L, 101L).map { QueueItem(it, id('A')) }
        val result = QueuePlanner.insertInOrder(build("BB"), items, rank = { -it.toInt() }, rules = rules)
        assertEquals("BABAA", shows(result.queue))
        assertEquals(listOf(103L, 102L, 101L), result.queue.filter { it.showId == id('A') }.map { it.episodeId })
    }
}
