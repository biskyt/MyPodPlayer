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
    fun offAddsNothing() {
        val result = QueuePlanner.insert(queue("AB"), QueueItem(99, 'C'.code.toLong()), ShowRule(QueueMode.OFF))
        assertFalse(result.added)
    }

    @Test
    fun aFullShowReplacesItsOldestOrWaits() {
        val news = ShowRule(QueueMode.NEXT, maxInQueue = 1, replaceOlder = true)
        val start = queue("BNC")
        val replaced = QueuePlanner.insert(start, QueueItem(50, 'N'.code.toLong()), news)
        assertEquals("NBC", shows(replaced.queue))
        assertEquals(listOf(start[1]), replaced.removed)

        val kept = QueuePlanner.insert(start, QueueItem(51, 'N'.code.toLong()), news.copy(replaceOlder = false))
        assertFalse(kept.added)
        assertEquals(start, kept.queue)
    }

    @Test
    fun tidyMakesFairRounds() {
        val rules = { show: Long -> if (show == 'C'.code.toLong()) ShowRule(QueueMode.NEXT) else ShowRule() }
        assertEquals("CABCAB", shows(QueuePlanner.tidy(queue("AABBCC"), rules)))
        // No round starts with the show that played just before it.
        assertEquals("BABA", shows(QueuePlanner.tidy(queue("AABB"), { ShowRule() }, nowPlayingShow = 'A'.code.toLong())))
    }
}
