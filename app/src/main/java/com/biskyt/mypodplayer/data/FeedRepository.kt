package com.biskyt.mypodplayer.data

import androidx.room.withTransaction
import com.biskyt.mypodplayer.core.feed.Feed
import com.biskyt.mypodplayer.core.feed.FeedEpisode
import com.biskyt.mypodplayer.core.feed.FeedParser
import com.biskyt.mypodplayer.core.feed.NewEpisodes
import com.biskyt.mypodplayer.core.queue.CatchUp
import com.biskyt.mypodplayer.core.queue.CatchUpEpisode
import com.biskyt.mypodplayer.core.queue.PlayOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Reads feeds, keeps each show's episodes up to date, and gives new episodes to the queue and the downloads. */
class FeedRepository(
    private val db: PodDatabase,
    private val http: OkHttpClient,
    private val queue: QueueRepository,
    private val defaults: suspend () -> ShowDefaults,
    /** The queue of these shows changed: their downloads can need a top-up. */
    private val onQueued: suspend (Set<Long>) -> Unit,
) {
    suspend fun fetch(url: String): Feed = read(url, emptyMap()).feed

    /** A feed, and what its host said of its file: the next check can ask for the file only if it changed. */
    private class Read(val url: String, val feed: Feed, val etag: String?, val lastModified: String?)

    /**
     * A reply's header as a later request can send it back. OkHttp reads any characters in a reply, but refuses a
     * request's header that is not plain ASCII: such a tag would stop every later check of the show.
     */
    private fun String.toSendBack() = takeIf { text -> text.all { it in ' '..'~' } }

    private suspend fun read(url: String, headers: Map<String, String>): Read = withContext(Dispatchers.IO) {
        http.get(url, headers = headers).use { response ->
            val body = response.body ?: throw HttpException(response.code, "Empty reply")
            Read(
                url,
                FeedParser.parse(body.byteStream(), body.contentType()?.charset()?.name()),
                response.header("ETag")?.toSendBack(),
                response.header("Last-Modified")?.toSendBack(),
            )
        }
    }

    /**
     * Checks one show. The request asks only for a file that changed since the last read, with what the host said of
     * it then (the owner, 2026-12-23: less data and work for each check). "Not changed" (304) saves only the check's
     * time, with no download and no parse. A host can say "not changed" wrongly, which would hide new episodes: so
     * after [FULL_CHECK_MS] the whole file is read again. Gives the show's new episodes.
     */
    private suspend fun check(show: ShowEntity): List<EpisodeEntity> {
        val now = System.currentTimeMillis()
        val headers = buildMap {
            if (now - show.fetchedAt < FULL_CHECK_MS) {
                show.etag?.let { put("If-None-Match", it) }
                show.lastModified?.let { put("If-Modified-Since", it) }
            }
        }
        val read = try {
            read(show.feedUrl, headers)
        } catch (e: HttpException) {
            if (e.code != NOT_MODIFIED || headers.isEmpty()) throw e
            db.shows().setChecked(show.id, now)
            return emptyList()
        }
        return save(show.id, read.feed, read)
    }

    /**
     * Subscribes to a feed. Its newest episode goes into the queue, by the show's rule. Older episodes are only listed,
     * so a new show never fills the queue with its back catalogue.
     */
    suspend fun subscribe(url: String, addNewest: Boolean = true): Long {
        db.shows().byUrl(url)?.let { old ->
            if (!old.subscribed) db.shows().update(old.copy(subscribed = true, subscribedAt = System.currentTimeMillis()))
            return old.id
        }
        val feed = fetch(url)
        val show = defaults().applyTo(
            ShowEntity(
                feedUrl = url,
                title = feed.title.ifBlank { url },
                author = feed.author,
                description = feed.description,
                imageUrl = feed.imageUrl,
                link = feed.link,
                checkedAt = System.currentTimeMillis(),
            ),
        )
        val id = db.shows().insert(show)
        val episodes = insert(id, feed.episodes)
        if (show.playOrder == PlayOrder.HYBRID) db.shows().update(show.copy(id = id, newSince = newestDate(episodes)))
        // Without its newest episode (an import), the caller tops up the downloads once the played marks are in.
        if (addNewest) {
            queueFirst(show.copy(id = id), episodes)
            onQueued(setOf(id))
        }
        return id
    }

    /**
     * Moves a show to another feed, such as the user's own ad-free feed. The played marks and places stay: episodes
     * with the same guid are the same. Episodes that only the new feed has are listed, not queued.
     */
    suspend fun changeFeed(showId: Long, url: String) {
        val feed = fetch(url)
        val show = db.shows().get(showId)?.copy(feedUrl = url.trim()) ?: return
        db.shows().update(show)
        // Only listed (the owner, 2026-12-15): the new feed's whole back catalogue must not go into Up next. The top-up
        // below keeps the show's usual downloads.
        save(showId, feed)
        onQueued(setOf(showId))
    }

    /** Takes the show out. Its downloads are for the caller to delete first. */
    suspend fun unsubscribe(showId: Long) {
        queue.removeShow(showId)
        db.shows().delete(showId)
    }

    /**
     * Checks every subscribed show, [PARALLEL] at a time. All their new episodes then go into the queue together,
     * oldest first, so that the order does not depend on which feed answered first. A show that fails keeps its
     * error. Gives the number of new episodes.
     */
    suspend fun refreshAll(): Int {
        val limit = Semaphore(PARALLEL)
        val news = coroutineScope {
            db.shows().subscribed().map { show ->
                async {
                    limit.withPermit {
                        runCatching { check(show) }.getOrElse { error ->
                            db.shows().setCheckError(show.id, error.message ?: error.javaClass.simpleName)
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        // The caller tops up every show's downloads after the check.
        queue.addNew(news.sortedBy { it.publishedAt })
        return news.size
    }

    /**
     * Puts the show's first episode in its order into the queue: the newest, or the oldest unplayed to catch up. A
     * Hybrid show's episodes go in as the top-up downloads them (`CatchUp.hybridPlan`).
     */
    private suspend fun queueFirst(show: ShowEntity, episodes: List<EpisodeEntity>) {
        when (show.playOrder) {
            PlayOrder.OLDEST_FIRST -> queue.catchUp(listOf(show))
            PlayOrder.NEWEST_FIRST -> {
                val newest = CatchUp.newest(episodes.map { CatchUpEpisode(it.id, it.publishedAt, it.played) })
                queue.addNew(episodes.filter { it.id == newest })
            }
            PlayOrder.HYBRID -> Unit
        }
    }

    /** The newest episode's date: a Hybrid show's new releases start there (the owner, 2026-12-15). */
    private fun newestDate(episodes: List<EpisodeEntity>) = episodes.maxOfOrNull { it.publishedAt }

    /**
     * Sets the order in which a show's episodes go into the queue. Its queued episodes are taken out, and the first in
     * the new order goes in: the oldest unplayed one, or the newest. A change to Hybrid notes where its new releases
     * start.
     */
    suspend fun setPlayOrder(showId: Long, order: PlayOrder, notify: Boolean = true) {
        val old = db.shows().get(showId) ?: return
        // A Hybrid show keeps its start: its new releases since then stay new.
        val newSince = when {
            order != PlayOrder.HYBRID -> null
            old.playOrder == PlayOrder.HYBRID && old.newSince != null -> old.newSince
            else -> newestDate(db.episodes().forShow(showId))
        }
        val show = old.copy(playOrder = order, newSince = newSince)
        db.shows().update(show)
        queue.removeShow(showId)
        queueFirst(show, db.episodes().forShow(showId))
        if (notify) onQueued(setOf(showId))
        // The show's downloads go back in, in the new order: each download is in the queue.
        queue.addDownloads(listOf(showId))
    }

    /**
     * Saves what a feed says now. Gives the show's new episodes, which are not queued yet. The show is read again here:
     * the user can change its settings while the feed downloads.
     */
    private suspend fun save(showId: Long, feed: Feed, read: Read? = null): List<EpisodeEntity> = db.withTransaction {
        val show = db.shows().get(showId) ?: return@withTransaction emptyList()
        val moved = feed.newFeedUrl?.takeIf { it != show.feedUrl && db.shows().byUrl(it) == null }
        // The tags are of the address that was read: the user can have changed the feed while it downloaded.
        val kept = read?.takeIf { moved == null && it.url == show.feedUrl }
        val now = System.currentTimeMillis()
        db.shows().update(
            show.copy(
                feedUrl = moved ?: show.feedUrl,
                title = feed.title.ifBlank { show.title },
                author = feed.author.ifBlank { show.author },
                description = feed.description.ifBlank { show.description },
                imageUrl = feed.imageUrl ?: show.imageUrl,
                link = feed.link ?: show.link,
                checkedAt = now,
                checkError = null,
                // Only of this address's file: a feed that moved, or a read that kept nothing, starts with none.
                etag = kept?.etag,
                lastModified = kept?.lastModified,
                fetchedAt = if (kept != null) now else 0,
            ),
        )
        val known = db.episodes().known(show.id).associateBy { it.guid }
        val newestKnown = known.values.maxOfOrNull { it.publishedAt } ?: 0L
        updateChanged(feed.episodes, known)
        insert(show.id, feed.episodes.filter { it.guid !in known })
            .filter { NewEpisodes.isNew(it.publishedAt, newestKnown, show.subscribedAt) }
    }

    private suspend fun insert(showId: Long, episodes: List<FeedEpisode>): List<EpisodeEntity> {
        val entities = episodes.map { it.toEntity(showId) }
        return db.episodes().insertAll(entities).zip(entities).filter { (id, _) -> id > 0 }.map { (id, e) -> e.copy(id = id) }
    }

    /** A feed can change an episode's address or length after it is out. A downloaded file stays as it is. */
    private suspend fun updateChanged(episodes: List<FeedEpisode>, known: Map<String, KnownEpisode>) {
        for (e in episodes) {
            val old = known[e.guid] ?: continue
            val transcript = e.transcripts.firstOrNull()
            val changed = old.copy(
                title = e.title.ifBlank { old.title },
                audioUrl = e.audioUrl,
                durationMs = old.durationMs ?: e.durationMs,
                chaptersUrl = e.chaptersUrl ?: old.chaptersUrl,
                transcriptUrl = transcript?.url ?: old.transcriptUrl,
                transcriptType = transcript?.type ?: old.transcriptType,
            )
            if (changed != old) db.episodes().update(changed)
        }
    }

    private fun FeedEpisode.toEntity(showId: Long): EpisodeEntity {
        val transcript = transcripts.firstOrNull()
        return EpisodeEntity(
            showId = showId,
            guid = guid,
            title = title.ifBlank { audioUrl.substringAfterLast('/') },
            description = description,
            audioUrl = audioUrl,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            publishedAt = publishedAt ?: 0,
            durationMs = durationMs,
            imageUrl = imageUrl,
            chaptersUrl = chaptersUrl,
            transcriptUrl = transcript?.url,
            transcriptType = transcript?.type,
        )
    }

    private companion object {
        const val PARALLEL = 4
    }
}
