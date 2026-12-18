package com.biskyt.mypodplayer.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import com.biskyt.mypodplayer.R

/**
 * Runs a worker in the foreground, with a quiet notification. Android then does not stop it after its usual 10
 * minutes, so a large download or a long transcript can finish.
 */
object Foreground {
    private const val CHANNEL = "background-work"

    /**
     * The foreground type of the work: [processing] is a scan, which works on the phone and downloads nothing. Android
     * 15 and later have a type for it, `mediaProcessing` (the owner, 2026-12-18: Google Play asks why the app uses
     * each type). Downloads, and every work on Android 10 to 14, are `dataSync`. Android 8 and 9 have no types.
     */
    fun serviceType(sdk: Int, processing: Boolean): Int? = when {
        sdk < Build.VERSION_CODES.Q -> null
        processing && sdk >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    }

    suspend fun show(worker: CoroutineWorker, id: Int, title: String, progress: Float? = null, processing: Boolean = false) {
        val context = worker.applicationContext
        channel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setOngoing(true)
            .setSilent(true)
            .apply { if (progress == null) setProgress(0, 0, true) else setProgress(PERCENT, (progress * PERCENT).toInt(), false) }
            .build()
        val info = serviceType(Build.VERSION.SDK_INT, processing)?.let { ForegroundInfo(id, notification, it) }
            ?: ForegroundInfo(id, notification)
        // Android 12 and later can refuse a foreground start from the background (for example at 02:00). The work
        // then runs as plain background work, which Android can stop: it tries again later.
        try {
            worker.setForeground(info)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            android.util.Log.i("Foreground", "Android did not let the work run in the foreground", e)
        }
    }

    /**
     * Notification numbers, apart from each other and from the player's (Media3 uses 1001): a download's
     * comess from the episode's id.
     */
    fun downloadNote(episodeId: Long) = DOWNLOADS + episodeId.toInt()

    const val MODEL_NOTE = 2
    const val SCAN_NOTE = 3
    private const val DOWNLOADS = 1 shl 29

    private fun channel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads and scans", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private const val PERCENT = 100
}
