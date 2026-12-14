package com.biskyt.mypodplayer.core.queue

/**
 * The order in which a show's episodes go into the queue.
 * - [NEWEST_FIRST]: each new episode goes in when the feed brings it.
 * - [OLDEST_FIRST]: to catch up on a show. Its oldest unplayed episode goes in, and the next one follows when that
 *   one is played. New episodes wait their turn in date order.
 */
enum class PlayOrder { NEWEST_FIRST, OLDEST_FIRST }

/** What [CatchUp] needs to know of each of a show's episodes. */
data class CatchUpEpisode(val id: Long, val publishedAt: Long, val played: Boolean)

/** Which of an [PlayOrder.OLDEST_FIRST] show's episodes go into the queue next. */
object CatchUp {
    /** Oldest first, by date, then by id for episodes of the same date. */
    private val byDate = compareBy<CatchUpEpisode>({ it.publishedAt }, { it.id })

    /**
     * The episodes to add, oldest first: the oldest unplayed ones that are not queued and do not play now, so that the
     * show has [want] episodes in the queue.
     */
    fun toQueue(episodes: List<CatchUpEpisode>, queued: Set<Long>, playing: Long?, want: Int = 1): List<Long> {
        val missing = want - episodes.count { it.id in queued }
        if (missing <= 0) return emptyList()
        return episodes.asSequence()
            .filter { !it.played && it.id !in queued && it.id != playing }
            .sortedWith(byDate)
            .take(missing)
            .map { it.id }
            .toList()
    }

    /** The newest unplayed episode. */
    fun newest(episodes: List<CatchUpEpisode>): Long? = episodes.filterNot { it.played }.maxWithOrNull(byDate)?.id

    /**
     * The unplayed episodes of a show to keep on the phone: the first [keep] of those in the queue (in the queue's
     * order) and then the others (in the show's [order]), and every other one in the queue too (the owner, 2026-12-14:
     * everything in Up next is downloaded).
     */
    fun ready(episodes: List<CatchUpEpisode>, queue: List<Long>, order: PlayOrder, keep: Int): List<Long> {
        val unplayed = episodes.filterNot { it.played }
        val place = queue.withIndex().associate { (i, id) -> id to i }
        val queued = unplayed.filter { it.id in place }.sortedBy { place.getValue(it.id) }
        val rest = inOrder(unplayed.filter { it.id !in place }, order)
        return ((queued + rest).take(keep) + queued).distinct().map { it.id }
    }

    /** A show's unplayed episodes in its [order]: oldest first or newest first. */
    fun inOrder(episodes: List<CatchUpEpisode>, order: PlayOrder): List<CatchUpEpisode> =
        episodes.filterNot { it.played }.sortedWith(if (order == PlayOrder.OLDEST_FIRST) byDate else byDate.reversed())
}
