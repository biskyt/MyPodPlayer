package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.queue.CatchUp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.QueueItem
import com.biskyt.mypodplayer.core.queue.QueuePlanner
import com.biskyt.mypodplayer.core.queue.ShowRule
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The play queue ("Up next"). Episodes that the feeds bring go in by each show's rule ([QueuePlanner]). The user can
 * also add, move and remove episodes by hand. The episode that plays now is not in the queue.
 */
/** [lastPlayed] is the episode that the player has (it plays or is paused), also after the app's process ended. */
class QueueRepository(private val db: PodDatabase, private val lastPlayed: () -> Long? = { null }) {
    private val lock = Mutex()

    /** The episode that plays now, so that a new episode of its show does not go straight after it. */
    @Volatile private var nowPlaying: QueueItem? = null
    private val nowPlayingShow get() = nowPlaying?.showId

    val rows = db.episodes().observeQueue()

    suspend fun ids(): List<Long> = db.queue().items().map { it.episodeId }

    private suspend fun rules(): (Long) -> ShowRule {
        val rules = db.shows().subscribed().associate { it.id to it.rule }
        return { rules[it] ?: ShowRule() }
    }

    /**
     * An episode starts to play. It leaves the queue. The episode that played before it goes back to the top of the
     * queue if it is not finished, so that it is not lost.
     */
    suspend fun startPlaying(episode: EpisodeEntity, previous: EpisodeEntity?) {
        nowPlaying = QueueItem(episode.id, episode.showId)
        edit { q ->
            val rest = q.filterNot { it.episodeId == episode.id }
            if (previous == null || previous.id == episode.id || previous.played) {
                rest
            } else {
                listOf(QueueItem(previous.id, previous.showId)) + rest.filterNot { it.episodeId == previous.id }
            }
        }
    }

    fun stoppedPlaying() {
        nowPlaying = null
    }

    /**
     * Adds new episodes from the feeds, by their shows' rules. Played episodes are not added. A show that plays oldest
     * first gets its next unplayed episodes in place of its new ones ([catchUp]).
     */
    suspend fun addNew(episodes: List<EpisodeEntity>) {
        val shows = episodes.map { it.showId }.distinct().mapNotNull { db.shows().get(it) }
        val oldestFirst = shows.filter { it.playOrder == PlayOrder.OLDEST_FIRST }
        val oldestIds = oldestFirst.map { it.id }.toSet()
        insert(episodes.filterNot { it.played || it.showId in oldestIds }.map { QueueItem(it.id, it.showId) })
        catchUp(oldestFirst)
    }

    /** Tops up the queue of each show that plays oldest first with its oldest unplayed episodes. */
    suspend fun catchUp(shows: List<ShowEntity>) {
        val catchingUp = shows.filter { it.subscribed && it.playOrder == PlayOrder.OLDEST_FIRST }
        if (catchingUp.isEmpty()) return
        val queued = ids().toSet()
        val episodes = db.episodes().briefs(catchingUp.map { it.id }).groupBy { it.showId }
        insert(
            catchingUp.flatMap { show ->
                val briefs = episodes[show.id].orEmpty()
                CatchUp.toQueue(briefs.map { it.forCatchUp() }, queued, nowPlaying?.episodeId)
                    .map { QueueItem(it, show.id) }
            },
        )
    }

    /**
     * Adds the unplayed episodes of [showIds] that are downloaded or wait or run to download, and are not in the
     * queue, by each show's rule and in the show's order ([QueuePlanner.insertInOrder]). Nothing in the queue moves.
     * The queue is the app's one list (the owner, 2026-12-12): each download is in it from its start, with its state.
     * The app calls this when downloads start, and for every show when it opens (a repair for older data).
     */
    suspend fun addDownloads(showIds: Collection<Long>) {
        val shows = db.shows().getAll(showIds.distinct()).filter { it.subscribed }
        if (shows.isEmpty()) return
        val episodes = db.episodes().briefs(shows.map { it.id }).groupBy { it.showId }
        lock.withLock {
            var queue = db.queue().items()
            // The player's episode is not in the queue, also when it is paused after the app's process ended.
            val skip = queue.map { it.episodeId }.toSet() + listOfNotNull(nowPlaying?.episodeId ?: lastPlayed())
            var changed = false
            for (show in shows) {
                val briefs = episodes[show.id].orEmpty()
                val downloaded = briefs.filter { it.download in IN_QUEUE }.map { it.id }.toSet()
                val ordered = CatchUp.inOrder(briefs.map { it.forCatchUp() }, show.playOrder).map { it.id }
                val add = ordered.filter { it in downloaded && it !in skip }
                if (add.isEmpty()) continue
                val rank = ordered.withIndex().associate { (i, id) -> id to i }
                val result = QueuePlanner.insertInOrder(
                    queue,
                    add.map { QueueItem(it, show.id) },
                    show.rule,
                    rank = { rank[it] ?: Int.MAX_VALUE },
                    nowPlayingShow = nowPlayingShow,
                )
                queue = result.queue
                changed = changed || result.added
            }
            if (changed) db.queue().replace(queue.map { it.episodeId })
        }
    }

    /** Puts episodes in by their shows' rules. */
    private suspend fun insert(items: List<QueueItem>) = lock.withLock {
        if (items.isEmpty()) return@withLock
        val result = QueuePlanner.insertAll(db.queue().items(), items, rules(), nowPlayingShow)
        if (result.added) db.queue().replace(result.queue.map { it.episodeId })
    }

    suspend fun playNext(episode: EpisodeEntity) = edit { q ->
        listOf(QueueItem(episode.id, episode.showId)) +
            q.filterNot { it.episodeId == episode.id }
    }

    suspend fun playLast(episode: EpisodeEntity) = edit { q ->
        q.filterNot { it.episodeId == episode.id } +
            QueueItem(episode.id, episode.showId)
    }

    /** Adds an episode by its show's rule, as if the feed had just brought it. The user chose it, so its order does not matter. */
    suspend fun addByRule(episode: EpisodeEntity) = insert(listOf(QueueItem(episode.id, episode.showId)))

    suspend fun remove(episodeId: Long) = edit { q -> q.filterNot { it.episodeId == episodeId } }

    suspend fun removeShow(showId: Long) = edit { q -> q.filterNot { it.showId == showId } }

    /**
     * Moves an episode to just before [beforeId], or to the end when that is null. Ids, not places: the queue can
     * change while the user drags (an episode ends, a check adds new ones).
     */
    suspend fun moveBefore(episodeId: Long, beforeId: Long?) = edit { q ->
        val moving = q.firstOrNull { it.episodeId == episodeId } ?: return@edit q
        val rest = q.filterNot { it.episodeId == episodeId }
        val at = beforeId?.let { id -> rest.indexOfFirst { it.episodeId == id } }?.takeIf { it >= 0 } ?: rest.size
        rest.toMutableList().apply { add(at, moving) }
    }

    /** Puts the whole queue in fair turns again. */
    suspend fun tidy() {
        val rules = rules()
        edit { q -> QueuePlanner.tidy(q, rules, nowPlayingShow) }
    }

    /** Takes the first episode off the queue, to play it. */
    suspend fun takeNext(): Long? = lock.withLock {
        val q = db.queue().items()
        val first = q.firstOrNull() ?: return@withLock null
        db.queue().replace(q.drop(1).map { it.episodeId })
        first.episodeId
    }

    suspend fun replaceAll(episodeIds: List<Long>) = lock.withLock { db.queue().replace(episodeIds.distinct()) }

    private suspend fun edit(change: (List<QueueItem>) -> List<QueueItem>) = lock.withLock {
        db.queue().replace(change(db.queue().items()).map { it.episodeId })
    }
}

/** The download states of an episode that is in the queue: it downloads, waits to download, or is downloaded. */
val IN_QUEUE = setOf(DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.DONE)
