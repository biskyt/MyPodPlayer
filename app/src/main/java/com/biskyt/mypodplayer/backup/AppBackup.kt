package com.biskyt.mypodplayer.backup

import androidx.room.withTransaction
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Repeated
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.feed.Opml
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.EpisodeState
import com.biskyt.mypodplayer.data.SavedSetting
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.importer.subscribeAll
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/**
 * Everything the app needs to come back as it was (the owner, 2026-12-13): the settings, each podcast with its own
 * settings and learnt clips, each episode's own state, and Up next. Not the database: the feeds give the rest again,
 * so the file is small. Episodes that are only played keep just their guid.
 */
@Serializable
data class AppBackup(
    val version: Int = VERSION,
    val madeAt: Long,
    val settings: List<SavedSetting>,
    val shows: List<Show>,
    /** Up next, in order. */
    val queue: List<Ref>,
) {
    @Serializable
    data class Show(
        val feedUrl: String,
        val title: String,
        val subscribedAt: Long,
        /** A backup from before build 23 has a queue mode in place of a priority: "NEXT" is "Always next". */
        val queueMode: String? = null,
        val priority: Int = Priorities.ofQueueMode(queueMode),
        val playOrder: PlayOrder,
        val autoDownload: Boolean,
        val keepDownloads: Int,
        val ads: AdSettings,
        val clips: List<Repeated.Clip> = emptyList(),
        val speed: Float? = null,
        /** A Hybrid show's first new release (1.1.0). */
        val newSince: Long? = null,
        val episodes: List<Episode> = emptyList(),
    )

    /**
     * An episode's own state. [title], [audioUrl] and [publishedAt] come only with an episode in Up next or with a
     * place, so that it comes back even when its feed no longer lists it.
     */
    @Serializable
    data class Episode(
        val guid: String,
        val played: Boolean = false,
        val positionMs: Long = 0,
        val playedAt: Long? = null,
        val deleted: Boolean = false,
        val segments: List<Segment> = emptyList(),
        /** The scan level that the user chose for this episode, which its found parts skip by. */
        val scan: AdSettings.Scan? = null,
        /** The size of the file in which [segments] were found: a new download of this size keeps them. */
        val bytes: Long? = null,
        val title: String? = null,
        val audioUrl: String? = null,
        val publishedAt: Long? = null,
        val durationMs: Long? = null,
    )

    @Serializable
    data class Ref(val feedUrl: String, val guid: String)

    /** What a restore did, for its message. */
    data class Restored(val shows: Int, val failedShows: List<String>, val episodes: Int, val queued: Int) {
        fun text() = "Restored $shows podcasts and $queued episodes in Up next." +
            if (failedShows.isEmpty()) "" else " Could not read: ${failedShows.joinToString()}."
    }

    companion object {
        const val VERSION = 1
        private val json = Json {
            ignoreUnknownKeys = true
            // Leaves out each value at its default: most episodes are only a guid.
            encodeDefaults = false
        }

        /** The backup as compressed JSON. */
        @OptIn(ExperimentalSerializationApi::class)
        fun encode(backup: AppBackup): ByteArray = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { json.encodeToStream(serializer(), backup, it) }
        }.toByteArray()

        @OptIn(ExperimentalSerializationApi::class)
        fun decode(input: InputStream): AppBackup = GZIPInputStream(input).use { json.decodeFromStream(serializer(), it) }

        /** Makes the backup of the app as it is now. */
        suspend fun make(container: AppContainer): AppBackup {
            val db = container.db
            // The episode that plays has its latest place only as a kept one.
            container.places.settle()
            val queue = container.queue.ids()
            val inQueue = queue.toSet()
            val states = db.episodes().withState()
            val byShow = states.groupBy { it.showId }
            val shows = db.shows().subscribed()
            val feedOf = shows.associate { it.id to it.feedUrl }
            val episodes = states.associateBy { it.id }
            return AppBackup(
                madeAt = System.currentTimeMillis(),
                settings = container.settings.saved(),
                shows = shows.map { s -> show(s, byShow[s.id].orEmpty(), inQueue) },
                queue = queue.mapNotNull { id -> episodes[id]?.let { e -> feedOf[e.showId]?.let { Ref(it, e.guid) } } },
            )
        }

        private fun show(s: ShowEntity, episodes: List<EpisodeState>, inQueue: Set<Long>) = Show(
            feedUrl = s.feedUrl, title = s.title, subscribedAt = s.subscribedAt, priority = s.priority,
            playOrder = s.playOrder, autoDownload = s.autoDownload,
            keepDownloads = s.keepDownloads, ads = s.ads, clips = s.clips, speed = s.speed, newSince = s.newSince,
            episodes = episodes.map { e ->
                val whole = e.id in inQueue || e.positionMs > 0
                Episode(
                    guid = e.guid, played = e.played, positionMs = e.positionMs, playedAt = e.playedAt,
                    deleted = e.download == DownloadState.REMOVED, segments = e.segments, scan = e.scanLevel, bytes = e.scannedBytes,
                    title = e.title.takeIf { whole }, audioUrl = e.audioUrl.takeIf { whole },
                    publishedAt = e.publishedAt.takeIf { whole }, durationMs = e.durationMs.takeIf { whole },
                )
            },
        )

        /**
         * Puts the app back as [backup] has it: the settings, the podcasts (each feed is read again), each episode's
         * state and Up next. Then the episodes that are missing download, and downloads that are no longer needed go.
         */
        suspend fun restore(container: AppContainer, backup: AppBackup, onShow: (String) -> Unit = {}): Restored {
            require(backup.version <= VERSION) { "This backup is from a newer MyPodPlayer. Update the app, then restore it." }
            val db = container.db
            container.settings.restore(backup.settings)
            // The jobs follow the restored settings.
            container.settings.current().let { s ->
                container.jobs.scheduleDailyCheck(s.checkTime, changed = true)
                container.jobs.scheduleBackup(s.backupEvery, changed = true)
            }
            val (ids, failed) = subscribeAll(
                container,
                backup.shows.mapIndexed { i, s -> i.toLong() to Opml.Entry(s.title, s.feedUrl) },
                addNewest = false,
                onShow,
            )
            val refs = mutableMapOf<Ref, Long>()
            var episodes = 0
            backup.shows.forEachIndexed { i, saved ->
                val id = ids[i.toLong()] ?: return@forEachIndexed
                val show = db.shows().get(id) ?: return@forEachIndexed
                db.shows().update(
                    show.copy(
                        priority = Priorities.valid(saved.priority),
                        playOrder = saved.playOrder,
                        autoDownload = saved.autoDownload,
                        keepDownloads = saved.keepDownloads,
                        ads = saved.ads,
                        clips = saved.clips,
                        speed = saved.speed,
                        newSince = saved.newSince,
                        subscribedAt = saved.subscribedAt,
                    ),
                )
                // One transaction for each show: a large library has thousands of episodes.
                db.withTransaction {
                    val known = db.episodes().forShow(id).associateBy { it.guid }
                    val missing = saved.episodes.filter { it.guid !in known }.mapNotNull { missing(id, it) }
                    db.episodes().insertAll(missing)
                    val all = if (missing.isEmpty()) known else db.episodes().forShow(id).associateBy { it.guid }
                    val changed = saved.episodes.mapNotNull { e -> all[e.guid]?.let { apply(it, e) } }
                    db.episodes().updateAll(changed)
                    changed.forEach { refs[Ref(saved.feedUrl, it.guid)] = it.id }
                    episodes += changed.size
                }
            }
            val queue = backup.queue.mapNotNull { refs[it] }
            container.queue.replaceAll(queue)
            container.queue.catchUp(db.shows().subscribed())
            // Every download is in Up next: a download that the backup's Up next does not have is no longer needed.
            db.episodes().downloadsNotQueued().filterNot { container.queue.isPlaying(it) }.forEach { container.deleteDownload(it) }
            container.topUpDownloads()
            return Restored(ids.size, failed, episodes, queue.size)
        }

        /** An episode that the feed no longer lists, from what the backup kept of it. */
        private fun missing(showId: Long, e: Episode) = e.audioUrl?.let { url ->
            EpisodeEntity(
                showId = showId,
                guid = e.guid,
                title = e.title.orEmpty(),
                audioUrl = url,
                publishedAt = e.publishedAt ?: 0,
                durationMs = e.durationMs
            )
        }

        private fun apply(ours: EpisodeEntity, e: Episode) = ours.copy(
            played = e.played,
            positionMs = e.positionMs,
            playedAt = e.playedAt,
            download = if (e.deleted && ours.download == DownloadState.NONE) DownloadState.REMOVED else ours.download,
            segments = e.segments.ifEmpty { ours.segments },
            analysis = if (e.segments.isNotEmpty()) AnalysisState.DONE else ours.analysis,
            scanLevel = e.scan ?: ours.scanLevel,
            scannedBytes = if (e.segments.isNotEmpty()) e.bytes else ours.scannedBytes,
        )
    }
}
