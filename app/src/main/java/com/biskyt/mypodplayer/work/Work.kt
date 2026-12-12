package com.biskyt.mypodplayer.work

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.get
import com.biskyt.mypodplayer.data.getAudio
import java.io.File
import java.io.InputStream
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Starts the app's background work: downloads, analysis and the daily check for new episodes. */
class Jobs(private val context: Context) {
    private val work get() = WorkManager.getInstance(context)

    private fun network(wifiOnly: Boolean = false) =
        Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)

    fun download(episodeIds: List<Long>, wifiOnly: Boolean) {
        val constraints = network(wifiOnly).setRequiresStorageNotLow(true).build()
        for (id in episodeIds) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(EPISODE to id))
                .build()
            work.enqueueUniqueWork("download-$id", ExistingWorkPolicy.KEEP, request)
        }
    }

    fun cancelDownload(episodeId: Long) = work.cancelUniqueWork("download-$episodeId")

    /** The episodes, of [episodeIds], whose scan still waits or runs. One query for them all. */
    suspend fun activeScans(episodeIds: List<Long>): Set<Long> {
        if (episodeIds.isEmpty()) return emptySet()
        val names = episodeIds.associateBy { scanName(it) }
        val query = WorkQuery.Builder.fromUniqueWorkNames(names.keys.toList())
            .addStates(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED))
            .build()
        return withContext(Dispatchers.IO) { work.getWorkInfos(query).get() }.flatMap { it.tags }.mapNotNull { names[it] }.toSet()
    }

    fun analyse(episodeId: Long, whileCharging: Boolean, wifiOnly: Boolean, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val constraints = network(wifiOnly).setRequiresCharging(whileCharging).setRequiresBatteryNotLow(true).build()
        val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(EPISODE to episodeId))
            .addTag(scanName(episodeId))
            .build()
        work.enqueueUniqueWork(scanName(episodeId), policy, request)
    }

    /**
     * The daily check at [time]. [changed] true starts the schedule again from the new time. Otherwise a schedule that
     * is already there stays, so that opening the app does not move it.
     */
    fun scheduleDailyCheck(time: DailyTime, changed: Boolean) {
        val now = System.currentTimeMillis()
        val delay = time.nextAfter(now, ZoneId.systemDefault()) - now
        // No flex window: with one, WorkManager runs the first check a day late, and each check early.
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(network().build())
            .build()
        val policy = if (changed) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP
        work.enqueueUniquePeriodicWork(DAILY, policy, request)
    }

    fun checkNow() {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(network().build()).build()
        work.enqueueUniqueWork("check-now", ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        const val EPISODE = "episode"

        fun scanName(episodeId: Long) = "analyse-$episodeId"
        const val DAILY = "daily-check"
    }
}

private val Context.container get() = (applicationContext as PodApp).container

/** Checks every show for new episodes, then queues and downloads them. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.container.refreshAll()
        return Result.success()
    }
}

/** Downloads one episode to the app's own storage. A failed download starts again from the start. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val id = inputData.getLong(Jobs.EPISODE, -1)
        val episode = c.db.episodes().get(id) ?: return Result.failure()
        if (episode.download == DownloadState.DONE && episode.filePath?.let { File(it).exists() } == true) return Result.success()
        val show = c.db.shows().get(episode.showId) ?: return Result.failure()
        val dir = File(applicationContext.getExternalFilesDir(null) ?: applicationContext.filesDir, "episodes").apply { mkdirs() }
        val ext = extension(episode.audioUrl, episode.mimeType)
        val file = File(dir, "${episode.id}.$ext")
        val part = File(dir, "${episode.id}.$ext.part")
        c.db.episodes().setDownload(id, DownloadState.RUNNING, 0, null)
        return try {
            val bytes = withContext(Dispatchers.IO) {
                c.http.getAudio(episode.audioUrl, show.ads.withoutInsertedAds).use { response ->
                    // The compare later asks with the other request: it must know which one the host took.
                    c.db.episodes().setRequestWithoutAds(id, response.request.header("User-Agent") == Http.libraryAgent)
                    copy(response.body!!.byteStream(), part) { done -> c.db.episodes().setDownload(id, DownloadState.RUNNING, done, null) }
                }
            }
            if (!part.renameTo(file)) error("Could not save the file")
            c.db.episodes().setDownload(id, DownloadState.DONE, bytes, file.path)
            c.downloaded(id)
            Result.success()
        } catch (e: CancellationException) {
            part.delete()
            // The coroutine is cancelled: the database write needs its own context to run.
            withContext(NonCancellable) { c.db.episodes().setDownload(id, DownloadState.NONE, 0, null) }
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w(TAG, "Download of episode $id failed", e)
            part.delete()
            c.db.episodes().setDownload(id, DownloadState.FAILED, 0, null)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    /**
     * Copies the download to [file], and reports the bytes so far at most once in [PROGRESS_MS]: each report makes the
     * lists read the database again. Gives the bytes in all.
     */
    private suspend fun copy(input: InputStream, file: File, progress: suspend (Long) -> Unit): Long {
        var done = 0L
        val throttle = Throttle(PROGRESS_MS)
        file.outputStream().buffered().use { out ->
            input.use {
                val buf = ByteArray(64 * 1024)
                var n = it.read(buf)
                while (n >= 0) {
                    out.write(buf, 0, n)
                    done += n
                    if (throttle.due()) progress(done)
                    n = it.read(buf)
                }
            }
        }
        return done
    }

    private companion object {
        const val TAG = "DownloadWorker"
    }
}

/** Finds the parts of a downloaded episode to skip. */
class AnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val id = inputData.getLong(Jobs.EPISODE, -1)
        val episode = c.db.episodes().get(id) ?: return Result.failure()
        val show = c.db.shows().get(episode.showId) ?: return Result.failure()
        if (episode.download != DownloadState.DONE) return Result.failure()
        c.db.episodes().setAnalysis(id, AnalysisState.RUNNING, null)
        return try {
            val throttle = Throttle(PROGRESS_MS)
            var lastStep = ""
            val outcome = c.analyzer.analyse(episode, show) { step, done ->
                // Each save makes the lists read again: at most once a second, and always at a new step.
                if (throttle.due(force = step != lastStep)) {
                    lastStep = step
                    c.db.episodes().setAnalysisProgress(id, step, done)
                }
            }
            // Segments that the user marked stay, merged with the found ones.
            val kept = episode.segments.filter { it.source == SegmentSource.USER }
            c.db.episodes().setSegments(id, Segments.merge(outcome.segments + kept), outcome.notes.joinToString("\n").ifEmpty { null })
            Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) { c.db.episodes().setAnalysis(id, AnalysisState.WAITING, null) }
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            c.db.episodes().setAnalysis(id, AnalysisState.FAILED, e.message)
            Result.failure()
        }
    }
}

/**
 * The file name's extension for a download: the last part of the address's path, else the type. Tracking addresses
 * often have no extension (`https://dts.example/redirect.mp3/host.example/ep`).
 */
internal fun extension(url: String, mimeType: String?): String {
    val last = url.toHttpUrlOrNull()?.pathSegments?.lastOrNull().orEmpty()
    val fromPath = last.substringAfterLast('.', "").lowercase()
    if (fromPath.length in 2..4 && fromPath.all { it.isLetterOrDigit() }) return fromPath
    return when {
        mimeType == null -> "mp3"
        "mp4" in mimeType || "m4a" in mimeType || "aac" in mimeType -> "m4a"
        "ogg" in mimeType || "opus" in mimeType -> "ogg"
        else -> "mp3"
    }
}

/** Progress is saved at most this often: each save makes the lists read the database again. */
private const val PROGRESS_MS = 1_000L

/** Says when [everyMs] has passed since the last time that it said yes. */
private class Throttle(private val everyMs: Long) {
    private var last = 0L

    fun due(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - last <= everyMs) return false
        last = now
        return true
    }
}
