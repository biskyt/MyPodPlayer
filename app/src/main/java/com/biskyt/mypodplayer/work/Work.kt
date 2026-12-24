package com.biskyt.mypodplayer.work

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.analysis.ModelFiles
import com.biskyt.mypodplayer.analysis.ModelNotReady
import com.biskyt.mypodplayer.analysis.SoundLost
import com.biskyt.mypodplayer.analysis.WhisperFiles
import com.biskyt.mypodplayer.backup.AppBackup
import com.biskyt.mypodplayer.backup.BackupFiles
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.ads.ShowTime
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.BackupSchedule
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.HttpException
import com.biskyt.mypodplayer.data.LiveProgress
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.data.fileSize
import com.biskyt.mypodplayer.data.get
import com.biskyt.mypodplayer.data.getAudio
import java.io.File
import java.io.InputStream
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_S, TimeUnit.SECONDS)
                .build()
            work.enqueueUniqueWork("download-$id", ExistingWorkPolicy.KEEP, request)
        }
    }

    fun cancelDownload(episodeId: Long) = work.cancelUniqueWork("download-$episodeId")

    /**
     * Starts the scan worker, which scans the waiting downloads one after another (see [AnalysisWorker]). KEEP leaves a
     * worker that waits or runs: it finds the new waiting scans itself.
     */
    fun scans(whileCharging: Boolean, wifiOnly: Boolean) {
        val constraints = network(wifiOnly).setRequiresCharging(whileCharging).setRequiresBatteryNotLow(true).build()
        val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_S, TimeUnit.SECONDS)
            .build()
        work.enqueueUniqueWork(SCANS, ExistingWorkPolicy.KEEP, request)
    }

    /** Stops every scan job: the one that waits or runs, and older ones. WorkManager tags each with the worker's class. */
    fun stopScans() = work.cancelAllWorkByTag(AnalysisWorker::class.java.name)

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

    /** Downloads a model's files (a speech model, or the scans' sound and text models), once, on Wi-Fi. */
    fun download(files: ModelFiles) {
        val request = OneTimeWorkRequestBuilder<ModelWorker>()
            .setConstraints(network(wifiOnly = true).setRequiresStorageNotLow(true).build())
            .setInputData(workDataOf(MODEL_NAME to files.key))
            .build()
        work.enqueueUniqueWork(files.key, ExistingWorkPolicy.KEEP, request)
    }

    /** Makes a backup every [schedule]'s days, or never. */
    fun scheduleBackup(schedule: BackupSchedule, changed: Boolean) {
        if (schedule == BackupSchedule.OFF) {
            work.cancelUniqueWork(BACKUP)
            return
        }
        val request = PeriodicWorkRequestBuilder<BackupWorker>(schedule.days.toLong(), TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        val policy = if (changed) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP
        work.enqueueUniquePeriodicWork(BACKUP, policy, request)
    }

    fun backUpNow() = work.enqueueUniqueWork(BACKUP_NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().build())

    fun checkNow() {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(network().build()).build()
        work.enqueueUniqueWork("check-now", ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        const val EPISODE = "episode"

        const val SCANS = "scans"
        const val DAILY = "daily-check"
        const val BACKUP = "backup"
        const val BACKUP_NOW = "backup-now"
        const val MODEL_NAME = "model"

        /** The download of one speech model. */
        fun modelWork(model: SpeechModel) = "model-${model.name}"

        /** The first wait before a try again: 30 s, then 60 s, 2 min, 4 min and so on. */
        const val BACKOFF_S = 30L
        const val PROGRESS = "progress"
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

/**
 * Downloads one episode to the app's own storage. It runs in the foreground, so that Android does not stop it. A
 * download that stopped part-way continues from where it stopped (see [resume]). A host that sends nothing for 60 s
 * (the HTTP read time-out) makes the download fail and try again later, with longer gaps each time.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val id = inputData.getLong(Jobs.EPISODE, -1)
        val episode = c.db.episodes().get(id) ?: return Result.failure()
        if (episode.download == DownloadState.DONE && episode.filePath?.let { File(it).exists() } == true) return Result.success()
        val show = c.db.shows().get(episode.showId) ?: return Result.failure()
        val dir = episodesDir(applicationContext).apply { mkdirs() }
        val ext = extension(episode.audioUrl, episode.mimeType)
        val file = File(dir, "${episode.id}.$ext")
        val part = File(dir, "${episode.id}.$ext.part")
        c.db.episodes().setDownload(id, DownloadState.RUNNING, part.length(), null)
        val note = Foreground.downloadNote(id)
        Foreground.show(this, note, "Download: ${episode.title}")
        return try {
            val bytes = withContext(Dispatchers.IO) {
                val resumed = resume(part) { range -> c.http.getAudio(episode.audioUrl, show.ads.askWithoutAds, range) }
                // The compare later asks with the other request: it must know which one the host took.
                val agent = resumed.response.request.header("User-Agent")
                c.db.episodes().setRequestWithoutAds(id, agent == Http.libraryAgent)
                resumed.response.use {
                    copy(it.body!!.byteStream(), part, append = resumed.appends) { done ->
                        c.live.download(id, done)
                        Foreground.show(this@DownloadWorker, note, "Download: ${episode.title}", resumed.share(done))
                    }
                }
            }
            if (!part.renameTo(file)) error("Could not save the file")
            sizeFile(part).delete()
            // The file's own length: a resumed download's copy can count only the part that it added.
            c.db.episodes().setDownloaded(id, file.length().takeIf { it > 0 } ?: bytes, file.path)
            c.downloaded(id)
            Result.success()
        } catch (e: CancellationException) {
            // Android stopped the work: the part stays, so that the next try goes on from it.
            withContext(NonCancellable) { c.db.episodes().requeue(id, part.length()) }
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w(TAG, "Download of episode $id failed", e)
            if (runAttemptCount + 1 < MAX_TRIES) {
                c.db.episodes().requeue(id, part.length())
                Result.retry()
            } else {
                part.delete()
                sizeFile(part).delete()
                c.db.episodes().setDownloadFailed(id, failure(e), System.currentTimeMillis())
                Result.failure()
            }
        } finally {
            c.live.download(id, null)
        }
    }

    private companion object {
        const val TAG = "DownloadWorker"
        const val MAX_TRIES = 5
    }
}

/** Where downloaded episodes go: the app's own storage. */
internal fun episodesDir(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "episodes")

/** An episode's kept transcript, as WebVTT subtitles (Settings › Keep transcripts). */
fun transcriptFile(context: Context, episodeId: Long) = File(episodesDir(context), "$episodeId.vtt")

/** The files that go with an episode's download: a part and its size (stopped part-way), and the kept transcript. */
internal fun episodeFiles(context: Context, episodeId: Long): List<File> =
    episodesDir(context).listFiles { f -> f.name.startsWith("$episodeId.") && listOf(".part", ".size", ".vtt").any { f.name.endsWith(it) } }
        ?.toList()
        .orEmpty()

/** Beside a part of a download: the whole file's size, as the host first gave it. */
private fun sizeFile(part: File) = File(part.path.removeSuffix(".part") + ".size")

/** Why a download failed, in words for the user. */
internal fun failure(e: Exception): String = when (e) {
    is HttpException -> "The host answered with error ${e.code}."
    is java.net.SocketTimeoutException -> "The host stopped sending for a minute."
    is java.net.UnknownHostException -> "The phone could not find the host. Check the internet connection."
    is java.io.IOException -> "The connection broke: ${e.message ?: e.javaClass.simpleName}."
    else -> e.message ?: e.javaClass.simpleName
}

/** The answer to use for a download. [appends] is true when it is the rest of a part. [size] is the whole file's size. */
private class Resumed(val response: okhttp3.Response, val appends: Boolean, val size: Long?) {
    /** How much of the file [done] bytes are, from 0 to 1, when the size is known. */
    fun share(done: Long): Float? = size?.takeIf { it > 0 }?.let { done.toFloat() / it }
}

/**
 * Asks for the rest of a download that stopped part-way, or for the whole file. [fetch] gets the Range header, or
 * null. A part goes on only when the host sends the rest (206) of a file of the same size as before. A host that puts
 * adverts in can send another file each time, and two halves of different files must never be joined.
 */
private suspend fun resume(part: File, fetch: suspend (range: String?) -> okhttp3.Response): Resumed {
    val total = sizeFile(part)
    val have = part.length()
    val known = total.takeIf { it.exists() }?.readText()?.toLongOrNull()
    if (have > 0 && known != null) {
        // A host can refuse the range with an error (416 when the part is whole): then the whole file comes again.
        val response = try {
            fetch("bytes=$have-")
        } catch (_: HttpException) {
            null
        }
        val size = response?.fileSize()
        if (response?.code == PARTIAL && size == known) return Resumed(response, appends = true, size = known)
        response?.close()
    }
    part.delete()
    val response = fetch(null)
    val size = response.body?.contentLength()?.takeIf { it > 0 }
    total.writeText((size ?: -1).toString())
    return Resumed(response, appends = false, size = size)
}

/** The HTTP answer with the rest of a file (Partial Content). */
private const val PARTIAL = 206

/**
 * Copies a download to [file], and reports the bytes so far at most once in [PROGRESS_MS]. Gives the bytes in all.
 */
private suspend fun copy(input: InputStream, file: File, append: Boolean = false, progress: suspend (Long) -> Unit): Long {
    var done = if (append) file.length() else 0L
    val throttle = Throttle(PROGRESS_MS)
    java.io.FileOutputStream(file, append).buffered().use { out ->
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

/**
 * Scans the waiting downloads one after another, in the queue's order, until none waits. One worker for every scan:
 * two scans at once share the NPU and the processor, and both are slow. A scan that waits holds no WorkManager slot
 * and has no notification. When Android stops the worker (the charger goes), the scan waits again, and the worker
 * starts again when the phone is ready.
 */
class AnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Only one worker scans. Another one (such as a scan job from build 4, which WorkManager still had) ends at
        // once: the one that runs finds its waiting scans too. Three of them scanned the same episode at once.
        if (!running.compareAndSet(false, true)) return Result.success()
        try {
            val c = applicationContext.container
            c.db.episodes().restartRunningScans()
            while (true) {
                val id = c.db.episodes().nextScan() ?: return Result.success()
                // A scan that waits for a model ends the worker: the model's download starts the scans again.
                if (!scan(c, id)) return Result.success()
            }
        } finally {
            running.set(false)
        }
    }

    /**
     * Scans one episode. A failure is saved with its reason (FAILED), and the worker goes on to the next one. Gives false
     * when the scan waits for a model's download ([ModelNotReady]): the next scans need it too.
     */
    private suspend fun scan(c: AppContainer, id: Long): Boolean {
        // Read now: the scan can have waited a long time, and the user can have marked parts since.
        val episode = c.db.episodes().get(id) ?: return true
        val show = c.db.shows().get(episode.showId)
        if (show == null) {
            c.db.episodes().setAnalysis(id, AnalysisState.NONE, null)
            return true
        }
        c.db.episodes().setAnalysis(id, AnalysisState.RUNNING, null)
        // A scan with a transcript can take minutes: in the foreground, Android does not stop it.
        Foreground.show(this, Foreground.SCAN_NOTE, "Scan: ${episode.title}", processing = true)
        try {
            val throttle = Throttle(PROGRESS_MS)
            var lastStep = ""
            // The speech test and a scan take turns with the NPU and the processor.
            val outcome = c.transcriptGate.withLock {
                // Parts to move to a new download: only the compare runs. A scan from the episode's menu has its own level.
                val ads = if (episode.moveMarkers) {
                    show.ads.copy(insertion = AdSettings.Insertion.DETECT, scan = AdSettings.Scan.NONE)
                } else {
                    show.ads.forEpisode(episode.scanLevel)
                }
                c.analyzer.analyse(episode, show.copy(ads = ads)) { step, done ->
                    // At most once a second, and always at a new step.
                    if (throttle.due(force = step != lastStep)) {
                        lastStep = step
                        c.live.scan(id, LiveProgress.Scan(step, done))
                        Foreground.show(this, Foreground.SCAN_NOTE, "$step: ${episode.title}", done, processing = true)
                    }
                }
            }
            // The transcript first: the saved segments make the episode's page read it again.
            outcome.transcript?.takeIf { c.settings.current().keepTranscripts }?.let { cues ->
                withContext(Dispatchers.IO) { transcriptFile(applicationContext, id).writeText(Transcript.toVtt(cues)) }
            }
            val segments = if (episode.moveMarkers) {
                // The old parts move to this file's places, with its own inserted adverts (also the user's marks).
                ShowTime.remap(episode.segments, outcome.segments)
            } else {
                // Segments that the user marked stay, merged with the found ones.
                Segments.merge(outcome.segments + episode.segments.filter { it.source == SegmentSource.USER })
            }
            c.db.episodes().setSegments(id, segments, outcome.notes.joinToString("\n").ifEmpty { null }, episode.downloadedBytes)
        } catch (e: CancellationException) {
            // The scan waits again, unless the user stopped all scans (then it is not RUNNING any more).
            withContext(NonCancellable) { c.db.episodes().scanWaitsAgain(id) }
            throw e
        } catch (e: ModelNotReady) {
            c.scanLog.add("Scan of \"${episode.title}\" waits: ${e.message}")
            c.db.episodes().scanWaitsAgain(id)
            return false
        } catch (e: SoundLost) {
            // The decoder now gets one frame in each buffer: the same scan runs again at once.
            c.scanLog.add("Scan of \"${episode.title}\" runs again with the slow decode: ${e.message}")
            c.db.episodes().scanWaitsAgain(id)
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w("AnalysisWorker", "Scan of episode $id failed", e)
            c.scanLog.add("Scan of \"${episode.title}\" failed: ${failure(e)}")
            c.db.episodes().setAnalysis(id, AnalysisState.FAILED, failure(e))
        } finally {
            c.live.scan(id, null)
        }
        return true
    }

    private companion object {
        /** True while a worker scans, in the app's process. */
        val running = AtomicBoolean(false)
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

/** Progress is reported at most this often: each report draws the episode's card and its notification again. */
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

/**
 * Downloads the files of [files]'s model that are not on the phone yet. [progress] gets how much is done, from 0 to 1.
 * A file that stopped part-way continues from where it stopped (see [resume]). A zip is unpacked, and then it goes.
 */
internal suspend fun downloadModel(http: okhttp3.OkHttpClient, files: ModelFiles, progress: suspend (Float) -> Unit) =
    // One download of a model at a time: the speech test and the model's own work must not write the same file.
    modelLocks.getOrPut(files.dir.path) { Mutex() }.withLock { downloadModelNow(http, files, progress) }

private val modelLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

private suspend fun downloadModelNow(http: okhttp3.OkHttpClient, files: ModelFiles, progress: suspend (Float) -> Unit) {
    files.dir.mkdirs()
    val (whole, missing) = files.parts.partition { files.isWhole(it) }
    var done = whole.sumOf { it.bytes }
    for (part in missing) {
        val temp = File(files.dir, "${part.name}.part")
        val start = done
        // A zip that is whole already (Android stopped the work during its unpacking) is only unpacked again.
        if (part.unpacked.isNotEmpty() && files.file(part).length() == part.bytes) {
            withContext(Dispatchers.IO) { unzip(files.file(part), files.dir, part.unpacked) }
            done += part.bytes
            continue
        }
        // A part that is whole already (Android stopped the work before its rename) needs no request.
        if (temp.length() != part.bytes) {
            withContext(Dispatchers.IO) {
                val resumed = resume(temp) { range -> http.get(part.url, range = range) }
                resumed.response.use { r ->
                    copy(r.body!!.byteStream(), temp, append = resumed.appends) { bytes ->
                        progress(
                            (start + bytes).toFloat() / files.totalBytes
                        )
                    }
                }
            }
        }
        if (temp.length() != part.bytes || !temp.renameTo(files.file(part))) {
            temp.delete()
            error("${part.name} is not whole")
        }
        sizeFile(temp).delete()
        if (part.unpacked.isNotEmpty()) withContext(Dispatchers.IO) { unzip(files.file(part), files.dir, part.unpacked) }
        done += part.bytes
    }
}

/**
 * Takes the files of [names] (name and size) out of [zip], from any folder in it, into [dir]. The zip goes only when
 * each file is whole: else the download fails, and says which file.
 */
private fun unzip(zip: File, dir: File, names: Map<String, Long>) {
    java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { z ->
        var entry = z.nextEntry
        while (entry != null) {
            val name = entry.name.substringAfterLast('/')
            if (!entry.isDirectory && name in names.keys) {
                val out = File(dir, "$name.part")
                out.outputStream().use { z.copyTo(it) }
                if (!out.renameTo(File(dir, name))) error("$name could not be saved")
            }
            entry = z.nextEntry
        }
    }
    names.forEach { (name, size) -> check(File(dir, name).length() == size) { "$name is not whole in the model's zip" } }
    zip.delete()
}

/** Downloads a model's files ([Jobs.MODEL_NAME], its `ModelFiles.key`) once, on Wi-Fi, in the foreground, and reports the progress. */
class ModelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val name = inputData.getString(Jobs.MODEL_NAME)
        // A download of a model that the app no longer has (one for tests, up to build 20) ends at once. Builds before
        // 21 gave the speech model's name, and its key since: both are found.
        val files = c.modelFiles.firstOrNull { it.key == name || (it is WhisperFiles && it.model.name == name) } ?: return Result.success()
        val title = "Download: ${files.label}"
        Foreground.show(this, Foreground.MODEL_NOTE, title)
        return try {
            downloadModel(c.http, files) { share ->
                setProgress(workDataOf(Jobs.PROGRESS to share))
                Foreground.show(this@ModelWorker, Foreground.MODEL_NOTE, title, share)
            }
            // The scans that waited for this model.
            c.startScans()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Log.w("ModelWorker", "The model download failed", e)
            if (runAttemptCount < MAX_MODEL_TRIES) Result.retry() else Result.failure()
        }
    }

    private companion object {
        const val MAX_MODEL_TRIES = 3
    }
}

/** Makes a backup and saves it (`BackupFiles`). */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        // A new install with nothing yet must not write over the backup that Android brought back.
        // During a restore, a backup would hold half of it.
        if (c.restoring.value != null || !c.db.shows().any()) return Result.success()
        BackupFiles.save(applicationContext, AppBackup.make(c))
        return Result.success()
    }
}
