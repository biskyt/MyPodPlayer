package com.biskyt.mypodplayer

import android.content.Context
import androidx.room.withTransaction
import androidx.work.ExistingWorkPolicy
import com.biskyt.mypodplayer.analysis.Analyzer
import com.biskyt.mypodplayer.analysis.WhisperFiles
import com.biskyt.mypodplayer.analysis.WhisperTranscriber
import com.biskyt.mypodplayer.core.queue.CatchUp
import com.biskyt.mypodplayer.data.AdCheck
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.Directory
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeBrief
import com.biskyt.mypodplayer.data.FeedRepository
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.QueueRepository
import com.biskyt.mypodplayer.data.RETRY_FAILED_MS
import com.biskyt.mypodplayer.data.SettingsRepository
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.work.Jobs
import com.biskyt.mypodplayer.work.partFiles
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient

/** The app's shared parts, made once in [PodApp]. Tests make their own with an in-memory database. */
class AppContainer(
    val context: Context,
    val db: PodDatabase = PodDatabase.open(context),
    val http: OkHttpClient = Http.client(),
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(context)
    val jobs = Jobs(context)
    val queue = QueueRepository(db)
    val whisperFiles = WhisperFiles(context)
    val analyzer = Analyzer(
        db,
        http,
        WhisperTranscriber(context, whisperFiles),
        whisperFiles,
        whisperOn = { settings.current().whisper },
        fetchModel = { jobs.downloadModel() },
    )
    val feeds = FeedRepository(db, http, queue, { settings.current().showDefaults }) { topUpDownloads(it) }
    val directory = Directory(http)
    val adCheck = AdCheck(db, http)

    private val checking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = checking

    suspend fun refreshAll(): Int {
        checking.value = true
        try {
            val count = feeds.refreshAll()
            deletePlayedDownloads()
            // Every show, not only those with new episodes: a show can have unplayed episodes that are not on the phone.
            topUpDownloads()
            return count
        } finally {
            checking.value = false
        }
    }

    suspend fun download(episodeIds: List<Long>) {
        val wifi = settings.current().wifiOnly
        episodeIds.forEach { db.episodes().setDownload(it, DownloadState.QUEUED, 0, null) }
        jobs.download(episodeIds, wifi)
    }

    /** Deletes a download. [byUser]: the automatic downloads then leave the episode until the user downloads it again. */
    suspend fun deleteDownload(episodeId: Long, byUser: Boolean = false) {
        jobs.cancelDownload(episodeId)
        val episode = db.episodes().get(episodeId) ?: return
        db.episodes().setDownload(episodeId, if (byUser) DownloadState.REMOVED else DownloadState.NONE, 0, null)
        episode.filePath?.let { File(it).delete() }
        // A download that stopped part-way keeps its part and size files: they go too.
        partFiles(context, episodeId).forEach { it.delete() }
    }

    /**
     * Keeps the next unplayed episodes of each show that downloads by itself on the phone, up to its "Downloads to
     * keep": the episodes in the queue first, then the others in the show's order. Gives [showIds] to top up only those
     * shows, or null for all.
     */
    suspend fun topUpDownloads(showIds: Set<Long>? = null) {
        val shows = db.shows().subscribed().filter { it.autoDownload && (showIds == null || it.id in showIds) }
        if (shows.isEmpty()) return
        val queued = queue.ids()
        val now = System.currentTimeMillis()
        val episodes = db.episodes().briefs(shows.map { it.id }).groupBy { it.showId }
        val wanted = shows.flatMap { show ->
            val briefs = episodes[show.id].orEmpty()
            val ready = ready(briefs, queued, show)
            briefs.filter { it.id in ready && it.wantsDownload(now) }.map { it.id }
        }
        if (wanted.isNotEmpty()) download(wanted)
    }

    private fun ready(episodes: List<EpisodeBrief>, queued: List<Long>, show: ShowEntity) =
        CatchUp.ready(episodes.map { it.forCatchUp() }, queued, show.playOrder, show.keepDownloads).toSet()

    /**
     * After a download: starts the scan if the show wants it. No download is deleted here: the user's own downloads
     * stay, and played downloads go when they are played (Settings › Delete played downloads).
     */
    suspend fun downloaded(episodeId: Long) {
        val episode = db.episodes().get(episodeId) ?: return
        val show = db.shows().get(episode.showId) ?: return
        if (show.ads.find) analyse(episodeId)
    }

    suspend fun analyse(episodeId: Long) {
        val s = settings.current()
        db.episodes().setAnalysis(episodeId, AnalysisState.WAITING, null)
        jobs.analyse(episodeId, s.analyseWhileCharging, s.wifiOnly)
    }

    /**
     * Starts again the checks and downloads that Android stopped (the charger went, Wi-Fi went, or its time limit
     * passed). Work that still runs is kept.
     */
    suspend fun resumeUnfinished() {
        val s = settings.current()
        val unfinished = db.episodes().unfinished()
        // WorkManager can start the app to run a worker: a scan that still runs stays as it is.
        val running = jobs.activeScans(unfinished.filter { it.analysis == AnalysisState.RUNNING }.map { it.id })
        for (episode in unfinished) {
            if (episode.analysis == AnalysisState.RUNNING && episode.id !in running) {
                db.episodes().setAnalysis(episode.id, AnalysisState.WAITING, null)
                jobs.analyse(episode.id, s.analyseWhileCharging, s.wifiOnly, ExistingWorkPolicy.KEEP)
            }
        }
        // A download that still runs is kept: downloads go in with KEEP.
        val downloads = unfinished.filter { it.download == DownloadState.RUNNING || it.download == DownloadState.QUEUED }
        if (downloads.isNotEmpty()) jobs.download(downloads.map { it.id }, s.wifiOnly)
    }

    /** Marks an episode as played: it leaves the queue, and its download goes if the settings say so. */
    suspend fun markPlayed(episodeId: Long, played: Boolean = true) {
        db.episodes().setPlayed(episodeId, played, System.currentTimeMillis())
        if (!played) return
        queue.remove(episodeId)
        if (settings.current().deletePlayed) deleteDownload(episodeId)
        val show = db.episodes().get(episodeId)?.let { db.shows().get(it.showId) } ?: return
        // A show that plays oldest first now gets its next episode, and a show that downloads its next download.
        queue.catchUp(listOf(show))
        topUpDownloads(setOf(show.id))
    }

    /**
     * Changes a show's settings, then tops up its downloads: its download settings can have changed. The change is made
     * to the row as it is now, so that a change made a moment before (such as the order) stays.
     */
    suspend fun saveShow(showId: Long, change: (ShowEntity) -> ShowEntity) {
        db.withTransaction { db.shows().get(showId)?.let { db.shows().update(change(it)) } }
        topUpDownloads(setOf(showId))
    }

    /** Gives the default show settings to every show. A show whose order changes gets its queue in the new order. */
    suspend fun applyDefaultsToAll() {
        val defaults = settings.current().showDefaults
        val shows = db.shows().subscribed()
        db.withTransaction { shows.forEach { db.shows().update(defaults.applyTo(it)) } }
        shows.filter { it.playOrder != defaults.playOrder }.forEach { feeds.setPlayOrder(it.id, defaults.playOrder, notify = false) }
        topUpDownloads()
    }

    /** Unsubscribes from a show, and deletes its downloads. */
    suspend fun unsubscribe(showId: Long) {
        db.episodes().forShow(showId).filter { it.filePath != null }.forEach { deleteDownload(it.id) }
        feeds.unsubscribe(showId)
    }

    suspend fun deletePlayedDownloads() {
        if (!settings.current().deletePlayed) return
        db.episodes().downloadedAndPlayed().forEach { deleteDownload(it.id) }
    }
}

/**
 * True when the top-up must start this episode's download: it has none, or it failed all its tries more than
 * [RETRY_FAILED_MS] ago. A download that the user deleted (REMOVED) stays deleted.
 */
private fun EpisodeBrief.wantsDownload(now: Long) = when (download) {
    DownloadState.NONE -> true
    DownloadState.FAILED -> (failedAt ?: 0) < now - RETRY_FAILED_MS
    else -> false
}
