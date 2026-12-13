package com.biskyt.mypodplayer.lab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.File

/**
 * Runs a test in a foreground service, with a wake lock and a Wi-Fi lock, so that it goes on with the screen off or
 * with another app open. The log and the report stay here, for the screen to show when it opens again.
 */
class LabService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        running = true
        val action = intent?.action
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Speech lab", NotificationManager.IMPORTANCE_LOW))
        val note = { text: String, ongoing: Boolean ->
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(TITLES[action] ?: "Speech lab")
                .setContentText(text)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE, note("Starting", true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTE, note("Starting", true))
        }
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lab:test").apply { acquire(LIMIT_MS) }
        @Suppress("DEPRECATION")
        val wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "lab:test").apply { acquire() }
        synchronized(log) { log.clear() }
        report = null
        Thread {
            var lastNote = 0L
            val lab = Lab(applicationContext) { line ->
                synchronized(log) { log.append(line).append('\n') }
                listener?.invoke(line)
                val now = System.currentTimeMillis()
                if (line.isNotBlank() && now - lastNote > NOTE_MS) {
                    lastNote = now
                    manager.notify(NOTE, note(line.take(NOTE_TEXT), true))
                }
            }
            val file = runCatching { when (action) {
                    ADVERTS -> lab.runAdverts()
                    DOWNLOADS -> lab.runDownloads()
                    else -> lab.run()
                } }.getOrNull()
            report = file
            running = false
            wake.release()
            wifi.release()
            stopForeground(STOP_FOREGROUND_DETACH)
            manager.notify(NOTE, note(if (file != null) "Finished: open the lab to share the report" else "Stopped", false))
            listener?.invoke("")
            stopSelf()
        }.start()
        return START_NOT_STICKY
    }

    companion object {
        const val ADVERTS = "adverts"
        const val ALL = "all"
        const val DOWNLOADS = "downloads"
        private val TITLES = mapOf(ADVERTS to "Advert test", DOWNLOADS to "Second-download test")
        private const val CHANNEL = "lab"
        private const val NOTE = 1
        private const val NOTE_MS = 2_000L
        private const val NOTE_TEXT = 90
        private const val LIMIT_MS = 4 * 60 * 60_000L

        @Volatile var running = false
            private set

        @Volatile var report: File? = null
            private set

        /** Each line, for the screen while it is open. Called on the test's thread. */
        @Volatile var listener: ((String) -> Unit)? = null

        val log = StringBuilder()

        fun start(context: Context, action: String) = context.startForegroundService(Intent(context, LabService::class.java).setAction(action))
    }
}
