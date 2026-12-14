package com.biskyt.mypodplayer.analysis

import android.content.Context
import android.util.Log
import java.io.File

/**
 * A short log of the scans, on the phone only: each step, which chip ran Whisper, the time of each 30 s window and
 * each error. Settings › Scan log shows it, and the user can share it to find why a scan is slow or stuck. It keeps
 * about the last [MAX_BYTES].
 */
class ScanLog(context: Context) : TextLog(File(context.filesDir, "scan-log.txt"), MAX_BYTES, "\n", "No scans yet.") {
    fun add(line: String) {
        Log.i(TAG, line)
        append("${now()}  $line\n")
    }

    private companion object {
        const val TAG = "ScanLog"
        const val MAX_BYTES = 256 * 1024
    }
}

/** The time since [since] (a clock time in ms), as "4.2 s", for the scan log and the scan's notes. */
internal fun seconds(since: Long) = "%.1f s".format((System.currentTimeMillis() - since) / 1000.0)
