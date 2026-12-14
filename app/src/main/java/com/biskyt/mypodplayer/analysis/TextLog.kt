package com.biskyt.mypodplayer.analysis

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * A text log in the app's files, for the user to share: the scan log and the skip log. It keeps about the last
 * [maxBytes]: when the file is larger, the older half goes, from the start of an entry ([entryStart]) when there is
 * one. [empty] is what a screen shows for an empty log.
 */
open class TextLog(private val file: File, private val maxBytes: Int, private val entryStart: String, val empty: String) {
    @Synchronized
    fun append(text: String) {
        runCatching {
            if (file.length() > maxBytes) file.writeText(keepEnd(file.readText()))
            file.appendText(text)
        }
    }

    @Synchronized
    fun read(): String = runCatching { file.readText() }.getOrDefault("")

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun keepEnd(text: String): String {
        val end = text.takeLast(maxBytes / 2)
        val start = end.indexOf(entryStart)
        return if (start >= 0) end.substring(start).trimStart('\n') else end
    }

    companion object {
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM HH:mm:ss")

        /** The time of an entry, as both logs write it. */
        fun now(): String = LocalDateTime.now().format(TIME)
    }
}
