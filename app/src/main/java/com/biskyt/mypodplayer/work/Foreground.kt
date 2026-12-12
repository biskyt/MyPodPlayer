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

    suspend fun show(worker: CoroutineWorker, id: Int, title: String, progress: Float? = null) {
        val context = worker.applicationContext
        channel(context)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setOngoing(true)
            .setSilent(true)
            .apply { if (progress == null) setProgress(0, 0, true) else setProgress(PERCENT, (progress * PERCENT).toInt(), false) }
            .build()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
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
     * Notification numbers, apart from each other and from the player's (Media3 uses 1001): a download's and a scan's
     * come from the episode's id.
     */
    fun downloadNote(episodeId: Long) = DOWNLOADS + episodeId.toInt()

    fun scanNote(episodeId: Long) = SCANS + episodeId.toInt()

    const val MODEL_NOTE = 2
    private const val DOWNLOADS = 1 shl 29
    private const val SCANS = 1 shl 30

    private fun channel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads and scans", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private const val PERCENT = 100
}
