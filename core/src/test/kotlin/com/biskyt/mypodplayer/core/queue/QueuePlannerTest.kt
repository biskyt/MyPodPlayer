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
            q = QueuePlanner.insert(q.drop(1), QueueItem(nextId++, id('H')), rules, now = q.first()).queue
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
        val rest = QueuePlanner.insert(q.drop(1), QueueItem(nextId++, id('N')), rules, now = playing).queue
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
    fun rebuildMakesFairTurns() {
        priorities = mapOf('C' to Priorities.ALWAYS_NEXT)
        assertEquals("CCABAB", shows(QueuePlanner.rebuild(build("AABBCC"), rank = { 0 }, rules = rules)))
    }

    @Test
    fun rebuildUndoesTheUsersMovesAndKeepsEachShowsOrder() {
        // A: 1, 2, 3 and B: 4, 5, in their shows' order. The user moved 3 to the top and 5 before 4.
        var q = QueuePlanner.insertAll(
            emptyList(),
            listOf(1L, 2L, 3L).map { QueueItem(it, id('A')) } +
                listOf(4L, 5L).map { QueueItem(it, id('B')) },
            rules
        ).queue
        q = QueuePlanner.place(q, q.single { it.episodeId == 3L }, 0)
        q = QueuePlanner.place(q, q.single { it.episodeId == 5L }, q.indexOfFirst { it.episodeId == 4L })
        assertEquals(listOf(3L, 1L, 5L, 4L, 2L), q.map { it.episodeId })
        val rebuilt = QueuePlanner.rebuild(q, rank = { it.toInt() }, rules = rules)
        assertEquals(listOf(1L, 4L, 2L, 5L, 3L), rebuilt.map { it.episodeId })
    }

    @Test
    fun rebuildTakesTurnsFromTheEpisodeThatPlays() {
        // The episode that plays (another show's) has turn 400: each show's first episode starts at the current turn,
        // and its next one is one step on.
        val playing = QueueItem(nextId++, id('Z'), turn = 400)
        val rebuilt = QueuePlanner.rebuild(build("ABAB"), rank = { it.toInt() }, rules = rules, now = playing)
        assertEquals(listOf(400L, 400L, 440L, 440L), rebuilt.map { it.turn })
        assertEquals("ABAB", shows(rebuilt))
    }

    /** A show whose episode played last waits its step before it comes back, also with nothing left in the queue. */
    @Test
    fun aShowThatJustPlayedWaitsItsStep() {
        val rules = { show: Long -> ShowRule(if (show == id('R')) 2 else 3, lastTurn = if (show == id('R')) 400L else null) }
        val playing = QueueItem(nextId++, id('F'), turn = 400)
        val q = QueuePlanner.insertAll(
            emptyList(),
            listOf(QueueItem(nextId++, id('R')), QueueItem(nextId++, id('A'))),
            rules,
            playing
        ).queue
        assertEquals(listOf(id('A'), id('R')), q.map { it.showId })
        assertEquals(400L + Priorities.step(2), q.last().turn)
    }

    /**
     * The episode that plays counts as its show's turn (the owner, 2026-12-15): a priority 2 show that plays now waits
     * for the priority 3 shows' turns before it plays again.
     */
    @Test
    fun thePlayingEpisodeCountsAsItsShowsTurn() {
        priorities = mapOf('R' to 2, 'W' to 1)
        val playing = QueueItem(nextId++, id('R'), turn = 400)
        val rebuilt = QueuePlanner.rebuild(build("RWABC"), rank = { it.toInt() }, rules = rules, now = playing)
        val shows = shows(rebuilt)
        assertTrue(shows, shows.indexOf('R') > shows.indexOf('A'))
        assertTrue(shows, shows.indexOf('R') > shows.indexOf('C'))
    }

    @Test
    fun anOlderDownloadPlaysFirstAndTheShowKeepsItsSpacing() {
        val queue = listOf(QueueItem(13, 1, 40), QueueItem(20, 2, 40), QueueItem(21, 2, 80))
        // Show 1 plays 11, 12, 13, 14. Its episodes go into its places in that order, and show 2's do not move. Each
        // place keeps its turn, so show 1 takes turns with show 2 until show 2 has no more episodes.
        val items = listOf(12L, 11L, 14L).map { QueueItem(it, 1) }
        val result = QueuePlanner.insertInOrder(queue, items, rank = { it.toInt() }, rules = rules)
        assertEquals(listOf(11L, 20L, 21L, 12L, 13L, 14L), result.queue.map { it.episodeId })
        assertEquals(listOf(40L, 40L, 80L, 80L, 120L, 160L), result.queue.map { it.turn })
    }

    @Test
    fun anOlderDownloadKeepsTheUsersOrderOfTheShowsOtherEpisodes() {
        // The user put show 1's episode 3 before its episode 1. Episode 2 comes in: it takes episode 3's place, and 3
        // and 1 each move on by one of the show's places, still in the user's order. Show 2's episode does not move.
        val queue = listOf(QueueItem(3, 1, 40), QueueItem(20, 2, 40), QueueItem(1, 1, 80))
        val result = QueuePlanner.insertInOrder(queue, listOf(QueueItem(2, 1)), rank = { it.toInt() }, rules = rules)
        assertEquals(listOf(2L, 20L, 3L, 1L), result.queue.map { it.episodeId })
        assertEquals(listOf(40L, 40L, 80L, 120L), result.queue.map { it.turn })
    }

    @Test
    fun noShowPlaysTwiceInARowWhileOthersHaveEpisodes() {
        // Every show starts at the current turn, so the priority 5 shows come in after H's first episode (the owner,
        // 2026-12-15: every show gets its turn).
        priorities = mapOf('H' to 1, 'A' to 5, 'B' to 5, 'C' to 5)
        assertEquals("HABCHHH", shows(build("HHHHABC")))
        // A queue where H (priority 1) has four turns before the three priority 5 shows. Spread, each of them comes
        // between two of H's, and they take turns. H's last one is next to nothing of its own.
        val q = listOf(0L, 15L, 30L, 45L).mapIndexed { i, t -> QueueItem(i + 1L, id('H'), t) } +
            "ABC".mapIndexed { i, c -> QueueItem(i + 5L, id(c), 120) }
        val spread = QueuePlanner.spread(q, rules)
        assertEquals("HAHBHCH", shows(spread))
        // Still in turn order, and nothing moved down more than its own show's episodes let it.
        assertEquals(spread.map { it.turn }.sorted(), spread.map { it.turn })
        // "Always next" episodes can be next to each other. The episode that plays (start) stays where it is.
        priorities = mapOf('N' to Priorities.ALWAYS_NEXT)
        assertEquals("NNA", shows(QueuePlanner.spread(build("NNA"), rules)))
        val aab = listOf(QueueItem(1, id('A'), 40), QueueItem(2, id('A'), 40), QueueItem(3, id('B'), 40))
        assertEquals("ABA", shows(QueuePlanner.spread(aab, rules)))
        // From the episode that plays at 1, only what comes after it can move: A 2 and B 3 are already apart.
        assertEquals("AAB", shows(QueuePlanner.spread(aab, rules, start = 1)))
        // A pair with an episode that the user placed stays as the user put it.
        assertEquals("AAB", shows(QueuePlanner.spread(listOf(aab[0], aab[1].copy(pinned = true), aab[2]), rules)))
        assertEquals("AAB", shows(QueuePlanner.spread(listOf(aab[0].copy(pinned = true), aab[1], aab[2]), rules)))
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
