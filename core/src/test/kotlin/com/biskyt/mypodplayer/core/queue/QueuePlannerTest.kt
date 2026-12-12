package com.biskyt.mypodplayer.core.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class QueuePlannerTest {
    private var nextId = 1L

    /** A queue from show letters, such as "ABCA". Show A is id 'A'.code. */
    private fun queue(shows: String) = shows.map { QueueItem(nextId++, it.code.toLong()) }

    private fun shows(queue: List<QueueItem>) = queue.joinToString("") { it.showId.toInt().toChar().toString() }

    private fun add(queue: List<QueueItem>, show: Char, rule: ShowRule = ShowRule(), now: Char? = null) =
        QueuePlanner.insert(queue, QueueItem(nextId++, show.code.toLong()), rule, now?.code?.toLong()).queue

    @Test
    fun rotationWaitsForEveryOtherShow() {
        assertEquals("ABCA", shows(add(queue("ABC"), 'A')))
        assertEquals("ABCAB", shows(add(queue("ABCA"), 'B')))
    }

    @Test
    fun aNewShowJoinsTheCurrentRound() {
        assertEquals("ABCDAB", shows(add(queue("ABCAB"), 'D')))
    }

    @Test
    fun manyNewEpisodesOfOneShowDoNotTakeOverTheTop() {
        var q = queue("ABCDBCD")
        repeat(3) { q = add(q, 'A', ShowRule(QueueMode.NEXT)) }
        // Each new episode of A waits until B, C and D have each played once more.
        assertEquals("ABCDABCDAA", shows(q))
    }

    @Test
    fun nextGoesFirstWhenTheShowHasNothingQueued() {
        assertEquals("DABC", shows(add(queue("ABC"), 'D', ShowRule(QueueMode.NEXT))))
    }

    @Test
    fun nextGoesToTheStartOfItsRoundWhenTheShowIsQueued() {
        // D's first episode (round 0) still plays before A's second.
        assertEquals("ABCDAB", shows(add(queue("ABCDB"), 'A', ShowRule(QueueMode.NEXT))))
    }

    @Test
    fun earlyUsesItsPlaceInsideTheRound() {
        assertEquals("ABDCE", shows(add(queue("ABCE"), 'D', ShowRule(QueueMode.EARLY, position = 3))))
        // Round 0 ends after C, so place 10 becomes the end of round 0.
        assertEquals("ABCDA", shows(add(queue("ABCA"), 'D', ShowRule(QueueMode.EARLY, position = 10))))
    }

    @Test
    fun aShowIsNotPutAfterItselfOrAfterWhatPlaysNow() {
        assertEquals("BAC", shows(add(queue("BC"), 'A', ShowRule(QueueMode.NEXT), now = 'A')))
    }

    @Test
    fun anEpisodeInTheQueueIsNotAddedTwice() {
        val start = queue("AB")
        val again = QueuePlanner.insert(start, start[0], ShowRule())
        assertFalse(again.added)
        assertEquals(start, again.queue)
    }

    @Test
    fun tidyMakesFairRounds() {
        val rules = { show: Long -> if (show == 'C'.code.toLong()) ShowRule(QueueMode.NEXT) else ShowRule() }
        assertEquals("CABCAB", shows(QueuePlanner.tidy(queue("AABBCC"), rules)))
        // No round starts with the show that played just before it.
        assertEquals("BABA", shows(QueuePlanner.tidy(queue("AABB"), { ShowRule() }, nowPlayingShow = 'A'.code.toLong())))
    }

    @Test
    fun anEpisodeGoesBeforeTheLaterEpisodesOfItsShowAndNothingMoves() {
        val queue = listOf(QueueItem(13, 1), QueueItem(20, 2), QueueItem(21, 2))
        // Show 1 plays 11, 12, 13. 12 goes before 13, then 11 before 12. 14 goes in by the rule, at its round's end.
        val items = listOf(12L, 11L, 14L).map { QueueItem(it, 1) }
        val result = QueuePlanner.insertInOrder(queue, items, ShowRule(), rank = { it.toInt() })
        assertEquals(listOf(11L, 12L, 13L, 20L, 21L, 14L), result.queue.map { it.episodeId })
    }
}
