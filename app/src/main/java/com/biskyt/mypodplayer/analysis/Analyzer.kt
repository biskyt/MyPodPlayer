package com.biskyt.mypodplayer.analysis

import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Chapters
import com.biskyt.mypodplayer.core.ads.Compare
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Fingerprint
import com.biskyt.mypodplayer.core.ads.Id3
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import com.biskyt.mypodplayer.core.ads.Repeated
import com.biskyt.mypodplayer.core.ads.SearchArea
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.ads.SponsorFinder
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.data.get
import com.biskyt.mypodplayer.data.text
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Finds the parts of a downloaded episode to skip, with the finders that its show has turned on. Each finder works
 * only in the show's search area. The cheap finders run first: chapters, then the compare of MP3 frames (no
 * decoding), then the show's known clips, then the words. A finder that fails is noted, and the others still run.
 */
class Analyzer(
    private val db: PodDatabase,
    private val http: OkHttpClient,
    private val whisper: WhisperTranscriber,
    /** The scan log (Settings › Scan log). */
    private val log: (String) -> Unit,
    /** True when the user lets the app make transcripts with Whisper. */
    private val whisperOn: suspend () -> Boolean,
    /** The speech model that the user chose (Settings › Speech model). */
    private val speechModel: suspend () -> SpeechModel,
    /** Starts a model's download (on Wi-Fi), when a scan needs it and it is not on the phone yet. */
    private val fetchModel: (SpeechModel) -> Unit,
    /** The NPU model did not start: from now on, the app uses the CPU model. */
    private val npuFailed: suspend () -> Unit,
) {
    /** [transcript] is the words that the scan read, when it read any: the app can keep them. */
    data class Outcome(val segments: List<Segment>, val notes: List<String>, val transcript: List<Cue>? = null)

    /**
     * Runs the finders. [progress] gets each step's name and how far the whole check is, from 0 to 1. The outcome's
     * notes give the time of each step, and why a step failed.
     */
    suspend fun analyse(episode: EpisodeEntity, show: ShowEntity, progress: suspend (String, Float) -> Unit = { _, _ -> }): Outcome =
        withContext(Dispatchers.Default) {
            val file = File(episode.filePath ?: error("Not downloaded"))
            val duration = AudioDecoder.durationMs(file) ?: episode.durationMs ?: error("Length not known")
            db.episodes().setDuration(episode.id, duration)
            val settings = show.ads
            val area = settings.searchArea
            val found = mutableListOf<Segment>()
            var transcript: List<Cue>? = null
            val notes = mutableListOf<String>()
            // Each step gets a way to say how far it is, from 0 to 1: its share of the whole ring.
            val steps = listOfNotNull<Pair<String, suspend ((Float) -> Unit) -> List<Segment>>>(
                "Chapters" to { _ -> chapters(episode, file, duration) },
                if (settings.compare) "Compare" to { _ -> compare(episode, file, duration, settings) } else null,
                if (settings.introOutro) "Intro and outro" to { _ -> repeated(episode, show, file, duration) } else null,
                if (settings.transcribe) {
                    "Read transcript" to
                        { part -> words(episode, file, area, duration, part, notes).also { transcript = it }.let(SponsorFinder::find) }
                } else {
                    null
                },
            )
            val job = coroutineContext.job
            log("Scan of \"${episode.title}\" (${show.title}) starts: ${steps.joinToString { it.first }}")
            steps.forEach { (name, block) ->
                coroutineContext.ensureActive()
                // The ring shows how far this step is: the transcript takes most of a scan's time.
                progress(name, 0f)
                // Whisper's loop blocks its thread: each report checks first that WorkManager did not stop the scan.
                val part: (Float) -> Unit = { done ->
                    job.ensureActive()
                    runBlocking { progress(name, done) }
                }
                val start = System.currentTimeMillis()
                val result = runCatching { block(part) }
                val seconds = seconds(start)
                result.onSuccess {
                    found += it
                    notes += "$name: ${it.size} found, $seconds"
                }.onFailure {
                    // A stop from WorkManager ends the whole analysis, not only this step.
                    if (it is CancellationException) {
                        log("$name stopped by Android after $seconds")
                        throw it
                    }
                    notes += "$name: failed after $seconds: ${it.message ?: it.javaClass.simpleName}"
                }
                log(notes.last())
            }
            log("Scan of \"${episode.title}\" ends")
            progress("Done", 1f)
            Outcome(Segments.merge(found.filter { area.contains(it, duration) }), notes, transcript)
        }

    private suspend fun chapters(episode: EpisodeEntity, file: File, duration: Long): List<Segment> {
        val fromFeed = episode.chaptersUrl?.let { url -> withContext(Dispatchers.IO) { Chapters.parseJson(http.text(url)) } }.orEmpty()
        val fromFile = Chapters.parseId3(readTag(file))
        return Chapters.adSegments(fromFeed.ifEmpty { fromFile }, duration)
    }

    /** The ID3 tag at the file's start (it can hold big pictures), up to 16 MB. */
    private fun readTag(file: File): ByteArray = RandomAccessFile(file, "r").use { raf ->
        val head = ByteArray(Id3.HEADER)
        if (raf.read(head) < Id3.HEADER) return ByteArray(0)
        val size = Id3.tagSize(head)
        if (size == 0) return ByteArray(0)
        val all = ByteArray(minOf(size, MAX_TAG, raf.length().toInt()))
        raf.seek(0)
        raf.readFully(all)
        all
    }

    /**
     * Downloads the parts of the episode in the search area again, with the other user agent, and compares them. MP3
     * files are compared by their frames, as they stream in. Other files can only be compared whole, as a part of
     * them cannot be decoded.
     */
    private suspend fun compare(episode: EpisodeEntity, file: File, duration: Long, settings: AdSettings): List<Segment> {
        val agent = Http.otherAgent(episode.requestWithoutAds)
        val isMp3 = episode.mimeType?.contains("mpeg") == true || file.name.endsWith(".mp3")
        if (!isMp3) return compareWhole(episode, file, agent)
        val first = withContext(Dispatchers.IO) { file.inputStream().buffered().use(Mp3Frames::read) }
        val area = settings.searchArea

        // Adverts make the second file longer or shorter, so each range takes a margin.
        fun bytes(minutes: Int) = (minutes * SearchArea.MINUTE * file.length().toDouble() / duration * MARGIN).toLong() + EXTRA_BYTES
        val parts = when {
            area.whole -> listOf(Triple<String?, Boolean, Boolean>(null, true, true))
            else -> listOfNotNull(
                area.firstMinutes?.let { Triple("bytes=0-${bytes(it)}", true, false) },
                area.lastMinutes?.let { Triple("bytes=-${bytes(it)}", false, true) },
            )
        }
        return parts.flatMap { (range, fromStart, toEnd) ->
            // A server that does not do ranges sends the whole file: that still compares.
            val second = withContext(Dispatchers.IO) {
                http.get(episode.audioUrl, agent = agent, range = range).use { Mp3Frames.read(it.body!!.byteStream()) }
            }
            Compare.mp3(first, second, fromStart, toEnd)
        }
    }

    private suspend fun compareWhole(episode: EpisodeEntity, file: File, agent: String): List<Segment> {
        val temp = File(file.parentFile, "${file.name}.compare")
        try {
            withContext(Dispatchers.IO) {
                http.get(episode.audioUrl, agent = agent).use { response ->
                    temp.outputStream().use { response.body!!.byteStream().copyTo(it) }
                }
            }
            return Compare.fingerprints(
                fingerprint(file, 0, Long.MAX_VALUE),
                fingerprint(temp, 0, Long.MAX_VALUE),
                secondFromStart = true,
                secondToEnd = true
            )
        } finally {
            temp.delete()
        }
    }

    /**
     * Learns the show's intro and outro from this episode and another downloaded one, once. After that, it only looks
     * for the saved clips at this episode's start and end.
     */
    private suspend fun repeated(episode: EpisodeEntity, show: ShowEntity, file: File, duration: Long): List<Segment> {
        val edge = Repeated.EDGE_MS + Repeated.MAX_INTRO_MS
        val endFrom = maxOf(0, duration - edge)
        val start = fingerprint(file, 0, edge)
        val end = fingerprint(file, endFrom, duration)
        var clips = show.clips
        if (clips.isEmpty()) {
            val other = db.episodes().downloadedFor(show.id).firstOrNull { it.id != episode.id && it.filePath != null }
                ?: return emptyList()
            val otherFile = File(other.filePath!!)
            val otherLength = AudioDecoder.durationMs(otherFile) ?: return emptyList()
            clips =
                Repeated.learn(
                    start,
                    fingerprint(otherFile, 0, edge),
                    end,
                    fingerprint(otherFile, maxOf(0, otherLength - edge), otherLength)
                )
            if (clips.isEmpty()) return emptyList()
            db.shows().get(show.id)?.let { db.shows().update(it.copy(clips = clips)) }
        }
        return Repeated.findClips(start, clips.filter { it.kind == SegmentKind.INTRO }) +
            Repeated.findClips(end, clips.filter { it.kind == SegmentKind.OUTRO }, offsetMs = endFrom)
    }

    private fun fingerprint(file: File, fromMs: Long, toMs: Long): Fingerprint {
        val builder = Fingerprint.Builder()
        AudioDecoder.decode(file, maxOf(0, fromMs), toMs, Fingerprint.SAMPLE_RATE, builder::add)
        return builder.build()
    }

    /**
     * The words: the feed's transcript if it has a timed one, else a transcript that Whisper makes on the phone, of the
     * search area only. The note says where Whisper ran: on the NPU or the CPU.
     */
    @Suppress("LongParameterList")
    private suspend fun words(
        episode: EpisodeEntity,
        file: File,
        area: SearchArea,
        duration: Long,
        part: (Float) -> Unit,
        notes: MutableList<String>,
    ): List<Cue> {
        val url = episode.transcriptUrl
        val type = episode.transcriptType.orEmpty()
        val cues: List<Cue> = when {
            url != null && listOf("json", "srt", "subrip", "vtt").any { it in type } ->
                withContext(Dispatchers.IO) { Transcript.parse(http.text(url), type) }
            !whisperOn() -> error("The feed has no transcript, and transcripts on the phone are off")
            else -> {
                val first = speechModel()
                val (model, done) = try {
                    first to transcribe(file, area, duration, first, part)
                } catch (e: NpuNotStarted) {
                    // From now on, and for this scan too: the CPU model.
                    npuFailed()
                    notes += e.message.orEmpty()
                    val cpu = speechModel()
                    cpu to transcribe(file, area, duration, cpu, part)
                }
                notes += "${model.label} ran on the ${done.engine}"
                done.cues
            }
        }
        return cues
    }

    /** Transcribes with [model], once it is on the phone. Until then, the scan fails and the model downloads on Wi-Fi. */
    private fun transcribe(file: File, area: SearchArea, duration: Long, model: SpeechModel, part: (Float) -> Unit) =
        if (whisper.ready(model)) {
            // The transcript is most of the scan's time: its progress moves the ring. One scan runs at a time.
            whisper.transcribe(file, area.ranges(duration), model, progress = part)
        } else {
            fetchModel(model)
            error("${model.label} is not on the phone yet. It downloads on Wi-Fi")
        }

    private companion object {
        const val MAX_TAG = 16 shl 20
        const val MARGIN = 1.3
        const val EXTRA_BYTES = 2_000_000L
    }
}
