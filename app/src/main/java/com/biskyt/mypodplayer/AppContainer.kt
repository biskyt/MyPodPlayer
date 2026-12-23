package com.biskyt.mypodplayer

import android.content.Context
import android.os.Build
import androidx.room.withTransaction
import com.biskyt.mypodplayer.analysis.Analyzer
import com.biskyt.mypodplayer.analysis.ScanLog
import com.biskyt.mypodplayer.analysis.ScanModels
import com.biskyt.mypodplayer.analysis.WhisperFiles
import com.biskyt.mypodplayer.analysis.WhisperTranscriber
import com.biskyt.mypodplayer.backup.AppBackup
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.core.queue.CatchUp
import com.biskyt.mypodplayer.core.queue.HybridLimit
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.data.AdCheck
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.Directory
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeBrief
import com.biskyt.mypodplayer.data.FeedRepository
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.IN_QUEUE
import com.biskyt.mypodplayer.data.IN_UP_NEXT
import com.biskyt.mypodplayer.data.LiveProgress
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.QueueRepository
import com.biskyt.mypodplayer.data.RETRY_FAILED_MS
import com.biskyt.mypodplayer.data.SQL_CHUNK
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.data.SettingsRepository
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.player.LastPlayed
import com.biskyt.mypodplayer.player.PlaceKeeper
import com.biskyt.mypodplayer.player.PlaybackEvents
import com.biskyt.mypodplayer.player.Removed
import com.biskyt.mypodplayer.player.SkipLog
import com.biskyt.mypodplayer.work.Jobs
import com.biskyt.mypodplayer.work.episodeFiles
import com.biskyt.mypodplayer.work.episodesDir
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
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

    /** The player's place and the progress of downloads and scans, as they are now. */
    val live = LiveProgress()
    val places = PlaceKeeper(db, live)
    val queue = QueueRepository(db) { LastPlayed.get(context) }.also { it.onAdded = { ids -> downloadIntoUpNext(ids) } }

    /** Each speech model's files on the phone. The app chooses the model itself ([speechModel]). */
    val speechFiles = SpeechModel.entries.associateWith { WhisperFiles(context, it) }
    val scanModels = ScanModels(context)

    /** Every model that the app downloads: `ModelWorker` finds one by its key. */
    val modelFiles: List<com.biskyt.mypodplayer.analysis.ModelFiles> = speechFiles.values + scanModels
    val scanLog = ScanLog(context)
    val skipLog = SkipLog(context, scope)
    val whisper = WhisperTranscriber(context, speechFiles, scanLog::add)

    /** A scan's analysis and the speech test take turns with the NPU and the processor. */
    val transcriptGate = Mutex()

    val analyzer = Analyzer(
        db,
        http,
        whisper,
        scanLog::add,
        whisperOn = { settings.current().whisper },
        speechModel = { speechModel(settings.current()) },
        fetchModel = jobs::download,
        npuFailed = { npuFailed() },
        scanModels = scanModels,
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

    /** Downloads episodes. Each goes into the queue as its download starts: the queue is the app's one list. */
    suspend fun download(episodeIds: List<Long>) = download(episodeIds, intoUpNext = true)

    /** [intoUpNext] false: the episodes are in Up next already, and the show's other downloads stay where they are. */
    private suspend fun download(episodeIds: List<Long>, intoUpNext: Boolean) {
        val wifi = settings.current().wifiOnly
        if (episodeIds.isEmpty()) return
        db.episodes().setDownloadsWaiting(episodeIds)
        if (intoUpNext) queue.addDownloads(db.episodes().showIdsOf(episodeIds))
        jobs.download(episodeIds, wifi)
    }

    /** Deletes a download. [byUser]: the automatic downloads then leave the episode until the user downloads it again. */
    suspend fun deleteDownload(episodeId: Long, byUser: Boolean = false) {
        jobs.cancelDownload(episodeId)
        val episode = db.episodes().get(episodeId) ?: return
        db.episodes().setDownload(episodeId, if (byUser) DownloadState.REMOVED else DownloadState.NONE, 0, null)
        db.episodes().cancelScan(episodeId)
        episode.filePath?.let { File(it).delete() }
        // A download that stopped part-way keeps its part and size files, and a scan keeps its transcript: they go too.
        episodeFiles(context, episodeId).forEach { it.delete() }
    }

    /**
     * Keeps the next unplayed episodes of each show with sync on on the phone: every one in Up next (the owner,
     * 2026-12-14: nothing in Up next streams), then the others in the show's order, up to its "Episodes to keep" in all.
     * A Hybrid show follows its own rule (`CatchUp.hybridPlan`, the owner, 2026-12-15): its new releases can go past
     * that number by Settings › Extra episodes for Hybrid, and then its back-catalogue downloads that play last go.
     * Gives [showIds] to top up only those shows, or null for all.
     */
    suspend fun topUpDownloads(showIds: Set<Long>? = null) {
        val shows = db.shows().subscribed().filter { it.autoDownload && (showIds == null || it.id in showIds) }
        if (shows.isEmpty()) return
        val queued = queue.ids()
        val now = System.currentTimeMillis()
        val episodes = db.episodes().briefs(shows.map { it.id }).groupBy { it.showId }
        val extra = settings.current().hybridExtra
        // The episode that plays finishes, and those that the user put in Up next stay (the owner, 2026-12-15).
        val stays = db.queue().items().filter { it.pinned }.map { it.episodeId }.toSet() + setOfNotNull(queue.playingId())
        val remove = mutableListOf<Long>()
        val wanted = shows.flatMap { show ->
            val briefs = episodes[show.id].orEmpty()
            if (show.playOrder == PlayOrder.HYBRID) {
                val plan = CatchUp.hybridPlan(
                    briefs.map { it.forCatchUp() },
                    have = briefs.filter { it.download in IN_QUEUE }.map { it.id }.toSet(),
                    blocked = briefs.filter { it.download !in IN_QUEUE && !it.wantsDownload(now) }.map { it.id }.toSet(),
                    stays = stays,
                    limit = HybridLimit(show.keepDownloads, extra, show.newSince),
                )
                remove += plan.remove
                plan.download
            } else {
                val ready = ready(briefs, queued, show)
                briefs.filter { it.id in ready && it.wantsDownload(now) }.map { it.id }
            }
        }
        if (wanted.isNotEmpty()) download(wanted)
        // Back-catalogue downloads that make room for new releases: they can come back when there is room again (NONE,
        // not REMOVED), and keep their found parts for a download of the same file (`downloaded`).
        if (remove.isNotEmpty()) {
            queue.removeAll(remove)
            remove.forEach { deleteDownload(it) }
        }
    }

    private fun ready(episodes: List<EpisodeBrief>, queued: List<Long>, show: ShowEntity) =
        CatchUp.ready(episodes.map { it.forCatchUp() }, queued, show.playOrder, show.keepDownloads).toSet()

    /**
     * After a download: the scan starts if the show wants it. The episode is in the queue already, from its start.
     * No download is deleted here: the user's own downloads stay, and played downloads go when they are played
     * (Settings › Delete played downloads).
     *
     * An episode that has found parts already (a restore, or a new download of it) needs no heavy scan when they still
     * fit (the owner, 2026-12-14): the same file (the same size) keeps them as they are. A show on "Detect" whose old
     * scan had a compare compares only, and the parts move with the new file's inserted adverts ([ShowTime]). Else the
     * file is scanned again.
     */
    suspend fun downloaded(episodeId: Long) {
        val episode = db.episodes().get(episodeId) ?: return
        val show = db.shows().get(episode.showId) ?: return
        val found = episode.segments.any { it.source != SegmentSource.USER }
        val compared = episode.segments.any { it.source == SegmentSource.COMPARE }
        when {
            found && episode.scannedBytes == episode.downloadedBytes -> return
            // Only parts from a scan with a compare: without one, the old file's inserted adverts are not known.
            compared && show.ads.insertion == AdSettings.Insertion.DETECT -> {
                db.episodes().setMoveMarkers(episodeId)
                analyse(episodeId)
            }
            show.ads.forEpisode(episode.scanLevel).scans -> analyse(episodeId)
        }
    }

    /**
     * Starts the download of each of [episodeIds] that has none: they went into Up next, where nothing streams (the
     * owner, 2026-12-14). The queue calls this for every way in ([QueueRepository.onAdded]).
     */
    suspend fun downloadIntoUpNext(episodeIds: List<Long>) =
        download(db.episodes().briefsOf(episodeIds).filter { it.download !in IN_QUEUE }.map { it.id }, intoUpNext = false)

    /**
     * A repair for older data, when the app opens: Up next's episodes that have no download start one. A download that
     * the user deleted (REMOVED) stays deleted.
     */
    suspend fun downloadUpNext() {
        val now = System.currentTimeMillis()
        download(db.queue().withoutDownload().filter { it.wantsDownload(now) }.map { it.id })
    }

    /**
     * Puts every unplayed download that is not in the queue into the queue: each time the app opens. Only the shows
     * that have such a download are read: most times there is none, and the app then reads no episode.
     */
    suspend fun queueAllDownloads() = queue.addDownloads(db.episodes().showsToQueue())

    /**
     * Takes an episode out of the queue. Every unplayed download is in the queue, so its download goes too: the
     * top-up then leaves it (REMOVED). The player's own episode goes too (the owner, 2026-12-21: "If the episode is
     * currently playing, it should immediately stop playing, and playback should switch to the next available item"):
     * the player goes on with the next downloaded episode in Up next, or stops when there is none.
     */
    suspend fun removeFromQueue(episodeId: Long) {
        val inQueue = episodeId in queue.ids()
        if (queue.playingId() == episodeId) {
            // Read first, as at an episode's end: the episode then leaves the queue. A preview has no next one.
            val next = if (inQueue) queue.nextAfter(episodeId)?.takeIf { it != episodeId } else null
            if (next == null) LastPlayed.clear(context) else LastPlayed.set(context, next)
            queue.stoppedPlaying()
            PlaybackEvents.removals.tryEmit(Removed(episodeId, next))
        }
        if (inQueue) queue.remove(episodeId)
        // Delete on an episode that left Up next (played, with "Delete played downloads" off) deletes its download too.
        // A failed download's part goes, and it is REMOVED, so that the next try does not bring it back.
        if (db.episodes().get(episodeId)?.download in IN_UP_NEXT) deleteDownload(episodeId, byUser = true)
    }

    suspend fun analyse(episodeId: Long) = analyse(listOf(episodeId))

    /**
     * A scan that the user starts from the episode's menu, at [level] in place of the podcast's (the owner, 2026-12-14:
     * always a light and a full scan). The episode keeps the level: its skips follow it too.
     */
    suspend fun analyse(episodeId: Long, level: AdSettings.Scan) {
        db.episodes().setScanLevel(episodeId, level)
        analyse(listOf(episodeId))
    }

    /** Sets the scans of [episodeIds] to wait, and starts the scan worker, which scans them one after another. */
    private suspend fun analyse(episodeIds: List<Long>) {
        if (episodeIds.isEmpty()) return
        db.episodes().setScansWaiting(episodeIds)
        startScans()
    }

    /** Starts the scan worker, if it does not wait or run already. */
    suspend fun startScans() {
        val s = settings.current()
        jobs.scans(s.analyseWhileCharging, s.wifiOnly)
    }

    /**
     * Puts every download with no finished scan in the scan line, in one go: never scanned, waiting, or failed. The
     * scan that runs now goes on. The scans then wait for the charging and Wi-Fi settings. Gives the number put in line.
     */
    suspend fun scanAllDownloads(): Int {
        val ids = db.episodes().unscanned()
        analyse(ids)
        return ids.size
    }

    /**
     * Stops the scan that runs and every scan that waits, older scan jobs too. Their episodes go back to "not scanned".
     * The user can then scan one episode (its menu's "Scan for adverts now").
     */
    suspend fun stopAllScans() {
        jobs.stopScans()
        db.episodes().stopAllScans()
    }

    /** When this app was installed or last updated: an NPU failure counts only until the next update. */
    private val installedAt by lazy { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }

    /** The speech model for this phone: Qualcomm's on the Snapdragon 8 Gen 3, unless its NPU failed; else the CPU model. */
    fun speechModel(s: Settings) =
        SpeechModel.forPhone(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null, s.npuFailedFor == installedAt)

    /** The NPU model did not start: the CPU model until the next update, and the NPU model's files go. */
    private suspend fun npuFailed() {
        settings.update { it.copy(npuFailedFor = installedAt) }
        withContext(Dispatchers.IO) { speechFiles.getValue(SpeechModel.QUALCOMM_TINY).dir.deleteRecursively() }
    }

    /**
     * Deletes the files of the speech models that the app no longer has (they were for tests, up to build 11), and the
     * old speech test's report: up to 600 MB.
     */
    suspend fun removeOldModels() = withContext(Dispatchers.IO) {
        val files = context.filesDir
        (OLD_MODEL_FOLDERS.map { File(files, it) } + File(files, "reports")).forEach { it.deleteRecursively() }
    }

    /** The step of a restore that runs, for the screen; null when none runs. A backup waits for it. */
    val restoring = MutableStateFlow<String?>(null)

    /** Each restore's outcome, for a message. */
    val restored = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /**
     * Restores [backup] in the app's own scope, so that it ends even when the screen turns or the Fold opens. One
     * restore at a time.
     */
    fun startRestore(backup: AppBackup) {
        if (!restoring.compareAndSet(null, "Starting…")) return
        scope.launch {
            val outcome = runCatching { AppBackup.restore(this@AppContainer, backup) { restoring.value = it } }
            restoring.value = null
            restored.tryEmit(outcome.fold({ it.text() }, { "The restore did not work: ${it.message}" }))
        }
    }

    /**
     * Deletes the files that nothing uses (the owner, 2026-12-13: 3.6 GB for 51 episodes): a compare's second copy that a
     * stopped scan left, and the files of episodes that have no download. A scan that runs keeps its copy.
     */
    suspend fun removeLeftovers() {
        val now = System.currentTimeMillis()
        val keep = db.episodes().idsWithFiles().toSet()
        val scanning = db.episodes().scanning().toSet()
        withContext(Dispatchers.IO) {
            episodesDir(context).listFiles()?.forEach { f ->
                val id = f.name.substringBefore('.').toLongOrNull() ?: return@forEach
                // A file changed in the last minutes can belong to a download or a scan that started after the reads above.
                if (now - f.lastModified() < LEFTOVER_AGE_MS) return@forEach
                if (id !in keep || (f.name.endsWith(".compare") && id !in scanning)) f.delete()
            }
        }
    }

    /** What the app keeps on the phone, in bytes (Settings › Storage). */
    data class StorageUse(val episodes: Long, val speechModel: Long, val other: Long)

    suspend fun storageUse() = withContext(Dispatchers.IO) {
        val episodes = bytes(episodesDir(context))
        // The speech models and the scans' sound and text models.
        val model = speechFiles.values.sumOf { bytes(it.dir) } + bytes(scanModels.dir)
        val all = listOfNotNull(context.filesDir, context.cacheDir, context.getExternalFilesDir(null)).sumOf(::bytes)
        StorageUse(episodes, model, (all - episodes - model).coerceAtLeast(0))
    }

    private fun bytes(dir: File) = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /**
     * Starts again the checks and downloads that Android stopped (the charger went, Wi-Fi went, or its time limit
     * passed). With scans that wait or run, the scan worker starts if it does not wait or run already: so no scan is
     * left with no worker. Work that still waits or runs is kept.
     */
    suspend fun resumeUnfinished() {
        val s = settings.current()
        val unfinished = db.episodes().unfinished()
        if (unfinished.any { it.download == DownloadState.DONE && it.analysis in listOf(AnalysisState.WAITING, AnalysisState.RUNNING) }) {
            startScans()
        }
        // A download that still runs is kept: downloads go in with KEEP.
        val downloads = unfinished.filter { it.download == DownloadState.RUNNING || it.download == DownloadState.QUEUED }
        if (downloads.isNotEmpty()) jobs.download(downloads.map { it.id }, s.wifiOnly)
    }

    /** Marks an episode as played or not played. */
    suspend fun markPlayed(episodeId: Long, played: Boolean = true) {
        markPlayed(listOf(episodeId), played)
    }

    /**
     * Marks a show's episodes published at [upTo] or before (all of them by default) as played or not played, to start
     * a podcast part-way through or to start it again. [except] stays as it is: the episode that plays now. Gives the
     * number marked.
     */
    suspend fun markShowPlayed(showId: Long, played: Boolean, upTo: Long = Long.MAX_VALUE, except: Long? = null): Int {
        val ids = db.episodes().briefs(listOf(showId))
            .filter { it.played != played && it.publishedAt <= upTo && it.id != except }
            .map { it.id }
        markPlayed(ids, played)
        return ids.size
    }

    /**
     * Marks episodes as played or not played. Played episodes leave the queue, and their downloads go if the settings
     * say so, so the app does not download or queue them again. Then each show's queue and downloads are topped up: a
     * show that plays oldest first gets its next episode, and a show that downloads its next download.
     */
    private suspend fun markPlayed(ids: List<Long>, played: Boolean) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val episodes = db.withTransaction {
            ids.chunked(SQL_CHUNK).flatMap {
                db.episodes().setPlayedAll(it, played, now)
                db.episodes().briefsOf(it)
            }
        }
        val showIds = episodes.map { it.showId }.distinct()
        if (played) {
            queue.removePlayed(ids)
            // A download that the user deleted stays REMOVED. Any other gets its files deleted, also a failed one's part.
            if (settings.current().deletePlayed) {
                episodes.filter { it.download != DownloadState.REMOVED }.forEach { deleteDownload(it.id) }
            }
        } else {
            // Downloads kept after their play go back into Up next: every download is in the queue.
            queue.addDownloads(showIds)
        }
        val shows = showIds.mapNotNull { db.shows().get(it) }
        queue.catchUp(shows)
        topUpDownloads(shows.map { it.id }.toSet())
    }

    /**
     * Changes a show's settings, then tops up its downloads: its download settings can have changed. The change is made
     * to the row as it is now, so that a change made a moment before (such as the order) stays. A new priority gives
     * the show's episodes in Up next new turns at once.
     */
    suspend fun saveShow(showId: Long, change: (ShowEntity) -> ShowEntity) {
        val before = db.withTransaction {
            db.shows().get(showId)?.also { db.shows().update(change(it)) }
        }
        val after = db.shows().get(showId)
        if (before != null && after?.priority != before.priority) queue.takeNewTurns(listOf(showId))
        // A new scan level is the user's choice for every episode: the next scan of each one uses it.
        if (before != null && after != null && after.ads.scan != before.ads.scan) db.episodes().clearScanLevels(listOf(showId))
        topUpDownloads(setOf(showId))
    }

    /** Gives the default show settings to every show. A show whose order changes gets its queue in the new order. */
    suspend fun applyDefaultsToAll() {
        val defaults = settings.current().showDefaults
        val shows = db.shows().subscribed()
        db.withTransaction { shows.forEach { db.shows().update(defaults.applyTo(it)) } }
        db.episodes().clearScanLevels(shows.filter { defaults.applyTo(it).ads.scan != it.ads.scan }.map { it.id })
        shows.filter { it.playOrder != defaults.playOrder }.forEach { feeds.setPlayOrder(it.id, defaults.playOrder, notify = false) }
        queue.takeNewTurns(shows.filter { it.priority != defaults.priority }.map { it.id })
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

/** Builds 7 to 11's test models, and build 12 to 20's Qualcomm Whisper-Base (build 21 has Whisper-Tiny). */
private val OLD_MODEL_FOLDERS = listOf("whisper", "whisper-wav2vec2", "whisper-qualcomm_base")

/** A file newer than this is never a leftover: its work can have started a moment ago. */
private const val LEFTOVER_AGE_MS = 10 * 60_000L
