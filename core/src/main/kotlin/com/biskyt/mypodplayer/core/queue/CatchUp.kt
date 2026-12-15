package com.biskyt.mypodplayer.core.queue

/**
 * The order in which a show's episodes go into the queue.
 * - [NEWEST_FIRST]: each new episode goes in when the feed brings it.
 * - [OLDEST_FIRST]: to catch up on a show. Its oldest unplayed episode goes in, and the next one follows when that
 *   one is played. New episodes wait their turn in date order.
 * - [HYBRID] (the owner, 2026-12-15): new releases first, newest first, then the back catalogue from its start. So
 *   the user catches up and keeps up to date. The new releases are the episodes from the show's `newSince` on.
 */
enum class PlayOrder { NEWEST_FIRST, OLDEST_FIRST, HYBRID }

/** One run of a [PlayOrder.HYBRID] show's downloads: the episodes to download, and the downloads to remove. */
data class HybridPlan(val download: List<Long>, val remove: List<Long>)

/**
 * A Hybrid show's "Episodes to keep" ([keep]), the new releases that can go past it ([extra]), and the date of its
 * first new release ([newSince]).
 */
data class HybridLimit(val keep: Int, val extra: Int, val newSince: Long?)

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

    /**
     * A show's unplayed episodes in its [order]: oldest first or newest first. For [PlayOrder.HYBRID], the new releases
     * (from [newSince] on) newest first, then the back catalogue oldest first.
     */
    fun inOrder(episodes: List<CatchUpEpisode>, order: PlayOrder, newSince: Long? = null): List<CatchUpEpisode> {
        val unplayed = episodes.filterNot { it.played }
        return when (order) {
            PlayOrder.NEWEST_FIRST -> unplayed.sortedWith(byDate.reversed())
            PlayOrder.OLDEST_FIRST -> unplayed.sortedWith(byDate)
            PlayOrder.HYBRID -> {
                val (new, back) = split(unplayed, newSince)
                new + back
            }
        }
    }

    /**
     * A [PlayOrder.HYBRID] show's unplayed episodes: its new releases (from [newSince] on), newest first, and its back
     * catalogue, oldest first. With no [newSince], only the newest episode is new.
     */
    private fun split(unplayed: List<CatchUpEpisode>, newSince: Long?): Pair<List<CatchUpEpisode>, List<CatchUpEpisode>> {
        val from = newSince ?: unplayed.maxOfOrNull { it.publishedAt } ?: return emptyList<CatchUpEpisode>() to emptyList()
        val (new, back) = unplayed.partition { it.publishedAt >= from }
        return new.sortedWith(byDate.reversed()) to back.sortedWith(byDate)
    }

    /**
     * One run of a [PlayOrder.HYBRID] show's downloads (the owner, 2026-12-15), in this order:
     * 1. New releases, newest first, while the show has fewer than `keep` + `extra` downloads of new releases.
     * 2. The back catalogue, oldest first, while the show has fewer than `keep` downloads in all.
     * 3. While the show has more than `keep` + `extra` downloads in all, the back-catalogue download that plays last
     *    goes. Never one in [stays]: the episode that plays (it finishes), and those that the user put in Up next.
     *
     * [have]: the unplayed episodes with a download (done, waiting or running). [blocked]: episodes not to download
     * (the user deleted them, or their download failed a short time ago).
     */
    fun hybridPlan(episodes: List<CatchUpEpisode>, have: Set<Long>, blocked: Set<Long>, stays: Set<Long>, limit: HybridLimit,): HybridPlan {
        val (new, back) = split(episodes.filterNot { it.played }, limit.newSince)
        fun wanted(list: List<CatchUpEpisode>) = list.filter { it.id !in have && it.id !in blocked }.map { it.id }
        val newHad = new.count { it.id in have }
        val newDownloads = wanted(new).take((limit.keep + limit.extra - newHad).coerceAtLeast(0))
        val newCount = newHad + newDownloads.size
        val backHad = back.count { it.id in have }
        val backDownloads = wanted(back).take((limit.keep - newCount - backHad).coerceAtLeast(0))
        val remove = back.asReversed()
            .filter { it.id in have && it.id !in stays }
            .take((newCount + backHad + backDownloads.size - limit.keep - limit.extra).coerceAtLeast(0))
            .map { it.id }
        return HybridPlan(newDownloads + backDownloads, remove)
    }
}
