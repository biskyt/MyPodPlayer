package com.biskyt.mypodplayer.importer

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.withTransaction
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.feed.Opml
import com.biskyt.mypodplayer.data.EpisodeEntity
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** What a Podcast Addict backup holds that this app takes: the shows, what was played, and the playlist. */
data class AddictBackup(val shows: List<Show>, val episodes: List<Episode>, val playlist: List<Long>) {
    data class Show(val id: Long, val title: String, val feedUrl: String)

    data class Episode(
        val id: Long,
        val showId: Long,
        val guid: String,
        val title: String,
        val urls: List<String>,
        val played: Boolean,
        val positionMs: Long,
        val playedAt: Long?,
    )
}

/** The outcome of an import, for the screen. */
data class ImportReport(
    val shows: Int,
    val failedShows: List<String>,
    val played: Int,
    val resumed: Int,
    val queued: Int,
    val notFound: Int,
)

/**
 * Reads a Podcast Addict backup (`PodcastAddict_*.backup`: a zip with its SQLite database `podcastAddict.db`).
 * Subscribed shows have `subscribed_status` above 0. Its playlist is `ordered_list` with `type` 1, in `rank` order.
 */
object PodcastAddict {
    private const val DB_NAME = "podcastAddict.db"
    private const val PLAYLIST = 1

    /** Takes the database out of the backup into [dir]. */
    fun extract(input: java.io.InputStream, dir: File): File {
        val out = File(dir, "addict-import.db")
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name.substringAfterLast('/') == DB_NAME) {
                    out.outputStream().use { zip.copyTo(it) }
                    return out
                }
            }
        }
        throw IOException("This is not a Podcast Addict backup: it has no $DB_NAME")
    }

    fun read(file: File): AddictBackup {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        db.use { return read(it) }
    }

    fun read(db: SQLiteDatabase): AddictBackup {
        val shows = db.rawQuery(
            "SELECT _id, COALESCE(NULLIF(custom_name, ''), name, feed_url), feed_url FROM podcasts " +
                "WHERE subscribed_status > 0 AND COALESCE(is_virtual, 0) = 0 AND COALESCE(feed_url, '') != ''",
            null,
        ).rows { c -> AddictBackup.Show(c.getLong(0), c.getString(1), c.getString(2)) }
        val ids = shows.joinToString(",") { it.id.toString() }.ifEmpty { "-1" }
        val episodes = db.rawQuery(
            // Old rows can hold NULL in any column: each text column gets a value.
            "SELECT _id, podcast_id, COALESCE(guid, ''), COALESCE(name, ''), url, download_url, seen_status, " +
                "position_to_resume, playbackDate " +
                "FROM episodes WHERE podcast_id IN ($ids) AND (seen_status = 1 OR position_to_resume > 0 OR _id IN " +
                "(SELECT id FROM ordered_list WHERE type = $PLAYLIST))",
            null,
        ).rows { c ->
            AddictBackup.Episode(
                id = c.getLong(0),
                showId = c.getLong(1),
                guid = c.getString(2),
                title = c.getString(3),
                urls = listOfNotNull(c.getString(4), c.getString(5)).filter { it.isNotBlank() }.distinct(),
                played = c.getInt(6) == 1,
                positionMs = if (c.isNull(7)) 0 else c.getLong(7).coerceAtLeast(0),
                playedAt = c.getLong(8).takeIf { it > 0 },
            )
        }
        val playlist = db.rawQuery("SELECT id FROM ordered_list WHERE type = $PLAYLIST ORDER BY rank", null).rows { it.getLong(0) }
        return AddictBackup(shows, episodes, playlist)
    }

    /** Finds the episode that a Podcast Addict episode is, by its guid, then its address, then its title. */
    fun match(episode: AddictBackup.Episode, known: List<EpisodeEntity>): EpisodeEntity? =
        known.firstOrNull { episode.guid.isNotEmpty() && it.guid == episode.guid }
            ?: known.firstOrNull { it.audioUrl in episode.urls || it.guid in episode.urls }
            ?: known.firstOrNull { episode.title.isNotEmpty() && it.title.equals(episode.title, ignoreCase = true) }

    /** Subscribes to the backup's shows and takes their played marks, places and playlist. */
    suspend fun import(container: AppContainer, backup: AddictBackup, onShow: (String) -> Unit = {}): ImportReport {
        val db = container.db
        val (showIds, failed) = subscribeAll(
            container,
            backup.shows.map {
                it.id to Opml.Entry(it.title, it.feedUrl)
            },
            addNewest = false,
            onShow
        )
        var played = 0
        var resumed = 0
        var notFound = 0
        val matched = mutableMapOf<Long, EpisodeEntity>()
        val byShow = showIds.values.associateWith { db.episodes().forShow(it) }
        db.withTransaction {
            for (episode in backup.episodes) {
                val known = showIds[episode.showId]?.let(byShow::getValue) ?: continue
                val ours = match(episode, known)
                when {
                    ours == null -> notFound++
                    episode.played -> {
                        db.episodes().setPlayed(ours.id, true, episode.playedAt ?: System.currentTimeMillis())
                        played++
                    }
                    else -> {
                        matched[episode.id] = ours
                        if (episode.positionMs > 0) {
                            db.episodes().setPosition(ours.id, episode.positionMs, episode.playedAt ?: System.currentTimeMillis())
                            resumed++
                        }
                    }
                }
            }
        }
        // Played episodes are not in [matched], so the queue holds only what is still to play.
        val queue = backup.playlist.mapNotNull { matched[it] }
        container.queue.replaceAll(queue.map { it.id } + container.queue.ids())
        // Podcasts that play oldest first get their next unplayed episode, now that the played marks are in.
        container.queue.catchUp(showIds.values.mapNotNull { db.shows().get(it) })
        container.topUpDownloads()
        return ImportReport(showIds.size, failed, played, resumed, queue.size, notFound)
    }

    suspend fun importFile(context: Context, container: AppContainer, uri: Uri, onShow: (String) -> Unit): ImportReport {
        val backup = withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
            val file = input.use { extract(it, context.cacheDir) }
            try {
                read(file)
            } finally {
                file.delete()
            }
        }
        return import(container, backup, onShow)
    }
}

/** OPML import and export: every podcast app can read and write it. */
object OpmlFiles {
    suspend fun import(context: Context, container: AppContainer, uri: Uri, onShow: (String) -> Unit): ImportReport {
        val entries = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use(Opml::parse) ?: throw IOException("Cannot open the file")
        }
        val (added, failed) = subscribeAll(container, entries.mapIndexed { i, e -> i.toLong() to e }, addNewest = true, onShow)
        return ImportReport(added.size, failed, 0, 0, 0, 0)
    }

    suspend fun export(context: Context, container: AppContainer, uri: Uri) = withContext(Dispatchers.IO) {
        val text = Opml.write(container.db.shows().subscribed().map { Opml.Entry(it.title, it.feedUrl) })
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
            ?: throw IOException("Cannot write the file")
    }
}

/**
 * Subscribes to many feeds, [PARALLEL] at a time. Gives the app's show id for each key that worked, and the titles of
 * the feeds that could not be read.
 */
private suspend fun subscribeAll(
    container: AppContainer,
    feeds: List<Pair<Long, Opml.Entry>>,
    addNewest: Boolean,
    onShow: (String) -> Unit,
): Pair<Map<Long, Long>, List<String>> {
    val limit = Semaphore(PARALLEL)
    val results = coroutineScope {
        feeds.map { (key, entry) ->
            async {
                limit.withPermit {
                    onShow(entry.title)
                    key to runCatching { container.feeds.subscribe(entry.feedUrl, addNewest) }
                }
            }
        }.awaitAll()
    }
    val ids = results.mapNotNull { (key, result) -> result.getOrNull()?.let { key to it } }.toMap()
    val failed = results.filter { it.second.isFailure }.map { (key, _) -> feeds.first { it.first == key }.second.title }
    return ids to failed
}

private const val PARALLEL = 4

/** Each row of a query, read by [read]. The cursor is closed after. */
private fun <T> Cursor.rows(read: (Cursor) -> T): List<T> = use { c -> buildList { while (c.moveToNext()) add(read(c)) } }
