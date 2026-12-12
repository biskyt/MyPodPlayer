package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A timed piece of a transcript. */
@Serializable
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** Reads the timed transcript formats that feeds give: SRT, WebVTT and Podcasting 2.0 JSON. */
object Transcript {
    private val json = Json { ignoreUnknownKeys = true }
    private val tag = Regex("<[^>]+>")
    private val time = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})")

    fun parse(body: String, type: String): List<Cue> = when {
        type.contains("json") -> parseJson(body)
        listOf("vtt", "srt", "subrip").any { it in type } || body.trimStart().startsWith("WEBVTT") -> parseTimed(body)
        else -> emptyList()
    }

    fun parseJson(body: String): List<Cue> = json.decodeFromString<JsonTranscript>(body).segments.mapNotNull { s ->
        val text = s.body?.trim().orEmpty()
        if (text.isEmpty()) return@mapNotNull null
        Cue((s.startTime * 1000).toLong(), (s.endTime * 1000).toLong(), text)
    }.let(::joinWords)

    /** The cues as WebVTT, the subtitle format that players read. [parseTimed] reads it back. */
    fun toVtt(cues: List<Cue>): String = buildString {
        append("WEBVTT\n")
        for (c in cues) {
            // One line of text, with no "-->": a blank line or an arrow in it would start another cue.
            val text = c.text.replace(Regex("\\s+"), " ").replace("-->", "->").trim()
            append("\n${vttTime(c.startMs)} --> ${vttTime(c.endMs)}\n$text\n")
        }
    }

    private fun vttTime(ms: Long) = "%02d:%02d:%02d.%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    /** SRT and WebVTT: a time line "start --> end", then text lines until a blank line. */
    fun parseTimed(body: String): List<Cue> {
        val out = mutableListOf<Cue>()
        val lines = body.replace("\r\n", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if ("-->" in line) {
                val (from, to) = line.split("-->").map { it.trim() }
                val start = millis(from)
                val end = millis(to)
                val text = StringBuilder()
                i++
                while (i < lines.size && lines[i].isNotBlank()) {
                    if (text.isNotEmpty()) text.append(' ')
                    text.append(lines[i].replace(tag, "").trim())
                    i++
                }
                if (start != null && end != null && text.isNotEmpty()) out += Cue(start, end, text.toString())
            }
            i++
        }
        return out
    }

    private fun millis(text: String): Long? {
        val m = time.find(text) ?: return null
        val g = m.groupValues
        val hours = g[1].toLongOrNull() ?: 0
        return (hours * 3600 + g[2].toLong() * 60 + g[3].toLong()) * 1000 + g[4].padEnd(3, '0').toLong()
    }

    /** Some JSON transcripts give one word to a segment. Joins them into sentences of up to 15 seconds. */
    private fun joinWords(cues: List<Cue>): List<Cue> {
        if (cues.isEmpty() || cues.count { ' ' in it.text } > cues.size / 2) return cues
        val out = mutableListOf<Cue>()
        var current: Cue? = null
        for (cue in cues) {
            val c = current
            current = if (c == null) {
                cue
            } else if (cue.endMs - c.startMs > 15_000 || c.text.endsWith('.') || c.text.endsWith('?')) {
                out += c
                cue
            } else {
                c.copy(endMs = cue.endMs, text = c.text + " " + cue.text)
            }
        }
        current?.let(out::add)
        return out
    }

    @Serializable
    private data class JsonTranscript(val segments: List<JsonSegment> = emptyList())

    @Serializable
    private data class JsonSegment(val startTime: Double, val endTime: Double, val body: String? = null)
}
