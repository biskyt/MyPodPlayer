package com.biskyt.mypodplayer.lab

import android.content.Context
import java.io.File

/**
 * The record of a run (the owner, 2026-12-13): the report's place, each step that finished, and the summary lines. If
 * Android stops the lab, the next start goes on after the last finished step. The downloaded episodes wait in [dir]
 * until their speech tests are done.
 */
class LabState(context: Context) {
    private val file = File(context.filesDir, "scan-state.txt")
    val dir = File(context.filesDir, "scan-episodes")

    private fun lines() = if (file.exists()) file.readLines() else emptyList()

    private fun add(line: String) = file.appendText(line.replace('\n', ' ') + "\n")

    /** A run started and did not end. */
    val unfinished get() = file.exists()

    /** The report's name and its address (a MediaStore address or a file path). */
    var report: Pair<String, String>?
        get() = lines().lastOrNull { it.startsWith("report ") }?.removePrefix("report ")?.split('|', limit = 2)?.let { it[0] to it[1] }
        set(value) {
            value?.let { add("report ${it.first}|${it.second}") }
        }

    fun done(step: String) = "done $step" in lines()

    fun finished(step: String) = add("done $step")

    fun summary(kind: String, text: String) = add("$kind $text")

    fun summaries(kind: String) = lines().filter { it.startsWith("$kind ") }.map { it.removePrefix("$kind ") }

    /** The run ended: the record and the kept episodes go. */
    fun clear() {
        file.delete()
        dir.deleteRecursively()
    }
}
