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

/**
 * Runs a test in a foreground service, with a wake lock and a Wi-Fi lock, so that it goes on with the screen off or
 * with another app open. The log and the report stay here, for the screen to show when it opens again.
 */
class LabService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_STICKY
        running = true
        val decodeOnly = intent?.getBooleanExtra(DECODE, false) == true
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Speech lab", NotificationManager.IMPORTANCE_LOW))
        val note = { text: String, ongoing: Boolean ->
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Speech lab")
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
        downloadsDone = false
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
            val saved = if (decodeOnly) runCatching { lab.runDecodeTest() }.getOrNull() else runCatching {
                lab.run {
                    downloadsDone = true
                    if (wifi.isHeld) wifi.release()
                    manager.notify(NOTE, note("All downloads are done: it is safe to turn off Wi-Fi", true))
                    listener?.invoke("")
                }
            }.getOrNull()
            report = saved
            running = false
            wake.release()
            if (wifi.isHeld) wifi.release()
            stopForeground(STOP_FOREGROUND_DETACH)
            manager.notify(NOTE, note(if (saved != null) "Finished: saved to $saved" else "Stopped: the results so far are in ${report ?: "Download/Speech lab"}", false))
            listener?.invoke("")
            stopSelf()
        }.start()
        // If Android stops the lab, it starts it again, and the run goes on after its last finished step.
        return START_STICKY
    }

    companion object {
        private const val CHANNEL = "lab"
        private const val NOTE = 1
        private const val NOTE_MS = 2_000L
        private const val NOTE_TEXT = 90
        private const val LIMIT_MS = 4 * 60 * 60_000L

        @Volatile var running = false

        /** Every download of the run is done: the rest needs no network. */
        @Volatile var downloadsDone = false
            

        /** Where the last report was saved in the Download folder. */
        @Volatile var report: String? = null
            

        /** Each line, for the screen while it is open. Called on the test's thread. */
        @Volatile var listener: ((String) -> Unit)? = null

        val log = StringBuilder()

        private const val DECODE = "decode"

        /** [decodeOnly]: the short decode test, not the scan test. */
        fun start(context: Context, decodeOnly: Boolean = false) =
            context.startForegroundService(Intent(context, LabService::class.java).putExtra(DECODE, decodeOnly))
    }
}
