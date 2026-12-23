package com.biskyt.mypodplayer.lab

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.Process
import com.biskyt.mypodplayer.core.ads.AdvertClassifier
import com.biskyt.mypodplayer.core.ads.AdvertFinder
import com.biskyt.mypodplayer.core.ads.AdvertText
import com.biskyt.mypodplayer.core.ads.Compare
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.LightScan
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import com.biskyt.mypodplayer.core.ads.MusicMap
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.ads.WordPiece
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.QnnWhisperModel
import com.biskyt.mypodplayer.core.whisper.Whisper
import com.biskyt.mypodplayer.core.whisper.WhisperModel
import com.biskyt.mypodplayer.core.whisper.WhisperText
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import kotlin.math.abs
import org.json.JSONObject
import org.tensorflow.lite.Interpreter

/**
 * The scan test (the owner, 2026-12-23: "build a simple test app to gather the information you need"): where a scan's
 * time and battery go on the phone, step by step, with the app's own code and models. For each episode:
 * 1. The decode of the whole file, alone.
 * 2. The music map: the decode with YAMNet on each window, as the app's scans make it.
 * 3. The transcript of a light scan's parts, and then of the whole episode (a full scan): the decode, the model's
 *    encoder and decoder, and the rest (Whisper's features and rules).
 * 4. The advert classifier on each transcript: the text model one phrase at a time (as the app), and in batches, with
 *    how much the batches change the results.
 * 5. What each scan found, against the reference adverts from a second download.
 * The transcripts go into the report too (T lines), so that later tests of the classifier need no new run.
 */
class ScanTest(
    private val context: Context,
    private val measure: Measure,
    private val line: (String) -> Unit,
    private val summary: MutableList<String>,
    private val prepareNpu: () -> Unit,
) {
    /** [skip]: the newest episodes to leave out. */
    class Show(val name: String, val feed: String, val host: String, val skip: Int = 0)

    /** An episode in a feed. */
    class Episode(val title: String, val url: String, val description: String)

    /** One downloaded episode: its file, its feed text, and the reference adverts from its second copy. */
    class Saved(val show: Show, val title: String, val description: String, val file: File, val truth: List<Segment>?)

    /** The model files of a run. */
    class Models(val whisper: File, val yamnet: File, val miniLm: File, val vocab: File)

    /** Runs the test on [episodes] (no network), and calls [done] after each one. */
    fun run(models: Models, episodes: List<Saved>, done: (Saved) -> Unit) {
        prepareNpu()
        QnnWhisperModel(File(models.whisper, "encoder.onnx"), File(models.whisper, "decoder.onnx")).use { npu ->
            val text = WhisperText.parse(File(models.whisper, "vocab.json").readText(), npu.tokens)
            TextModel(models.miniLm, WordPiece(models.vocab.readLines())).use { miniLm ->
                val classifier = classifier()
                for (e in episodes) {
                    try {
                        test(e, npu, text, models.yamnet, miniLm, classifier)
                    } catch (@Suppress("TooGenericExceptionCaught") x: Exception) {
                        line("Failed: ${x.javaClass.simpleName}: ${x.message}")
                        summary += "${e.show.name}: failed (${x.message?.take(REASON)})"
                    }
                    done(e)
                }
            }
        }
    }

    /** The newest episode of 20 minutes or more, after the [Show.skip] newest ones. */
    fun episode(show: Show, download: (String, File) -> Unit): Episode? {
        val feed = File(context.cacheDir, "feed.xml")
        download(show.feed, feed)
        return ITEM.findAll(feed.readText()).mapNotNull { m ->
            val item = m.groupValues[1]
            val title = TITLE.find(item)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val enclosure = ENCLOSURE.find(item) ?: return@mapNotNull null
            val url = URL.find(enclosure.value)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val bytes = LENGTH.find(enclosure.value)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val description = DESCRIPTION.find(item)?.groupValues?.get(1).orEmpty().replace(TAG, " ").replace(SPACES, " ").trim()
            // By the feed's length when it gives one: some hosts give no size, and a short extra episode says little.
            val seconds = DURATION.find(item)?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.fold(0L) { all, part -> all * 60 + part.toLong() }
            val longEnough = if (seconds != null) seconds >= MIN_SECONDS else bytes == 0L || bytes > MIN_BYTES
            Episode(title, url, description).takeIf { longEnough }
        }.drop(show.skip).firstOrNull()
    }

    /** The parts that differ between two downloads (the app's compare), or null when the files are the same. */
    fun reference(a: File, b: File): List<Segment> =
        Compare.mp3(Mp3Frames.read(a.inputStream().buffered()), Mp3Frames.read(b.inputStream().buffered()), secondFromStart = true, secondToEnd = true)

    @Suppress("LongParameterList", "LongMethod")
    private fun test(e: Saved, npu: QnnWhisperModel, text: WhisperText, yamnet: File, miniLm: TextModel, classifier: AdvertClassifier) {
        line("")
        line("== ${e.show.name} (${e.show.host}) · ${e.title}")
        val truth = e.truth.orEmpty()
        if (e.truth == null) line("No reference: no second copy.") else if (truth.isEmpty()) line("No reference: the two copies had the same audio.")
        truth.forEach { line("Reference ${it.startMs} ${it.endMs}") }
        val lengthMs = AudioDecoder.durationMs(e.file) ?: error("No length")
        line("Length ${lengthMs / 1000} s, ${e.file.length() shr 20} MB")

        // 1. The decode alone.
        val (samples, decode) = measure.run {
            var n = 0L
            AudioDecoder.decode(e.file, 0, lengthMs, LogMel.RATE) { _, count -> n += count }
            n
        }
        line("Step decode (whole file, to 16 kHz, $samples samples): $decode")

        // 2. The music map, as the app makes it: YAMNet on each window as the sound decodes.
        val (music, musicCost) = measure.run { musicMap(yamnet, e.file, lengthMs) }
        line("Step music map (decode and YAMNet, ${music.marks.length} windows): $musicCost")
        line("Marks ${music.marks}")

        // 3. The transcripts: a light scan's parts (with no compare, as a podcast on "Ask"), then the whole episode.
        val lightRanges = LightScan.ranges(lengthMs, music, emptyList())
        val lightShare = lightRanges.sumOf { it.last - it.first } * 100 / lengthMs
        line("Light scan's parts: $lightShare% of the episode: " + lightRanges.joinToString { "${it.first / 1000}–${it.last / 1000} s" })
        val light = transcribe("light", e.file, lightRanges, npu, text)
        val full = transcribe("full", e.file, listOf(0L..lengthMs), npu, text)
        full.cues.forEach { c -> line("T ${c.startMs} ${c.endMs} ${c.text.trim()}") }

        // 4. The classifier, one phrase at a time and in batches.
        val about = AdvertFinder.Episode(e.show.name, e.title, e.description, music)
        val lightFound = classify("light", light.cues, about, miniLm, classifier, batches = false)
        val fullFound = classify("full", full.cues, about, miniLm, classifier, batches = true)

        // 5. What each scan found.
        line("Finds light: " + against(lightFound.segments, truth))
        line("Finds full: " + against(fullFound.segments, truth))
        summary += "${e.show.name}: ${lengthMs / 60_000} min · decode ${decode.seconds} · music ${musicCost.seconds} · " +
            "light $lightShare%: transcript ${light.cost.seconds}, text ${lightFound.cost.seconds} · " +
            "full: transcript ${full.cost.seconds}, text ${fullFound.cost.seconds}" +
            (fullFound.batch?.let { ", in batches ${it.seconds}" } ?: "") +
            " · battery µAh: decode ${decode.chargeUah}, music ${musicCost.chargeUah}, light ${light.cost.chargeUah}, full ${full.cost.chargeUah}" +
            " · adverts found: light ${hits(lightFound.segments, truth)}, full ${hits(fullFound.segments, truth)} of ${truth.size}"
    }

    private val Cost.seconds get() = "${wallMs / 1000} s"

    private fun musicMap(model: File, file: File, lengthMs: Long): MusicMap {
        val marks = StringBuilder()
        Interpreter(model, Interpreter.Options().setNumThreads(THREADS)).use { tflite ->
            val out = Array(1) { FloatArray(tflite.getOutputTensor(0).shape().last()) }
            val input = ByteBuffer.allocateDirect(YAMNET_WINDOW * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val window = input.asFloatBuffer()
            AudioDecoder.decode(file, 0, lengthMs, LogMel.RATE) { pcm, count ->
                for (i in 0 until count) {
                    window.put(pcm[i] / SHORT_SCALE)
                    if (window.hasRemaining()) continue
                    window.rewind()
                    input.rewind()
                    tflite.run(input, out)
                    val speech = out[0][SPEECH] > SPEECH_ON
                    val music = out[0][MUSIC] > MUSIC_ON
                    marks.append(if (music && speech) 'M' else if (music) 'm' else if (speech) 's' else '.')
                }
            }
        }
        return MusicMap(marks.toString())
    }

    private class Transcript(val cues: List<Cue>, val cost: Cost)

    /** The transcript of [ranges], in pieces of 10 minutes as the app, with the time of each part of the work. */
    private fun transcribe(name: String, file: File, ranges: List<LongRange>, npu: QnnWhisperModel, text: WhisperText): Transcript {
        val timed = TimedModel(npu)
        val whisper = Whisper(timed, text)
        var decodeMs = 0L
        var whisperMs = 0L
        var cpuMs = 0L
        val (cues, cost) = measure.run {
            ranges.flatMap { r -> (r.first until r.last step PIECE_MS).map { it..minOf(it + PIECE_MS, r.last) } }.flatMap { piece ->
                val t0 = System.currentTimeMillis()
                val shorts = ShortList()
                AudioDecoder.decode(file, piece.first, piece.last, LogMel.RATE, shorts::add)
                val pcm = shorts.toArray().let { s -> FloatArray(s.size) { s[it] / SHORT_SCALE } }
                decodeMs += System.currentTimeMillis() - t0
                val w0 = System.currentTimeMillis()
                val c0 = Process.getElapsedCpuTime()
                whisper.transcribe(pcm, piece.first).also {
                    whisperMs += System.currentTimeMillis() - w0
                    cpuMs += Process.getElapsedCpuTime() - c0
                }
            }
        }
        val audioS = ranges.sumOf { it.last - it.first } / 1000
        val other = whisperMs - timed.encoderMs - timed.decoderMs
        line(
            "Step transcript $name ($audioS s of audio, ${timed.windows} windows, ${timed.steps} decoder steps, ${cues.size} phrases): " +
                "decode ${decodeMs / 1000.0} s, encoder ${timed.encoderMs / 1000.0} s, decoder ${timed.decoderMs / 1000.0} s, " +
                "features and rules ${other / 1000.0} s, Whisper's CPU ${cpuMs / 1000.0} s. All: $cost",
        )
        return Transcript(cues, cost)
    }

    private class Found(val segments: List<Segment>, val cost: Cost, val batch: Cost?)

    /**
     * The classifier's finds in [cues], with the text model one phrase at a time (as the app). With [batches], the same
     * texts go through the model in batches too: the time, and how much the vectors and the finds change.
     */
    @Suppress("LongParameterList")
    private fun classify(name: String, cues: List<Cue>, about: AdvertFinder.Episode, model: TextModel, classifier: AdvertClassifier, batches: Boolean): Found {
        val vectors = LinkedHashMap<String, FloatArray>()
        val (segments, cost) = measure.run { AdvertFinder(classifier) { t -> model.embed(t).also { vectors[t] = it } }.find(cues, about) }
        line("Step text model $name, one at a time (${vectors.size} texts): $cost")
        segments.forEach { line("Found $name ${it.startMs} ${it.endMs} ${it.kind} ${it.confidence}") }
        if (!batches) return Found(segments, cost, null)
        var best: Cost? = null
        for (size in BATCHES) {
            // The texts in the order of their length, so that a batch has little padding.
            val texts = vectors.keys.sortedBy { it.length }
            val (batched, batchCost) = measure.run { texts.chunked(size).flatMap { model.embed(it) } }
            val change = texts.indices.maxOfOrNull { i -> vectors.getValue(texts[i]).indices.maxOf { k -> abs(vectors.getValue(texts[i])[k] - batched[i][k]) } } ?: 0f
            val byText = texts.zip(batched).toMap()
            val same = AdvertFinder(classifier) { t -> byText[t] ?: model.embed(t) }.find(cues, about)
                .map { it.startMs to it.endMs } == segments.map { it.startMs to it.endMs }
            line("Step text model $name, batches of $size: $batchCost. Largest change of a vector's value: $change. The finds are ${if (same) "the same" else "DIFFERENT"}.")
            if (best == null || batchCost.wallMs < best.wallMs) best = batchCost
        }
        return Found(segments, cost, best)
    }

    /** The reference adverts that [found] covers by half or more. */
    private fun hits(found: List<Segment>, truth: List<Segment>) = truth.count { t -> covered(t, found) * 2 >= t.endMs - t.startMs }

    private fun covered(part: Segment, by: List<Segment>) = by.sumOf { (minOf(it.endMs, part.endMs) - maxOf(it.startMs, part.startMs)).coerceAtLeast(0) }

    /** [found] against the reference: the reference adverts found, and the finds outside every reference advert. */
    private fun against(found: List<Segment>, truth: List<Segment>): String {
        val outside = found.filter { covered(it, truth) == 0L }
        return "${found.size} parts, ${found.sumOf { it.endMs - it.startMs } / 1000} s. " +
            "${hits(found, truth)} of ${truth.size} reference adverts found. " +
            "${outside.size} finds outside the reference (host reads, self promotion or wrong): " +
            outside.joinToString { "${it.startMs / 1000}–${it.endMs / 1000} s ${it.kind}" }
    }

    private fun classifier(): AdvertClassifier {
        val json = JSONObject(context.assets.open("advert_classifier.json").bufferedReader().readText())
        val weights = json.getJSONArray("weights")
        return AdvertClassifier(FloatArray(weights.length()) { weights.getDouble(it).toFloat() }, json.getDouble("bias").toFloat(), json.getDouble("threshold").toFloat())
    }

    /** Counts the time of the model's encoder (one run for each window) and of its decoder (one run for each token). */
    private class TimedModel(private val model: WhisperModel) : WhisperModel {
        var encoderMs = 0L
        var decoderMs = 0L
        var windows = 0
        var steps = 0
        private var encoderNs = 0L
        private var decoderNs = 0L
        override val engine get() = model.engine
        override val tokens get() = model.tokens
        override val maxSteps get() = model.maxSteps

        override fun start(features: FloatArray): WhisperModel.Decoding {
            val t0 = System.nanoTime()
            val decoding = model.start(features)
            encoderNs += System.nanoTime() - t0
            encoderMs = encoderNs / NS_IN_MS
            windows++
            return object : WhisperModel.Decoding {
                override fun next(token: Int): FloatArray {
                    val s0 = System.nanoTime()
                    return decoding.next(token).also {
                        decoderNs += System.nanoTime() - s0
                        decoderMs = decoderNs / NS_IN_MS
                        steps++
                    }
                }

                override fun close() = decoding.close()
            }
        }
    }

    /** MiniLM on the CPU, as the app runs it ([embed] of one text), and for many texts in one run. */
    class TextModel(model: File, private val words: WordPiece) : AutoCloseable {
        private val env = OrtEnvironment.getEnvironment()
        private val session = env.createSession(model.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS) })
        private val hasTypes = "token_type_ids" in session.inputNames

        fun embed(text: String): FloatArray = embed(listOf(text)).single()

        /** The unit vector of each text: the mean of the last layer over the text's own tokens. Shorter texts are padded. */
        fun embed(texts: List<String>): List<FloatArray> {
            val ids = texts.map { words.encode(it, MAX_TOKENS) }
            val width = ids.maxOf { it.size }
            val shape = longArrayOf(ids.size.toLong(), width.toLong())
            val flat = LongArray(ids.size * width)
            val mask = LongArray(ids.size * width)
            ids.forEachIndexed { row, tokens ->
                tokens.copyInto(flat, row * width)
                mask.fill(1, row * width, row * width + tokens.size)
            }
            val inputs = buildMap {
                put("input_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(flat), shape))
                put("attention_mask", OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape))
                if (hasTypes) put("token_type_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(flat.size)), shape))
            }
            try {
                session.run(inputs).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val hidden = result[0].value as Array<Array<FloatArray>>
                    return ids.mapIndexed { row, tokens ->
                        val mean = FloatArray(hidden[row][0].size)
                        for (t in tokens.indices) for (i in mean.indices) mean[i] += hidden[row][t][i] / tokens.size
                        AdvertText.unit(mean)
                    }
                }
            } finally {
                inputs.values.forEach { it.close() }
            }
        }

        override fun close() = session.close()
    }

    companion object {
        val SHOWS = listOf(
            // The owner's shows.
            Show("Off Menu", "https://feeds.acast.com/public/shows/b19ac1f5-6adf-4c8b-aa1a-2af2160f99e4", "Acast"),
            Show("Wolf & Owl", "https://feeds.megaphone.fm/GLT9487939818", "Megaphone"),
            Show("No Such Thing As A Fish", "https://audioboom.com/channels/2399216.rss", "Audioboom"),
            Show("The Romesh Ranganathan Show", "https://feeds.megaphone.fm/romesh", "Megaphone"),
            Show("David Tennant Does a Podcast With…", "https://rss.pdrl.fm/b405b3/feeds.megaphone.fm/davidtennant", "Megaphone"),
            Show("Elis James and John Robins", "https://feeds.acast.com/public/shows/698b89c05e0cb52f15bcde20", "Acast"),
            Show("Conan O'Brien Needs A Friend", "https://feeds.simplecast.com/dHoohVNH", "Simplecast"),
            Show("Lateral with Tom Scott", "https://feeds.megaphone.fm/lateralcast", "Megaphone"),
            Show(
                "Stuff You Missed in History Class",
                "https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/cfb428ef-eafc-44d0-9d09-ae2701747e6f/fb626e1f-112c-4246-a40d-ae2701747e7d/podcast.rss",
                "Omny",
            ),
            // A control: BBC podcasts have no adverts in the UK.
            Show("Desert Island Discs", "https://podcasts.files.bbci.co.uk/b006qnmr.rss", "BBC"),
        )
        const val MIN_BYTES = 15L shl 20
        const val PIECE_MS = 10 * 60_000L
        const val REASON = 120
        private const val NS_IN_MS = 1_000_000L
        private const val THREADS = 4
        private const val MAX_TOKENS = 256
        private val BATCHES = listOf(4, 16)
        private const val YAMNET_WINDOW = 15_600
        private const val SHORT_SCALE = 32_768f
        private const val SPEECH = 0
        private const val MUSIC = 132
        private const val SPEECH_ON = 0.3f
        private const val MUSIC_ON = 0.2f
        val ITEM = Regex("<item[ >](.*?)</item>", RegexOption.DOT_MATCHES_ALL)
        val TITLE = Regex("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", RegexOption.DOT_MATCHES_ALL)
        val DESCRIPTION = Regex("<description>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</description>", RegexOption.DOT_MATCHES_ALL)
        val TAG = Regex("<[^>]+>|&[a-z#0-9]+;")
        val SPACES = Regex("\\s+")
        val DURATION = Regex("<itunes:duration>\\s*(\\d+)(?::(\\d+))?(?::(\\d+))?\\s*</itunes:duration>")
        const val MIN_SECONDS = 20 * 60L
        val ENCLOSURE = Regex("<enclosure[^>]*>")
        val URL = Regex("url=\"([^\"]+)\"")
        val LENGTH = Regex("length=\"(\\d+)\"")
    }
}
