package com.biskyt.mypodplayer.player

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.SQL_CHUNK
import com.biskyt.mypodplayer.data.ShowEntity

/**
 * The lists that Android Auto shows (the owner, 2026-12-13: play podcasts in the car): Up next first, so that one tap
 * plays the queue, then Podcasts, each with its unplayed episodes. An episode's item has its id only: the player makes
 * the item to play from it, from the download or the feed's address, as for the app's own screens.
 */
class CarLibrary(private val container: AppContainer) {
    val root: MediaItem = folder(ROOT, "MyPodPlayer")

    /** The root that the system asks for to resume play (after a restart): the episode that played last. */
    val recent: MediaItem = folder(RECENT, "Recent")
    private val upNext = folder(UP_NEXT, "Up next")
    private val podcasts = folder(PODCASTS, "Podcasts")

    suspend fun children(parentId: String): List<MediaItem> {
        val db = container.db
        return when {
            parentId == ROOT -> listOf(upNext, podcasts)
            parentId == UP_NEXT -> episodes(container.queue.readyIds())
            parentId == RECENT -> episodes(listOfNotNull(recent()))
            parentId == PODCASTS -> db.shows().subscribed().sortedBy { it.title.lowercase() }.map(::show)
            else -> showFor(parentId)?.let { s ->
                // An episode in Up next that still downloads cannot play yet (nothing in Up next streams).
                val waiting = container.queue.waitingIds()
                db.episodes().newestUnplayed(s.id, MOST).filter { it.id !in waiting }.map { episode(it, s) }
            }.orEmpty()
        }
    }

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
        else -> showFor(id)?.let(::show)
            ?: id.toLongOrNull()?.let { container.db.episodes().get(it) }?.let { episode(it, container.db.shows().get(it.showId)) }
    }

    private suspend fun showFor(id: String) = if (id.startsWith(SHOW)) {
        id.removePrefix(SHOW).toLongOrNull()?.let {
            container.db.shows().get(it)
        }
    } else {
        null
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

    private fun show(s: ShowEntity) = MediaItem.Builder()
        .setMediaId("$SHOW${s.id}")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(s.title)
                .setArtist(s.author)
                .setArtworkUri(s.imageUrl?.toUri())
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST)
                .build(),
        )
        .build()

    private fun episode(e: EpisodeEntity, show: ShowEntity?) = MediaItem.Builder()
        .setMediaId(e.id.toString())
        .setMediaMetadata(PlaybackService.episodeMetadata(e, show).setIsBrowsable(false).setIsPlayable(true).build())
        .build()

    companion object {
        const val ROOT = "root"
        const val UP_NEXT = "up-next"
        const val PODCASTS = "podcasts"
        const val SHOW = "show:"
        const val RECENT = "recent"

        /** A podcast's list in the car: its newest unplayed episodes. */
        private const val MOST = 50
    }
}
