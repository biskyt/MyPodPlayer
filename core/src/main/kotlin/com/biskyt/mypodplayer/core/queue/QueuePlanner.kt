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
data class ShowRule(val priority: Int = Priorities.DEFAULT) {
    val alwaysNext get() = priority == Priorities.ALWAYS_NEXT
}

/** One episode in the queue, with its turn ([QueuePlanner]). */
data class QueueItem(val episodeId: Long, val showId: Long, val turn: Long = 0)

/**
 * Puts new episodes into the queue by their shows' priorities, as weighted fair queueing does.
 *
 * Each episode in the queue has a turn, and the queue is in turn order. The current turn ([now]) is the turn of the
 * episode that plays now (self-clocked fair queueing). A new episode's turn is its show's last turn in the queue (or
 * the current turn, if that is later) plus its show's step ([Priorities.step]). So a show with a larger share gets more
 * turns, and shows with the same priority take turns. The new episode goes after every episode with the same turn or
 * an earlier one.
 *
 * Nothing waits for ever: a new episode never gets a turn before the current one, and the current turn only moves on,
 * as the episodes play in turn order. So an episode in the queue moves down only by a set number of places, however
 * many new episodes come in.
 *
 * An [Priorities.ALWAYS_NEXT] show's episode goes to the top, after the other "always next" episodes, and stays there
 * until it plays.
 *
 * The user's own moves stay: a moved episode takes the turn of its new neighbour, so the queue stays in turn order.
 * The functions take the part of the queue after the episode that plays now, and that episode's turn as `now`. With
 * no episode that plays, the current turn is the one before the top's.
 */
object QueuePlanner {
    data class Result(val queue: List<QueueItem>, val added: Boolean)

    /** The current turn: [now], else the turn before the top episode's (its turn less its show's step). */
    private fun current(queue: List<QueueItem>, rules: (Long) -> ShowRule, now: Long?) =
        now ?: queue.firstOrNull()?.let { it.turn - Priorities.step(rules(it.showId).priority) } ?: 0

    fun insert(queue: List<QueueItem>, item: QueueItem, rules: (Long) -> ShowRule, now: Long? = null): Result {
        if (queue.any { it.episodeId == item.episodeId }) return Result(queue, added = false)
        val current = current(queue, rules, now)
        val at: Int
        val turn: Long
        if (rules(item.showId).alwaysNext) {
            // After the other "always next" episodes, before every other episode, also those with the current turn.
            at = queue.indexOfFirst { !rules(it.showId).alwaysNext }.let { if (it < 0) queue.size else it }
            turn = queue.getOrNull(at - 1)?.turn ?: minOf(current, queue.getOrNull(at)?.turn ?: current)
        } else {
            val last = queue.filter { it.showId == item.showId }.maxOfOrNull { it.turn } ?: current
            turn = maxOf(current, last) + Priorities.step(rules(item.showId).priority)
            at = queue.indexOfFirst { it.turn > turn }.let { if (it < 0) queue.size else it }
        }
        return Result(queue.toMutableList().apply { add(at, item.copy(turn = turn)) }, added = true)
    }

    /** Adds many episodes, in the order given (give them oldest first, so that a show keeps its own order). */
    fun insertAll(queue: List<QueueItem>, items: List<QueueItem>, rules: (Long) -> ShowRule, now: Long? = null): Result {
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
     * Adds [items] of one show, each in the show's order ([rank]: lower plays first). An item with a later episode of
     * its show already in the queue goes just before the first such episode, with its turn. The others go in by the
     * show's priority, in the show's order. Nothing that is in the queue moves, so the user's own order stays.
     */
    fun insertInOrder(
        queue: List<QueueItem>,
        items: List<QueueItem>,
        rank: (Long) -> Int,
        rules: (Long) -> ShowRule,
        now: Long? = null,
    ): Result {
        var current = queue
        var any = false
        for (item in items.sortedBy { rank(it.episodeId) }) {
            if (current.any { it.episodeId == item.episodeId }) continue
            val later = current.indexOfFirst { it.showId == item.showId && rank(it.episodeId) > rank(item.episodeId) }
            current = if (later < 0) {
                insert(current, item, rules, now).queue
            } else {
                current.toMutableList().apply { add(later, item.copy(turn = current[later].turn)) }
            }
            any = true
        }
        return Result(current, any)
    }

    /** Gives a show's episodes new turns by its priority, in their order. The other shows' episodes keep their places. */
    fun retake(queue: List<QueueItem>, showId: Long, rules: (Long) -> ShowRule, now: Long? = null): List<QueueItem> {
        val (own, others) = queue.partition { it.showId == showId }
        return insertAll(others, own, rules, now).queue
    }

    /** Puts [item] at [at] with the turn of its new neighbour, so that the queue stays in turn order. */
    fun place(queue: List<QueueItem>, item: QueueItem, at: Int): List<QueueItem> {
        val rest = queue.filterNot { it.episodeId == item.episodeId }
        val index = at.coerceIn(0, rest.size)
        val turn = (rest.getOrNull(index) ?: rest.getOrNull(index - 1))?.turn ?: 0
        return rest.toMutableList().apply { add(index, item.copy(turn = turn)) }
    }

    /**
     * Puts the queue in fair order again: each episode goes in again by its show's priority, in the order that it has.
     * So each show keeps its own order.
     */
    fun tidy(queue: List<QueueItem>, rules: (Long) -> ShowRule, now: Long? = null): List<QueueItem> =
        insertAll(emptyList(), queue, rules, now).queue
}
