package com.biskyt.mypodplayer.analysis

import java.io.File

/**
 * A model's files on the phone, downloaded once on Wi-Fi (`ModelWorker`): a speech model ([WhisperFiles]) or the sound
 * and text models of the scans ([ScanModels]). Only the download uses the network. Each model has a fixed version of
 * its files, so that a change on the host never breaks the app.
 */
interface ModelFiles {
    val dir: File

    /** The model's name, for the download's notification and the scan's note. */
    val label: String

    /** The download's own name: its unique work, and the input that tells `ModelWorker` which model to download. */
    val key: String
    val parts: List<Part>

    /**
     * A file of the model: its name, its address and its size, which a whole download must have. A zip has
     * [unpacked]: the files to take out of it, with their sizes. The zip goes once they are out.
     */
    data class Part(val name: String, val url: String, val bytes: Long, val unpacked: Map<String, Long> = emptyMap())

    val totalBytes get() = parts.sumOf { it.bytes }

    fun file(name: String) = File(dir, name)

    fun file(part: Part) = file(part.name)

    /** True when each file is there, whole. */
    fun ready() = parts.all { isWhole(it) }

    fun isWhole(part: Part) = if (part.unpacked.isEmpty()) {
        file(part).length() == part.bytes
    } else {
        part.unpacked.all { (name, size) -> file(name).length() == size }
    }
}
