package com.biskyt.mypodplayer.player

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.SQL_CHUNK
import com.biskyt.mypodplayer.data.ShowEntity

/**
 * The lists that Android Auto shows (the owner, 2026-12-13: play podcasts in the car): Up next first, so that one tap
 * plays the queue, then Podcasts, each with its unplayed episodes, then Downloaded: the podcasts with downloads, each
 * with only those (the owner, 2026-12-29: a car has no filter buttons, so the filter is a tab). A podcast's episodes are
 * in the same order as on its page on the phone. An episode's item has its id only: the player makes
 * the item to play from it, from the download or the feed's address, as for the app's own screens.
 */
class CarLibrary(private val container: AppContainer) {
    val root: MediaItem = folder(ROOT, "MyPodPlayer")

    /** The root that the system asks for to resume play (after a restart): the episode that played last. */
    val recent: MediaItem = folder(RECENT, "Recent")
    private val upNext = folder(UP_NEXT, "Up next")
    private val podcasts = folder(PODCASTS, "Podcasts")
    private val downloaded = folder(DOWNLOADED, "Downloaded")

    suspend fun children(parentId: String): List<MediaItem> {
        val db = container.db
        return when {
            parentId == ROOT -> listOf(upNext, podcasts, downloaded)
            parentId == UP_NEXT -> episodes(container.queue.readyIds())
            parentId == RECENT -> episodes(listOfNotNull(recent()))
            parentId == PODCASTS -> shows().map { show(it) }
            parentId == DOWNLOADED -> {
                val ids = db.episodes().showsWithDownloads().toSet()
                shows().filter { it.id in ids }.map { show(it, DOWNLOADED_SHOW) }
            }
            parentId.startsWith(DOWNLOADED_SHOW) -> showFor(parentId)?.let { s ->
                val episodes = db.episodes().downloadedFor(s.id).filterNot { it.played }
                (if (s.playOrder == PlayOrder.OLDEST_FIRST) episodes.asReversed() else episodes).map { episode(it, s) }
            }.orEmpty()
            else -> showFor(parentId)?.let { s ->
                // An episode in Up next that still downloads cannot play yet (nothing in Up next streams).
                val waiting = container.queue.waitingIds()
                val oldestFirst = s.playOrder == PlayOrder.OLDEST_FIRST
                val episodes = if (oldestFirst) db.episodes().oldestUnplayed(s.id, MOST) else db.episodes().newestUnplayed(s.id, MOST)
                episodes.filter { it.id !in waiting }.map { episode(it, s) }
            }.orEmpty()
        }
    }

    private suspend fun shows() = container.db.shows().subscribed().sortedBy { it.title.lowercase() }

    /**
     * The episodes of [ids], in their order: a few queries, in chunks, as SQLite before Android 11 takes at most 999
     * values in one query, and Up next has no limit.
     */
    private suspend fun episodes(ids: List<Long>): List<MediaItem> {
        val db = container.db
        val episodes = ids.chunked(SQL_CHUNK).flatMap { db.episodes().getAll(it) }.associateBy { it.id }
        val shows = episodes.values.map { it.showId }.distinct().chunked(SQL_CHUNK).flatMap { db.shows().getAll(it) }.associateBy { it.id }
        return ids.mapNotNull { episodes[it] }.map { episode(it, shows[it.showId]) }
    }

    suspend fun item(id: String): MediaItem? = when (id) {
        ROOT -> root
        RECENT -> recent
        UP_NEXT -> upNext
        PODCASTS -> podcasts
        DOWNLOADED -> downloaded
        else -> showFor(id)?.let { show(it, id.substringBefore(':') + ":") }
            ?: id.toLongOrNull()?.let { container.db.episodes().get(it) }?.let { episode(it, container.db.shows().get(it.showId)) }
    }

    /** The show of a podcast's list: on Podcasts ([SHOW]) or on Downloaded ([DOWNLOADED_SHOW]). */
    private suspend fun showFor(id: String): ShowEntity? {
        val prefix = listOf(SHOW, DOWNLOADED_SHOW).firstOrNull { id.startsWith(it) } ?: return null
        return id.removePrefix(prefix).toLongOrNull()?.let { container.db.shows().get(it) }
    }

    /**
     * The episode for a voice search ("Play Off Menu"): with no words, the top of Up next. A podcast's name gives its
     * first episode in Up next, else its newest unplayed one. Else an episode whose title has the words.
     */
    suspend fun search(query: String): Long? {
        val queue = container.queue.readyIds()
        val words = query.trim().lowercase()
        if (words.isEmpty()) return queue.firstOrNull()
        val db = container.db
        // The name said in full first, then the longest name in the words ("Fish" must not win over "No Such Thing As A Fish").
        val shows = db.shows().subscribed()
        val show = shows.firstOrNull { it.title.lowercase() == words }
            ?: shows.filter { words in it.title.lowercase() || it.title.lowercase() in words }.maxByOrNull { it.title.length }
        if (show != null) {
            val waiting = container.queue.waitingIds()
            val episodes = db.episodes().forShow(show.id).filterNot { it.played || it.id in waiting }
            val ids = episodes.map { it.id }.toSet()
            return queue.firstOrNull { it in ids } ?: episodes.maxByOrNull { it.publishedAt }?.id
        }
        return db.episodes().newestUnplayedTitled(words)?.id?.takeIf { it !in container.queue.waitingIds() }
    }

    /** The episode to resume: the last one played, unless it waits for its download, else Up next's first download. */
    private suspend fun recent(): Long? =
        LastPlayed.get(container.context)?.takeIf { !container.queue.waitsForDownload(it) } ?: container.queue.readyIds().firstOrNull()

    private fun folder(id: String, title: String) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false).build())
        .build()

    private fun show(s: ShowEntity, prefix: String = SHOW) = MediaItem.Builder()
        .setMediaId("$prefix${s.id}")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(s.title)
                .setArtist(s.author)
                .setArtworkUri(ArtProvider.uriOf(container.context, s))
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST)
                .build(),
        )
        .build()

    private fun episode(e: EpisodeEntity, show: ShowEntity?) = MediaItem.Builder()
        .setMediaId(e.id.toString())
        .setMediaMetadata(PlaybackService.episodeMetadata(container.context, e, show).setIsBrowsable(false).setIsPlayable(true).build())
        .build()

    companion object {
        const val ROOT = "root"
        const val UP_NEXT = "up-next"
        const val PODCASTS = "podcasts"
        const val DOWNLOADED = "downloaded"
        const val SHOW = "show:"
        const val DOWNLOADED_SHOW = "downloaded-show:"
        const val RECENT = "recent"

        /** A podcast's list in the car: its first unplayed episodes, in the podcast's order. */
        private const val MOST = 50
    }
}
