package com.biskyt.mypodplayer.core.queue

/**
 * How often each show's episodes play (the owner, 2026-12-13). Priority 1 plays most often and 5 least. A priority's
 * share is the number of its episodes that play for one of priority 5: 8, 5, 3, 2 and 1, so each step down is about
 * half to two thirds of the one above. Shows with the same priority get the same share. [ALWAYS_NEXT] puts each new
 * episode at the top, where it stays until it plays.
 */
object Priorities {
    const val ALWAYS_NEXT = 0
    const val DEFAULT = 3
    val RANGE = 1..5
    private val SHARES = intArrayOf(8, 5, 3, 2, 1)

    /** A whole number of turns for every share (8, 5, 3, 2 and 1 all divide 120), so turns are whole numbers. */
    private const val TURN = 120L

    /** The episodes of [priority] that play for one of priority 5. */
    fun share(priority: Int): Int = SHARES[priority.coerceIn(RANGE) - 1]

    /** The turns from one episode of a show to its next: a larger share has a shorter step. "Always next" has none. */
    fun step(priority: Int): Long = if (priority == ALWAYS_NEXT) 0 else TURN / share(priority)

    /** The step of the default priority. */
    val STEP = step(DEFAULT)

    /** [priority] if it is one, else the default: for a value read from a file. */
    fun valid(priority: Int) = if (priority == ALWAYS_NEXT || priority in RANGE) priority else DEFAULT

    /** The priority of a show saved before priorities (build 23): "Next" is "Always next", the other modes the default. */
    fun ofQueueMode(mode: String?) = if (mode == "NEXT") ALWAYS_NEXT else DEFAULT
}

/** A show's queue settings: its priority ([Priorities]). */
/**
 * A show's rule: its priority, and the turn of its episode that played last ([lastTurn], null when none), so that a
 * show whose episode just ended waits its step before it comes back (the owner, 2026-12-15).
 */
data class ShowRule(val priority: Int = Priorities.DEFAULT, val lastTurn: Long? = null) {
    val alwaysNext get() = priority == Priorities.ALWAYS_NEXT
}

/**
 * An episode in the queue: its show and its turn. [pinned]: the user put it there (Play next, Move to the end, a drag),
 * so the rules' changes do not move it (the owner, 2026-12-15). Rebuild and a new turn by the rules clear it.
 */
data class QueueItem(val episodeId: Long, val showId: Long, val turn: Long = 0, val pinned: Boolean = false)

/**
 * Puts new episodes into the queue by their shows' priorities, as weighted fair queueing does.
 *
 * Each episode in the queue has a turn, and the queue is in turn order. The current turn is the turn of the episode
 * that plays now ([now], self-clocked fair queueing). A new episode's turn is its show's last turn (in the queue, or the
 * episode that plays) plus its show's step ([Priorities.step]), or the current turn if that is later. A show with no
 * turn starts at the current turn (start-time fair queueing: the owner, 2026-12-15, "The currently playing episode
 * should be counted as a turn"). So a show with a larger share gets more turns, shows with the same priority take
 * turns, and a show that just had its turn waits for the others. The new episode goes after every episode with the
 * same turn or an earlier one.
 *
 * Nothing waits for ever: a new episode never gets a turn before the current one, and the current turn only moves on,
 * as the episodes play in turn order. So an episode in the queue moves down only by a set number of places, however
 * many new episodes come in.
 *
 * An [Priorities.ALWAYS_NEXT] show's episode goes to the top, after the other "always next" episodes, and stays there
 * until it plays.
 *
 * The user's own moves stay ([QueueItem.pinned], set by [place]): a moved episode takes the turn of its new neighbour, so
 * the queue stays in turn order, and the rules do not move it. An older download can move its show's other episodes on
 * by one of the show's places ([insertInOrder]). A new turn by the rules ([insert], so also [rebuild]) clears the mark.
 * The functions take the part of the queue after the episode that plays now, and that episode as `now`. With
 * no episode that plays, the current turn is the top episode's.
 */
object QueuePlanner {
    data class Result(val queue: List<QueueItem>, val added: Boolean)

    /** The current turn: [now]'s, else the top episode's (it plays next), else 0. */
    private fun current(queue: List<QueueItem>, now: QueueItem?) = now?.turn ?: queue.firstOrNull()?.turn ?: 0

    fun insert(queue: List<QueueItem>, item: QueueItem, rules: (Long) -> ShowRule, now: QueueItem? = null): Result {
        if (queue.any { it.episodeId == item.episodeId }) return Result(queue, added = false)
        val current = current(queue, now)
        val at: Int
        val turn: Long
        if (rules(item.showId).alwaysNext) {
            // After the other "always next" episodes, before every other episode, also those with the current turn.
            at = queue.indexOfFirst { !rules(it.showId).alwaysNext }.let { if (it < 0) queue.size else it }
            turn = queue.getOrNull(at - 1)?.turn ?: minOf(current, queue.getOrNull(at)?.turn ?: current)
        } else {
            // The episode that plays, and the one that played last, count as the show's turns (the owner, 2026-12-15). A
            // show with no turn since the current one starts at the current turn, so every show gets its turn before a
            // show that just had one.
            val last = listOfNotNull(
                queue.asSequence().filter { it.showId == item.showId }.maxOfOrNull { it.turn },
                now?.takeIf { it.showId == item.showId }?.turn,
                rules(item.showId).lastTurn,
            ).maxOrNull()
            turn = if (last == null) current else maxOf(current, last + Priorities.step(rules(item.showId).priority))
            at = queue.indexOfFirst { it.turn > turn }.let { if (it < 0) queue.size else it }
        }
        return Result(queue.toMutableList().apply { add(at, item.copy(turn = turn, pinned = false)) }, added = true)
    }

    /** Adds many episodes, in the order given (give them oldest first, so that a show keeps its own order). */
    fun insertAll(queue: List<QueueItem>, items: List<QueueItem>, rules: (Long) -> ShowRule, now: QueueItem? = null): Result {
        var current = queue
        var any = false
        for (item in items) {
            val step = insert(current, item, rules, now)
            current = step.queue
            any = any || step.added
        }
        return Result(current, any)
    }

    /**
     * Adds [items] in their shows' order ([rank]: lower plays first). Each new episode gets a new turn by its show's
     * priority, as [insert] gives it. An older episode then takes the place of its show's first later episode, and that
     * episode and the show's episodes after it each move on to the show's next place, in the order that they had (the
     * owner, 2026-12-14: before, it took a later episode's turn, and a show's episodes came back to back). Each place keeps
     * its turn, so no other show's episode moves.
     */
    fun insertInOrder(
        queue: List<QueueItem>,
        items: List<QueueItem>,
        rank: (Long) -> Int,
        rules: (Long) -> ShowRule,
        now: QueueItem? = null,
    ): Result {
        var current = queue
        var any = false
        for (item in items.sortedBy { rank(it.episodeId) }) {
            val step = insert(current, item, rules, now)
            if (!step.added) continue
            current = moveUp(step.queue, item.episodeId, rank)
            any = true
        }
        return Result(current, any)
    }

    /** Moves [episodeId] up its show's places, before the show's first later episode. The places keep their turns. */
    private fun moveUp(queue: List<QueueItem>, episodeId: Long, rank: (Long) -> Int): List<QueueItem> {
        val new = queue.single { it.episodeId == episodeId }
        // The user's own places stay: only the show's other places move (the owner, 2026-12-15).
        val places = queue.indices.filter { queue[it].showId == new.showId && !queue[it].pinned }
        val own = places.map { queue[it] }
        val from = own.indexOfFirst { rank(it.episodeId) > rank(episodeId) }
        val at = own.indexOf(new)
        if (from < 0 || from > at) return queue
        val moved = own.toMutableList().apply { add(from, removeAt(at)) }
        return queue.toMutableList().apply { places.forEachIndexed { i, p -> this[p] = moved[i].copy(turn = queue[p].turn) } }
    }

    /** Puts each show's episodes into the places that the show has, in the show's order. Each place keeps its turn. */
    private fun inShowOrder(queue: List<QueueItem>, rank: (Long) -> Int): List<QueueItem> {
        val sorted = queue.groupBy { it.showId }.mapValues { (_, own) -> own.sortedBy { rank(it.episodeId) }.iterator() }
        return queue.map { sorted.getValue(it.showId).next().copy(turn = it.turn) }
    }

    /** Gives a show's episodes new turns by its priority, in their order. The other shows' episodes keep their places. */
    fun retake(queue: List<QueueItem>, showId: Long, rules: (Long) -> ShowRule, now: QueueItem? = null): List<QueueItem> {
        val (own, others) = queue.partition { it.showId == showId }
        return insertAll(others, own, rules, now).queue
    }

    /**
     * No show plays twice in a row while another show has an episode to play (the owner, 2026-12-14). Where two
     * episodes of one show are next to each other after [start], the next episode of another show moves up between them,
     * with the turn of the place that it takes. So a show of a high priority comes back often, with other shows between
     * its episodes, and they take turns. The moved episode goes up, and each episode of the doubled show goes down one
     * place for each episode put before it. "Always next" episodes can be next to each other. [start] is the episode
     * that plays (it stays), or 0. With [only], a pair is split only when one of the two is in it (the episodes that a
     * change added or moved), so the user's own order stays.
     */
    fun spread(queue: List<QueueItem>, rules: (Long) -> ShowRule, start: Int = 0, only: Set<Long>? = null): List<QueueItem> {
        val q = queue.toMutableList()

        // A pair whose second episode the user placed stays: another show's episode before it would move it down.
        fun doubled(i: Int) = q[i].showId == q[i - 1].showId &&
            !q[i].pinned &&
            !rules(q[i].showId).alwaysNext &&
            (only == null || q[i].episodeId in only || q[i - 1].episodeId in only)
        for (i in start + 1 until q.size) {
            if (!doubled(i)) continue
            // The next episode of another show, if any: else every one after is of this show.
            // An episode that the user placed stays where it is.
            val other = (i + 1 until q.size).firstOrNull { q[it].showId != q[i].showId && !q[it].pinned } ?: return q
            // With the turn of its new neighbour, as [place] gives it (but not pinned), in place: the list can be long.
            q.add(i, q.removeAt(other).copy(turn = q[i].turn))
        }
        return q
    }

    /**
     * Puts [item] at [at], as the user moved it, with the turn of its new neighbour, so that the queue stays in turn
     * order. It is [QueueItem.pinned]: the rules' changes leave it there.
     */
    fun place(queue: List<QueueItem>, item: QueueItem, at: Int): List<QueueItem> {
        val rest = queue.filterNot { it.episodeId == item.episodeId }
        val index = at.coerceIn(0, rest.size)
        val turn = (rest.getOrNull(index) ?: rest.getOrNull(index - 1))?.turn ?: 0
        return rest.toMutableList().apply { add(index, item.copy(turn = turn, pinned = true)) }
    }

    /**
     * Builds the queue again by the shows' priorities (the owner, 2026-12-14): the user's moves are undone, and each
     * show's episodes are in the show's own order ([rank]: lower plays first). Each episode gets a new turn from [now],
     * the turn of the episode that plays (give the queue without it). Episodes with the same turn keep their order.
     */
    fun rebuild(queue: List<QueueItem>, rank: (Long) -> Int, rules: (Long) -> ShowRule, now: QueueItem? = null): List<QueueItem> =
        insertAll(emptyList(), inShowOrder(queue, rank), rules, now).queue
}
