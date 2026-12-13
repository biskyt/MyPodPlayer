package com.biskyt.mypodplayer.player

import android.content.Context
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.analysis.TextLog
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SkipReport
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.work.transcriptFile
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The skip log (the owner, 2026-12-13): each skip that the player made and each move that the user made in an
 * episode, with the found parts and the transcript's words near it (`core`'s `SkipReport`). Settings › Skip log shows
 * it, and Share sends it with the scan log, so that missed adverts and wrong finds can be examined. It keeps about
 * the last [MAX_BYTES], as the scan log does.
 */
class SkipLog(context: Context, scope: CoroutineScope) :
    TextLog(File(context.filesDir, "skip-log.txt"), MAX_BYTES, "=== ", "No skips yet.") {
    /** The entries to write, in order: one writer takes them in turn, off the main thread. */
    private val entries = Channel<suspend () -> String>(Channel.UNLIMITED).also { queue ->
        // An entry that fails is left out: the writer goes on with the next one.
        scope.launch(Dispatchers.IO) { for (make in queue) runCatching { make() }.onSuccess(::append) }
    }

    /** Makes the entry with [make] on the writer's thread, after the entries before it. */
    fun write(make: suspend () -> String) {
        entries.trySend(make)
    }

    private companion object {
        const val MAX_BYTES = 512 * 1024
    }
}

/**
 * The file that Share sends: the logs, one after another. It is written again for each share, with the time in its
 * name, in a folder that `res/xml/shared_files.xml` lists. Shares older than an hour are deleted.
 */
fun logsFile(context: Context, logs: List<Pair<String, TextLog>>): File {
    val dir = File(context.filesDir, "logs").apply { mkdirs() }
    // An app that got an earlier share can still be reading it: only shares older than an hour go.
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > OLD_SHARE_MS }?.forEach { it.delete() }
    val now = LocalDateTime.now()
    return File(dir, "MyPodPlayer-logs-${now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))}.txt").apply {
        writeText(
            "MyPodPlayer logs, $now\n" +
                logs.joinToString("") { (title, log) -> "\n######## $title\n\n${log.read().ifEmpty { log.empty + "\n" }}" },
        )
    }
}

/**
 * Records the player's skips and the user's moves in the skip log. The player service calls it on the main thread,
 * and gives the episode that plays and its show. Presses of the same skip button close together are one entry: the
 * entry waits [SkipReport.JOIN_MS] for the next press.
 */
class SkipRecorder(
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val episode: () -> EpisodeEntity?,
    private val show: () -> ShowEntity?,
) {
    /** The parts that the player skipped in this episode: a move to the start of one is "Go back". */
    private val skippedParts = mutableListOf<Segment>()
    private var pending: SkipReport.Move? = null
    private var pendingAt = 0L
    private var write: Job? = null

    /** Another episode is about to play: the entry that waits is written for this one first. */
    fun newEpisode() {
        flush()
        skippedParts.clear()
    }

    /** The player skipped [segment] at [fromMs]. */
    fun skipped(segment: Segment, fromMs: Long) {
        flush()
        skippedParts += segment
        save(SkipReport.Move(SkipReport.Kind.AUTO_SKIP, fromMs, segment.endMs, skipped = segment))
    }

    /** The user moved from [fromMs] to [toMs]. A move to the start of a part that the player skipped is "Go back". */
    fun moved(kind: SkipReport.Kind, fromMs: Long, toMs: Long) {
        if (episode() == null) return
        val back = skippedParts.lastOrNull { kind == SkipReport.Kind.SEEK && toMs == it.startMs }
        val move = SkipReport.Move(if (back != null) SkipReport.Kind.GO_BACK else kind, fromMs, toMs, skipped = back)
        val now = System.currentTimeMillis()
        val last = pending
        if (last != null && SkipReport.joins(last, pendingAt, move, now)) {
            pending = last.copy(toMs = toMs, count = last.count + 1)
            write?.cancel()
        } else {
            flush()
            pending = move
        }
        pendingAt = now
        write = scope.launch {
            delay(SkipReport.JOIN_MS)
            flush()
        }
    }

    /** Writes the entry that waits for another press, if there is one. */
    fun flush() {
        write?.cancel()
        write = null
        pending?.let(::save)
        pending = null
    }

    private fun save(move: SkipReport.Move) {
        val e = episode() ?: return
        val s = show()
        val time = TextLog.now()
        container.skipLog.write { entry(time, e, s, move) }
    }

    private suspend fun entry(time: String, e: EpisodeEntity, show: ShowEntity?, move: SkipReport.Move): String {
        val skips = container.settings.current().skips
        val cues = transcriptFile(container.context, e.id).takeIf { it.exists() }
            ?.let { f -> runCatching { Transcript.parseTimed(f.readText()) }.getOrNull() }
        val about = SkipReport.Episode(
            id = e.id,
            show = show?.title ?: "?",
            title = e.title,
            durationMs = e.durationMs ?: 0,
            scan = e.analysis.name.lowercase() + (e.analysisNote?.let { " ($it)" } ?: ""),
            finders =
            finders(show) + " Skip: adverts ${onOff(skips.adverts)}, intros ${onOff(skips.intros)}, outros ${onOff(skips.outros)}.",
        )
        return SkipReport.entry(time, about, move, e.segments, cues)
    }

    private fun finders(show: ShowEntity?): String {
        val ads = show?.ads ?: return "Podcast settings: not known."
        val insertion = "Ad insertion: ${ads.insertion.name.lowercase()}."
        if (!ads.find) return "$insertion Scan for adverts: off."
        val area = when (ads.area) {
            AdSettings.Area.WHOLE -> "all"
            AdSettings.Area.EDGES -> "first ${ads.firstMinutes} and last ${ads.lastMinutes} min"
            AdSettings.Area.START -> "first ${ads.firstMinutes} min"
            AdSettings.Area.END -> "last ${ads.lastMinutes} min"
        }
        return "$insertion Scan for adverts: $area; transcript ${onOff(ads.transcribe)}, " +
            "intro and outro ${onOff(ads.introOutro)}."
    }

    private fun onOff(on: Boolean) = if (on) "on" else "off"
}

private const val OLD_SHARE_MS = 60 * 60_000L
