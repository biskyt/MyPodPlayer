package com.biskyt.mypodplayer.core.ads

import java.util.Locale

/**
 * The skip log's entries (the owner, 2026-12-13): each skip that the player made, and each move that the user made in
 * an episode. A move forward over a part that was not found can be a missed advert, and a move back into a skipped
 * part can be a wrong find. So each entry has the found parts and the transcript's words near the move.
 */
object SkipReport {
    enum class Kind(val label: String) {
        AUTO_SKIP("The player skipped"),
        GO_BACK("Go back after a skip"),
        SKIP_BACK("Skip back button"),
        SKIP_FORWARD("Skip forward button"),
        SEEK("Move on the seek bar"),
    }

    /** One move from [fromMs] to [toMs]. [count] moves of the same kind close together are one entry. */
    data class Move(val kind: Kind, val fromMs: Long, val toMs: Long, val count: Int = 1, val skipped: Segment? = null)

    /**
     * Whether [next] goes on from [last]: the same button pressed again within [JOIN_MS], from where the last one
     * ended. Then the two are one entry.
     */
    fun joins(last: Move, lastAtMs: Long, next: Move, nowMs: Long) =
        last.kind == next.kind && next.kind in JOINED && nowMs - lastAtMs <= JOIN_MS && kotlin.math.abs(next.fromMs - last.toMs) <= JOIN_MS

    /** The episode and its settings, for each entry's heading. */
    data class Episode(
        val id: Long,
        val show: String,
        val title: String,
        val durationMs: Long,
        val scan: String,
        val finders: String,
    )

    /** One entry of the log, in text: the move, the found parts near it, and the transcript's words around it. */
    fun entry(time: String, episode: Episode, move: Move, segments: List<Segment>, cues: List<Cue>?): String = buildString {
        val times = if (move.count > 1) " ×${move.count}" else ""
        append("=== $time · ${move.kind.label}$times: ${clock(move.fromMs)} → ${clock(move.toMs)} (${signed(move.toMs - move.fromMs)})\n")
        append("Episode ${episode.id}: ${episode.show} · ${episode.title} (${clock(episode.durationMs)})\n")
        append("Scan: ${episode.scan}. ${episode.finders}\n")
        move.skipped?.let { append("Skipped: ${part(it)}\n") }
        val low = minOf(move.fromMs, move.toMs) - NEAR_MS
        val high = maxOf(move.fromMs, move.toMs) + NEAR_MS
        val near = segments.filter { it.endMs > low && it.startMs < high }
        append(if (near.isEmpty()) "Found parts near: none\n" else "Found parts near:\n")
        near.forEach { append("  ${part(it)}\n") }
        if (cues == null) append("Transcript: none kept\n") else words(move, cues)
        append('\n')
    }

    /** The words in a window round each end of the move, with a mark where the move started and where it ended. */
    private fun StringBuilder.words(move: Move, cues: List<Cue>) {
        val marks = listOf(move.fromMs to "<< FROM", move.toMs to ">> TO")
        val near = cues.filter { c -> marks.any { (at, _) -> c.endMs > at - WORDS_MS && c.startMs < at + WORDS_MS } }
        if (near.isEmpty()) {
            append("Transcript: no words here (outside the scanned parts)\n")
            return
        }
        append("Transcript:\n")
        // A mark goes before the words that start at its time or later. A gap of over WORDS_MS between words is "…".
        val lines = marks.map { (at, label) -> Line(at, null, "$label ${clock(at)}") } +
            near.map { Line(it.startMs, it.endMs, "[${clock(it.startMs)}] ${it.text.trim()}") }
        var lastWords: Long? = null
        for (line in lines.sortedWith(compareBy({ it.atMs }, { it.endMs != null }))) {
            if (line.endMs != null) {
                if (lastWords != null && line.atMs - lastWords > WORDS_MS) append("  …\n")
                lastWords = maxOf(lastWords ?: 0, line.endMs)
            }
            append("  ${line.text}\n")
        }
    }

    /** A line of an entry's transcript: words have their end, a mark has none. */
    private class Line(val atMs: Long, val endMs: Long?, val text: String)

    private fun part(s: Segment) = "${s.kind.name.lowercase()} ${clock(
        s.startMs
    )}–${clock(s.endMs)} (${s.lengthMs / 1000} s, ${s.source.name.lowercase()}, ${"%.2f".format(Locale.ROOT, s.confidence)})"

    fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >=
            3600
        ) {
            "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
        } else {
            "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
        }
    }

    private fun signed(ms: Long) = (if (ms < 0) "−" else "+") + "${kotlin.math.abs(ms) / 1000} s"

    private val JOINED = setOf(Kind.SKIP_BACK, Kind.SKIP_FORWARD)
    const val JOIN_MS = 4_000L

    /** The found parts this near to the move are listed. */
    private const val NEAR_MS = 120_000L

    /** The transcript's words this near to each end of the move are listed. */
    private const val WORDS_MS = 30_000L
}
