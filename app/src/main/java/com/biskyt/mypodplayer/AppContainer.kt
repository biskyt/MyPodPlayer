package com.biskyt.mypodplayer

import android.content.Context
import com.biskyt.mypodplayer.analysis.Analyzer
import com.biskyt.mypodplayer.analysis.SpeechTranscriber
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.Directory
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.FeedRepository
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.QueueRepository
import com.biskyt.mypodplayer.data.SettingsRepository
import com.biskyt.mypodplayer.work.Jobs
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
    val speech = SpeechTranscriber(context)
    val analyzer = Analyzer(db, http, speech) { settings.current().speechOnDevice }
    val feeds = FeedRepository(db, http, queue) { download(it) }
    val directory = Directory(http)

    private val checking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = checking

    suspend fun refreshAll(): Int {
        checking.value = true
        try {
            val count = feeds.refreshAll()
            deletePlayedDownloads()
            return count
        } finally {
            checking.value = false
        }
    }

    suspend fun download(episodes: List<EpisodeEntity>) {
        val wifi = settings.current().wifiOnly
        episodes.forEach { db.episodes().setDownload(it.id, DownloadState.QUEUED, 0, null) }
        jobs.download(episodes.map { it.id }, wifi)
    }

    suspend fun deleteDownload(episodeId: Long) {
        jobs.cancelDownload(episodeId)
        val episode = db.episodes().get(episodeId) ?: return
        episode.filePath?.let { File(it).delete() }
        db.episodes().setDownload(episodeId, DownloadState.NONE, 0, null)
    }

    /** After a download: keeps the show's newest downloads only, and starts the analysis if the show wants it. */
    suspend fun downloaded(episodeId: Long) {
        val episode = db.episodes().get(episodeId) ?: return
        val show = db.shows().get(episode.showId) ?: return
        if (show.keepDownloads > 0) {
            val queued = queue.ids().toSet()
            db.episodes().downloadedFor(show.id)
                .filter { it.id != episodeId && it.id !in queued }
                .drop(show.keepDownloads)
                .forEach { deleteDownload(it.id) }
        }
        if (show.ads.find) analyse(episodeId)
    }

    suspend fun analyse(episodeId: Long) {
        val s = settings.current()
        db.episodes().setAnalysis(episodeId, AnalysisState.WAITING, null)
        jobs.analyse(episodeId, s.analyseWhileCharging, s.wifiOnly)
    }

    /** Marks an episode as played: it leaves the queue, and its download goes if the settings say so. */
    suspend fun markPlayed(episodeId: Long, played: Boolean = true) {
        db.episodes().setPlayed(episodeId, played, System.currentTimeMillis())
        if (!played) return
        queue.remove(episodeId)
        if (settings.current().deletePlayed) deleteDownload(episodeId)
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
