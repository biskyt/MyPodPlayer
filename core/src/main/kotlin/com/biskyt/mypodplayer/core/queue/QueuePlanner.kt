package com.biskyt.mypodplayer.core.queue

/** Where a show's new episodes go in the queue. */
enum class QueueMode {
    /** The new episode plays next, if the show has no other episode before it in the queue. */
    NEXT,

    /** The new episode goes in at a set place ([ShowRule.position]), such as the 3rd item. */
    EARLY,

    /** The new episode waits for its turn: after one episode of every other show in the queue. */
    ROTATION,

    /** New episodes are not added. The user adds them by hand. */
    OFF,
}

/**
 * A show's queue settings.
 * @param position For [QueueMode.EARLY]: the place in the queue, counted from 1 (1 plays next).
 * @param maxInQueue The most episodes of this show in the queue at one time. 0 means no limit.
 * @param replaceOlder When [maxInQueue] is full: true removes the show's oldest episode in the queue to make room
 *   (for news), false keeps the queue as it is and does not add the new one.
 */
data class ShowRule(
    val mode: QueueMode = QueueMode.ROTATION,
    val position: Int = 3,
    val maxInQueue: Int = 0,
    val replaceOlder: Boolean = false,
)

/** One episode in the queue. */
data class QueueItem(val episodeId: Long, val showId: Long)

/**
 * Puts new episodes into the queue so that the shows take turns.
 *
 * The queue is seen as rounds. An episode's round is the number of episodes of its own show before it in the queue.
 * So the first episode of each show is in round 0, the second in round 1, and so on. A new episode of a show goes into
 * the round after that show's last episode in the queue, and never before an episode of an earlier round. So many new
 * episodes of one show never fill the top of the queue: every other show with an episode in the queue plays once first.
 *
 * In its round, the show's [QueueMode] sets the place: [QueueMode.NEXT] at the start, [QueueMode.EARLY] at its set
 * place if the round reaches it, and [QueueMode.ROTATION] at the end. Two episodes of one show are never put next to
 * each other when another place in the round can keep them apart.
 *
 * Positions count from 0, which is the episode that plays next. The episode that plays now is not in the queue: its
 * show is [nowPlayingShow], so that a new episode of the same show does not play straight after it.
 */
object QueuePlanner {
    data class Result(val queue: List<QueueItem>, val added: Boolean, val removed: List<QueueItem> = emptyList())

    fun insert(queue: List<QueueItem>, item: QueueItem, rule: ShowRule, nowPlayingShow: Long? = null): Result {
        if (rule.mode == QueueMode.OFF || queue.any { it.episodeId == item.episodeId }) {
            return Result(queue, added = false)
        }
        var working = queue
        val removed = mutableListOf<QueueItem>()
        if (rule.maxInQueue > 0) {
            val own = working.filter { it.showId == item.showId }
            if (own.size >= rule.maxInQueue) {
                if (!rule.replaceOlder) return Result(queue, added = false)
                val drop = own.take(own.size - rule.maxInQueue + 1).toSet()
                removed += drop
                working = working.filterNot { it in drop }
            }
        }
        val position = placeFor(working, item.showId, rule, nowPlayingShow)
        val result = working.toMutableList().apply { add(position, item) }
        return Result(result, added = true, removed = removed)
    }

    /** Adds many episodes, in the order given (give them oldest first, so that a show keeps its own order). */
    fun insertAll(queue: List<QueueItem>, items: List<QueueItem>, rules: (Long) -> ShowRule, nowPlayingShow: Long? = null,): Result {
        var current = queue
        var any = false
        val removed = mutableListOf<QueueItem>()
        for (item in items) {
            val step = insert(current, item, rules(item.showId), nowPlayingShow)
            current = step.queue
            any = any || step.added
            removed += step.removed
        }
        return Result(current, any, removed)
    }

    /** The place for a new episode of [showId], from 0 (plays next) to the queue's size (plays last). */
    fun placeFor(queue: List<QueueItem>, showId: Long, rule: ShowRule, nowPlayingShow: Long? = null): Int {
        val rounds = roundsOf(queue)
        val round = queue.count { it.showId == showId }
        val lastOwn = queue.indexOfLast { it.showId == showId }
        val roundStart = if (round == 0) 0 else endOfRound(rounds, round - 1)
        val lower = maxOf(lastOwn + 1, roundStart)
        val upper = maxOf(lower, endOfRound(rounds, round))
        val wanted = when (rule.mode) {
            QueueMode.NEXT -> lower
            QueueMode.EARLY -> (rule.position - 1).coerceIn(lower, upper)
            QueueMode.ROTATION, QueueMode.OFF -> upper
        }
        return apart(queue, wanted, upper, showId, nowPlayingShow)
    }

    /**
     * Puts the queue in fair order again: the shows' first episodes, then their second, and so on. Each show keeps
     * its own order. In each round, NEXT shows come first, then EARLY, then the others, each in the order they had.
     */
    fun tidy(queue: List<QueueItem>, rules: (Long) -> ShowRule, nowPlayingShow: Long? = null): List<QueueItem> {
        val byShow = LinkedHashMap<Long, ArrayDeque<QueueItem>>()
        for (item in queue) byShow.getOrPut(item.showId) { ArrayDeque() }.addLast(item)
        val showOrder = byShow.keys.sortedWith(compareBy({ rank(rules(it).mode) }, { show -> queue.indexOfFirst { it.showId == show } }))
        val out = mutableListOf<QueueItem>()
        while (byShow.values.any { it.isNotEmpty() }) {
            val round = showOrder.mapNotNull { byShow.getValue(it).removeFirstOrNull() }.toMutableList()
            val previous = out.lastOrNull()?.showId ?: nowPlayingShow
            if (round.size > 1 && round.first().showId == previous) round.add(1, round.removeAt(0))
            out += round
        }
        return out
    }

    private fun rank(mode: QueueMode) = when (mode) {
        QueueMode.NEXT -> 0
        QueueMode.EARLY -> 1
        else -> 2
    }

    private fun roundsOf(queue: List<QueueItem>): IntArray {
        val seen = HashMap<Long, Int>()
        return IntArray(queue.size) { i ->
            val show = queue[i].showId
            val round = seen[show] ?: 0
            seen[show] = round + 1
            round
        }
    }

    /** The place just after the last episode of [round] or an earlier round. */
    private fun endOfRound(rounds: IntArray, round: Int): Int {
        for (i in rounds.indices.reversed()) if (rounds[i] <= round) return i + 1
        return 0
    }

    /** Moves the place later, as far as [upper], while it would put the show next to itself. */
    private fun apart(queue: List<QueueItem>, wanted: Int, upper: Int, showId: Long, nowPlayingShow: Long?): Int {
        fun before(p: Int) = if (p == 0) nowPlayingShow else queue[p - 1].showId
        fun after(p: Int) = queue.getOrNull(p)?.showId
        var p = wanted
        while (p < upper && (before(p) == showId || after(p) == showId)) p++
        return if (before(p) == showId || after(p) == showId) wanted else p
    }
}
