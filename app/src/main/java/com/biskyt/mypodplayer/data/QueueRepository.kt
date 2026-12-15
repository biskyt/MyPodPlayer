package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.queue.CatchUp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.QueueItem
import com.biskyt.mypodplayer.core.queue.QueuePlanner
import com.biskyt.mypodplayer.core.queue.ShowRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The play queue ("Up next"). Episodes that the feeds bring go in by each show's priority ([QueuePlanner]). The user
 * can also add, move and remove episodes by hand. [lastPlayed] is the episode that the player has (it plays or is
 * paused), also after the app's process ended.
 */
class QueueRepository(private val db: PodDatabase, private val lastPlayed: () -> Long? = { null }) {
    private val lock = Mutex()

    /** The episode that plays now: the rules work only on the queue after it. */
    @Volatile private var nowPlayingId: Long? = null

    /**
     * Gets the episodes that a change put into Up next. Nothing in Up next streams (the owner, 2026-12-14), so the app
     * starts the download of each one that has none ([AppContainer.downloadIntoUpNext]): every way in is covered here.
     */
    var onAdded: suspend (List<Long>) -> Unit = {}

    /** True when [episodeId] is in Up next and its download is not done: it cannot play yet. A preview can. */
    suspend fun waitsForDownload(episodeId: Long) = db.queue().isReady(episodeId) == false

    /** Up next's downloads, in its order: the episodes that can play. */
    suspend fun readyIds() = db.queue().readiness().filter { it.ready }.map { it.id }

    /** Up next's episodes that cannot play yet: their downloads are not done. */
    suspend fun waitingIds() = db.queue().readiness().filterNot { it.ready }.map { it.id }.toSet()

    val rows = db.episodes().observeQueue()

    suspend fun ids(): List<Long> = db.queue().items().map { it.episodeId }

    private suspend fun rules(): (Long) -> ShowRule {
        val rules = db.shows().subscribed().associate { it.id to it.rule }
        return { rules[it] ?: ShowRule() }
    }

    /**
     * An episode starts to play. It stays in the queue, in its place, and the list marks it as playing (the owner,
     * 2026-12-12: Up next is the one list). It leaves when it is played to its end. An episode that is not in the queue
     * is a preview, and stays out.
     */
    fun startPlaying(episode: EpisodeEntity) {
        // An episode that is not in Up next is a preview from its podcast's page (the owner, 2026-12-14): it streams and
        // stays out of Up next, because everything in Up next is downloaded.
        nowPlayingId = episode.id
    }

    /** True when [episodeId] is the episode that the player has. */
    fun isPlaying(episodeId: Long) = nowPlayingId == episodeId

    fun stoppedPlaying() {
        nowPlayingId = null
    }

    /**
     * Adds new episodes from the feeds, by their shows' rules. Played episodes are not added. A show that plays oldest
     * first gets its next unplayed episodes in place of its new ones ([catchUp]).
     */
    suspend fun addNew(episodes: List<EpisodeEntity>) {
        // Only shows with sync on: everything in Up next downloads (the top-up after a check starts the downloads).
        val shows = episodes.map { it.showId }.distinct().mapNotNull { db.shows().get(it) }.filter { it.autoDownload }
        val oldestFirst = shows.filter { it.playOrder == PlayOrder.OLDEST_FIRST }
        // Each takes its show's first place, as a download does: a new episode plays before the show's older ones
        // (the owner, 2026-12-15: a new episode stayed behind its show's older one until a rebuild).
        val new = episodes.filter { !it.played }.map { it.id }.toSet()
        val added = addInShowOrder(shows - oldestFirst.toSet()) { new }
        if (added.isNotEmpty()) onAdded(added)
        catchUp(oldestFirst)
    }

    /** Tops up the queue of each show that plays oldest first with its oldest unplayed episodes. */
    suspend fun catchUp(shows: List<ShowEntity>) {
        // Only shows with sync on: everything in Up next downloads, and sync off keeps a show's episodes off the phone.
        val catchingUp = shows.filter { it.subscribed && it.autoDownload && it.playOrder == PlayOrder.OLDEST_FIRST }
        if (catchingUp.isEmpty()) return
        val queued = ids().toSet()
        val episodes = db.episodes().briefs(catchingUp.map { it.id }).groupBy { it.showId }
        insert(
            catchingUp.flatMap { show ->
                val briefs = episodes[show.id].orEmpty()
                CatchUp.toQueue(briefs.map { it.forCatchUp() }, queued, nowPlayingId)
                    .map { QueueItem(it, show.id) }
            },
        )
    }

    /**
     * Adds the unplayed episodes of [showIds] that are downloaded or wait or run to download, and are not in the
     * queue, by each show's rule and in the show's order ([QueuePlanner.insertInOrder]). Only the show's own later episodes can
     * move, each on by one of the show's places.
     * The queue is the app's one list (the owner, 2026-12-12): each download is in it from its start, with its state.
     * The app calls this when downloads start, and for every show when it opens (a repair for older data).
     */
    suspend fun addDownloads(showIds: Collection<Long>) {
        val shows = db.shows().getAll(showIds.distinct()).filter { it.subscribed }
        addInShowOrder(shows) { briefs -> briefs.filter { it.download in IN_QUEUE }.map { it.id }.toSet() }
    }

    /**
     * Adds each show's episodes that [pick] gives and that are not in the queue, by the show's rule and in the show's
     * order ([QueuePlanner.insertInOrder]): only the show's own later episodes move. Gives the episodes added.
     */
    private suspend fun addInShowOrder(shows: List<ShowEntity>, pick: (List<EpisodeBrief>) -> Set<Long>): List<Long> {
        if (shows.isEmpty()) return emptyList()
        val episodes = db.episodes().briefs(shows.map { it.id }).groupBy { it.showId }
        return lock.withLock {
            val rules = rules()
            val before = db.queue().items()
            var queue = before
            // The player's episode stays where it is (also when it is paused after the app's process ended).
            val skip = queue.map { it.episodeId }.toSet() + listOfNotNull(playingId())
            val changedShows = mutableSetOf<Long>()
            for (show in shows) {
                val briefs = episodes[show.id].orEmpty()
                val wanted = pick(briefs)
                val rank = rankInShow(show, briefs)
                val add = rank.keys.filter { it in wanted && it !in skip }
                if (add.isEmpty()) continue
                var added = false
                queue = afterPlaying(queue) { rest, now ->
                    QueuePlanner.insertInOrder(
                        rest,
                        add.map { QueueItem(it, show.id) },
                        rank = { rank[it] ?: Int.MAX_VALUE },
                        rules = rules,
                        now = now,
                    ).also { added = it.added }.queue
                }
                if (added) changedShows += show.id
            }
            // An older episode can move its show's later episodes: they count as changed too.
            val changed = queue.filter { it.showId in changedShows }.map { it.episodeId }.toSet()
            if (changed.isNotEmpty()) db.queue().replace(spread(queue, rules, changed))
            queue.map { it.episodeId } - before.map { it.episodeId }.toSet()
        }
    }

    /** Puts episodes in by their shows' rules. */
    private suspend fun insert(items: List<QueueItem>) {
        if (items.isEmpty()) return
        val rules = rules()
        // When nothing was added, nothing changes: no write (each write makes the lists read the queue again), and no
        // spread of an order that the user made.
        edit { q ->
            var added = false
            val queue = afterPlaying(q) { rest, now -> QueuePlanner.insertAll(rest, items, rules, now).also { added = it.added }.queue }
            if (added) spread(queue, rules, items.map { it.episodeId }.toSet()) else q
        }
    }

    /** Where the episode that plays is in [queue], or -1. */
    private fun playingAt(queue: List<QueueItem>) = playingId()?.let { playing -> queue.indexOfFirst { it.episodeId == playing } } ?: -1

    /**
     * No show twice in a row after the episode that plays, while another show has an episode ([QueuePlanner.spread]).
     * The rules' changes use it, next to the episodes that they added or moved ([changed]; null: everywhere). The user's
     * own moves do not: Play next, Move to the end and a drag stay as the user put them.
     */
    private fun spread(queue: List<QueueItem>, rules: (Long) -> ShowRule, changed: Set<Long>?) =
        QueuePlanner.spread(queue, rules, playingAt(queue).coerceAtLeast(0), changed)

    /** A change by the rules: [change] after the episode that plays ([afterPlaying]), then [spread] next to [changed]. */
    private fun byRules(
        queue: List<QueueItem>,
        rules: (Long) -> ShowRule,
        changed: Set<Long>,
        change: (rest: List<QueueItem>, now: QueueItem?) -> List<QueueItem>,
    ) = spread(afterPlaying(queue, change), rules, changed)

    /**
     * Applies [change] to the part of [queue] after the episode that plays, and keeps the part up to it as it is. The
     * episode that plays stays in the queue (it shows as playing), so the rules work only on what plays after it:
     * "Play next" and a show that plays next then really play next.
     */
    private fun afterPlaying(queue: List<QueueItem>, change: (rest: List<QueueItem>, now: QueueItem?) -> List<QueueItem>): List<QueueItem> {
        // After a restart, the paused episode is the last one played: it keeps its place, and its turn is the current one.
        val at = playingAt(queue)
        return queue.take(at + 1) + change(queue.drop(at + 1), queue.getOrNull(at))
    }

    /** True when [episodeId] plays now from Up next. A preview that plays is not in Up next, so it can go in. */
    private suspend fun playsInUpNext(episodeId: Long) = isPlaying(episodeId) && db.queue().isReady(episodeId) != null

    /** The episode that plays keeps its place: "Play next" and "Add to the end" do not move it. */
    suspend fun playNext(episode: EpisodeEntity) = if (playsInUpNext(episode.id)) {
        Unit
    } else {
        edit { q ->
            afterPlaying(
                q.filterNot {
                    it.episodeId == episode.id
                }
            ) { rest, _ -> QueuePlanner.place(rest, QueueItem(episode.id, episode.showId), 0) }
        }
    }

    suspend fun playLast(episode: EpisodeEntity) = if (playsInUpNext(episode.id)) {
        Unit
    } else {
        edit { q -> QueuePlanner.place(q, QueueItem(episode.id, episode.showId), q.size) }
    }

    /**
     * Puts an episode back in its turn by its show's priority, as if the feed had just brought it. The user chose it,
     * so its order does not matter.
     */
    suspend fun addByRule(episode: EpisodeEntity) {
        if (playsInUpNext(episode.id)) return
        val rules = rules()
        edit { q ->
            byRules(q.filterNot { it.episodeId == episode.id }, rules, setOf(episode.id)) { rest, now ->
                QueuePlanner.insert(rest, QueueItem(episode.id, episode.showId), rules, now).queue
            }
        }
    }

    suspend fun remove(episodeId: Long) = removeAll(listOf(episodeId))

    suspend fun removeAll(episodeIds: Collection<Long>) = removeWhere { it.episodeId in episodeIds.toSet() }

    /**
     * Takes played episodes out. Each one's turn is its show's last turn ([ShowRule.lastTurn]), so a show whose episode
     * just played waits its step before it comes back, also with nothing left in Up next (the owner, 2026-12-15).
     */
    suspend fun removePlayed(episodeIds: Collection<Long>) {
        val ids = episodeIds.toSet()
        db.queue().items().filter { it.episodeId in ids }.forEach { db.shows().notePlayedTurn(it.showId, it.turn) }
        removeAll(ids)
    }

    /**
     * The shows' episodes take new turns by their priorities, in their order, after a change of priority. This clears
     * the user's places of those shows' episodes. The other episodes keep their places, also those that the user moved.
     */
    suspend fun takeNewTurns(showIds: Collection<Long>) {
        if (showIds.isEmpty()) return
        val rules = rules()
        edit { q ->
            val changed = q.filter { it.showId in showIds }.map { it.episodeId }.toSet()
            byRules(q, rules, changed) { rest, now -> showIds.fold(rest) { acc, show -> QueuePlanner.retake(acc, show, rules, now) } }
        }
    }

    suspend fun removeShow(showId: Long) = removeWhere { it.showId == showId }

    /**
     * Takes episodes out. Two episodes that become neighbours can be of one show: the one after a gap counts as
     * changed, so [spread] can put another show's episode between them.
     */
    private suspend fun removeWhere(gone: (QueueItem) -> Boolean) {
        val rules = rules()
        edit { q ->
            val afterGap = q.zipWithNext().filter { (a, b) -> gone(a) && !gone(b) }.map { it.second.episodeId }.toSet()
            val rest = q.filterNot(gone)
            if (afterGap.isEmpty()) rest else spread(rest, rules, afterGap)
        }
    }

    /**
     * Moves an episode to just before [beforeId], or to the end when that is null. Ids, not places: the queue can
     * change while the user drags (an episode ends, a check adds new ones).
     */
    suspend fun moveBefore(episodeId: Long, beforeId: Long?) = edit { q ->
        val moving = q.firstOrNull { it.episodeId == episodeId } ?: return@edit q
        val rest = q.filterNot { it.episodeId == episodeId }
        val at = beforeId?.let { id -> rest.indexOfFirst { it.episodeId == id } }?.takeIf { it >= 0 } ?: rest.size
        QueuePlanner.place(rest, moving, at)
    }

    /**
     * Builds Up next again by the podcasts' priorities (the owner, 2026-12-14): the user's moves are undone, and each
     * podcast's episodes are in its own order. The episode that plays now (or the paused one, after a restart) goes to
     * the top, and its turn is the current one.
     */
    suspend fun rebuild() {
        val rules = rules()
        edit { q ->
            // Read under the queue's lock, so that an episode added meanwhile has its place in its show's order.
            val rank = showOrder(q.map { it.showId }.distinct())
            val playing = playingId()?.let { id -> q.firstOrNull { it.episodeId == id } }
            val rebuilt = listOfNotNull(playing) +
                QueuePlanner.rebuild(q - setOfNotNull(playing), { rank[it] ?: Int.MAX_VALUE }, rules, playing)
            spread(rebuilt, rules, changed = null)
        }
    }

    /** Each episode's place in its show's order (newest or oldest first), for the shows of [showIds]. */
    private suspend fun showOrder(showIds: List<Long>): Map<Long, Int> {
        val briefs = db.episodes().briefs(showIds).groupBy { it.showId }
        return db.shows().getAll(showIds).fold(emptyMap()) { all, show -> all + rankInShow(show, briefs[show.id].orEmpty()) }
    }

    /** Each unplayed episode's place in its show's order (newest or oldest first), in that order. */
    private fun rankInShow(show: ShowEntity, briefs: List<EpisodeBrief>): Map<Long, Int> =
        CatchUp.inOrder(briefs.map { it.forCatchUp() }, show.playOrder).withIndex().associate { (i, e) -> e.id to i }

    /** The episode that plays now, or else the paused one after a restart (the last played). */
    private fun playingId() = nowPlayingId ?: lastPlayed()

    /**
     * The episode to play when [episodeId] ends: the one after it in the queue. After the last one, the queue goes on
     * from its top, so that the episodes above one that the user played first are not left out.
     */
    suspend fun nextAfter(episodeId: Long): Long? = next(db.queue().readiness(), episodeId)

    /** The episode that plays after [episodeId], as Up next changes. */
    fun observeNextAfter(episodeId: Long): Flow<Long?> = db.queue().observeReadiness().map { next(it, episodeId) }

    /**
     * The next downloaded episode after [episodeId] (the owner, 2026-12-14: one that still downloads keeps its place, and
     * the player goes on to the next one that is ready). After the last one, Up next goes on from its top. Nothing
     * follows a preview, which is not in Up next.
     */
    private fun next(q: List<QueuedEpisode>, episodeId: Long): Long? {
        val at = q.indexOfFirst { it.id == episodeId }
        if (at < 0) return null
        return (q.drop(at + 1) + q.take(at)).firstOrNull { it.ready }?.id
    }

    /** A whole queue in a given order (a restore's), one turn of the default priority apart. */
    suspend fun replaceAll(episodeIds: List<Long>) {
        val added = lock.withLock {
            val before = ids().toSet()
            db.queue().replaceIds(episodeIds.distinct())
            episodeIds.distinct() - before
        }
        if (added.isNotEmpty()) onAdded(added)
    }

    private suspend fun edit(change: suspend (List<QueueItem>) -> List<QueueItem>) {
        val added = lock.withLock {
            val items = db.queue().items()
            val changed = change(items)
            // No write when nothing changed: each write makes the lists read the queue again.
            if (changed != items) db.queue().replace(changed)
            changed.map { it.episodeId } - items.map { it.episodeId }.toSet()
        }
        // After the lock: the download goes into Up next through [addDownloads], which takes the lock too.
        if (added.isNotEmpty()) onAdded(added)
    }
}

/** The download states of an episode that is in the queue: it downloads, waits to download, or is downloaded. */
val IN_QUEUE = setOf(DownloadState.QUEUED, DownloadState.RUNNING, DownloadState.DONE)
