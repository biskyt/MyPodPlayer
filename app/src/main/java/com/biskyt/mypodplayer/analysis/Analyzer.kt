package com.biskyt.mypodplayer.analysis

import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.AdvertFinder
import com.biskyt.mypodplayer.core.ads.Chapters
import com.biskyt.mypodplayer.core.ads.Compare
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Fingerprint
import com.biskyt.mypodplayer.core.ads.Id3
import com.biskyt.mypodplayer.core.ads.LightScan
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import com.biskyt.mypodplayer.core.ads.Repeated
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.ads.Transcript
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.data.get
import com.biskyt.mypodplayer.data.getAudio
import com.biskyt.mypodplayer.data.newConnections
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
 * Finds the parts of a downloaded episode to skip, at its show's scan level (`AdSettings.Scan`, the owner, 2026-12-13).
 * The cheap finders run first: the compare of "Detect" (MP3 frames, no decoding, the whole episode), then, from the
 * audio scan up, the chapters, the show's learnt intro and outro and YAMNet's music map. The light scan transcribes
 * the start, the end and the areas round the music and the compare's finds ([LightScan]); the full scan transcribes
 * all of it. The advert classifier then judges the transcript phrase by phrase ([AdvertFinder]). A finder that fails
 * is noted, and the others still run.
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
    /** Starts a model's download (on Wi-Fi): a speech model, or the sound and text models, when a scan needs it. */
    private val fetchModel: (ModelFiles) -> Unit,
    /** The NPU model did not start: from now on, the app uses the CPU model. */
    private val npuFailed: suspend () -> Unit,
    /** The sound and text models of the scans. */
    private val scanModels: ScanModels,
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
            val notes = mutableListOf<String>()
            val found = mutableListOf<Segment>()
            val run = ScanRun(episode, show, file, duration, notes)
            val steps = run.steps()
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
                    // A model that is not on the phone yet: the whole scan waits for its download.
                    if (it is ModelNotReady) {
                        log("$name waits: ${it.message}")
                        throw it
                    }
                    // The decoder dropped sound: the whole scan runs again, with the slow decode.
                    if (it is SoundLost) {
                        log("$name stopped: ${it.message}")
                        throw it
                    }
                    notes += "$name: failed after $seconds: ${it.message ?: it.javaClass.simpleName}"
                }
                log(notes.last())
            }
            log("Scan of \"${episode.title}\" ends")
            progress("Done", 1f)
            Outcome(Segments.merge(found), notes, run.transcript)
        }

    /** One scan's steps and what they pass on: the compare's finds and the music map, for the light scan. */
    private inner class ScanRun(
        private val episode: EpisodeEntity,
        private val show: ShowEntity,
        private val file: File,
        private val duration: Long,
        private val notes: MutableList<String>,
    ) {
        private val compared = mutableListOf<Segment>()
        var transcript: List<Cue>? = null
            private set

        /**
         * The steps of the show's scan level, cheapest first. Each gets a way to say how far it is, from 0 to 1. The
         * compare checks the whole episode first: it is cheap, and the light scan transcribes round what it finds.
         */
        fun steps(): List<Pair<String, suspend ((Float) -> Unit) -> List<Segment>>> = buildList {
            val ads = show.ads
            if (ads.insertion == AdSettings.Insertion.DETECT) add("Compare" to { _ -> compare(episode, file).also { compared += it } })
            if (ads.scan >= AdSettings.Scan.AUDIO) {
                add("Chapters" to { _ -> chapters(episode, file, duration) })
                add("Intro and outro" to { _ -> repeated(episode, show, file, duration) })
            }
            if (ads.transcribes) add("Read transcript" to { part -> adverts(part) })
        }

        /**
         * YAMNet's music map (the light scan's areas, and a clue for the classifier), the transcript of the scan's
         * ranges, then the classifier's finds in it.
         */
        private suspend fun adverts(part: (Float) -> Unit): List<Segment> = withModels {
            val music = scanModels.music(file, duration) { part(it * MUSIC_SHARE) }
            val ranges = if (show.ads.scan == AdSettings.Scan.FULL) listOf(0L..duration) else LightScan.ranges(duration, music, compared)
            val transcriptPart = { done: Float -> part(MUSIC_SHARE + done * (TRANSCRIPT_SHARE - MUSIC_SHARE)) }
            val cues = words(episode, file, ranges, transcriptPart, notes).also { transcript = it }
            scanModels.finder().use { f ->
                f.adverts.find(cues, AdvertFinder.Episode(show.title, episode.title, episode.description, music)) {
                    part(TRANSCRIPT_SHARE + it * (1 - TRANSCRIPT_SHARE))
                }
            }
        }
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
     * Downloads the episode again, on a new connection with the other user agent, and compares the two. MP3 files are
     * compared by their frames, as they stream in. Other files can only be compared whole.
     */
    private suspend fun compare(episode: EpisodeEntity, file: File): List<Segment> {
        // The other request than the download's. A host that refuses the download tool's request gets the app's own.
        val ask = !episode.requestWithoutAds
        val client = http.newConnections()
        val isMp3 = episode.mimeType?.contains("mpeg") == true || file.name.endsWith(".mp3")
        if (!isMp3) return compareWhole(client, episode, file, ask)
        val first = withContext(Dispatchers.IO) { file.inputStream().buffered().use(Mp3Frames::read) }
        val second = withContext(Dispatchers.IO) {
            client.getAudio(episode.audioUrl, ask).use { Mp3Frames.read(it.body!!.byteStream()) }
        }
        return Compare.mp3(first, second, secondFromStart = true, secondToEnd = true)
    }

    private suspend fun compareWhole(client: OkHttpClient, episode: EpisodeEntity, file: File, ask: Boolean): List<Segment> {
        val temp = File(file.parentFile, "${file.name}.compare")
        try {
            withContext(Dispatchers.IO) {
                client.getAudio(episode.audioUrl, ask).use { response ->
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
        AudioDecoder.decode(file, fromMs, toMs, Fingerprint.SAMPLE_RATE, builder::add)
        return builder.build()
    }

    /**
     * The words: the feed's transcript if it has a timed one, else a transcript that Whisper makes on the phone, of
     * [ranges] only. The note says where Whisper ran: on the NPU or the CPU.
     */
    private suspend fun words(
        episode: EpisodeEntity,
        file: File,
        ranges: List<LongRange>,
        part: (Float) -> Unit,
        notes: MutableList<String>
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
                    first to transcribe(file, ranges, first, part)
                } catch (e: NpuNotStarted) {
                    // From now on, and for this scan too: the CPU model.
                    npuFailed()
                    notes += e.message.orEmpty()
                    val cpu = speechModel()
                    cpu to transcribe(file, ranges, cpu, part)
                }
                notes += "${model.label} ran on the ${done.engine}"
                done.cues
            }
        }
        return cues
    }

    /** Transcribes with [model], once it is on the phone. Until then, the scan fails and the model downloads on Wi-Fi. */
    private fun transcribe(file: File, ranges: List<LongRange>, model: SpeechModel, part: (Float) -> Unit) = if (whisper.ready(model)) {
        // The transcript is most of the scan's time: its progress moves the ring. One scan runs at a time.
        whisper.transcribe(file, ranges, model, progress = part)
    } else {
        fetchModel(whisper.files(model))
        throw ModelNotReady("${model.label} is not on the phone yet. It downloads on Wi-Fi")
    }

    /** Runs [block] once the sound and text models are on the phone. Until then, the step fails and they download on Wi-Fi. */
    private inline fun <T> withModels(block: () -> T): T {
        if (!scanModels.ready()) {
            fetchModel(scanModels)
            throw ModelNotReady("${scanModels.label} are not on the phone yet. They download on Wi-Fi")
        }
        return block()
    }

    private companion object {
        const val MAX_TAG = 16 shl 20

        /** The shares of the "Read transcript" step: the music map, then the transcript, then the classifier. */
        const val MUSIC_SHARE = 0.1f
        const val TRANSCRIPT_SHARE = 0.9f
    }
}

/**
 * A model that a scan needs is not on the phone yet: its download has started (on Wi-Fi). The scan waits, and
 * `ModelWorker` starts the waiting scans when the download ends. A scan saved with a failure note would never run again.
 */
class ModelNotReady(message: String) : Exception(message)
