package com.biskyt.mypodplayer.lab

import android.content.Context
import android.os.Build
import android.system.Os
import com.biskyt.mypodplayer.core.ads.Compare
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.ads.SponsorFinder
import com.biskyt.mypodplayer.core.whisper.CtcModel
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.OrtWhisperModel
import com.biskyt.mypodplayer.core.whisper.QnnWhisperModel
import com.biskyt.mypodplayer.core.whisper.Whisper
import com.biskyt.mypodplayer.core.whisper.WhisperModel
import com.biskyt.mypodplayer.core.whisper.WhisperText
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * The lab: one run of every test on one fixed episode (The Gadget Show Podcast, from its public feed), with what each
 * method cost. The reference adverts come from two downloads: Acast puts adverts into a download with an app's user
 * agent, and none into one with OkHttp's own (MyPodPlayer's tests of 2026-12-12).
 */
class Lab(private val context: Context, private val log: (String) -> Unit) {
    private val report = StringBuilder()
    private val measure = Measure(context)
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val downloads = Downloads(File(context.filesDir, "models"), http, ::line)
    private val summary = mutableListOf<String>()

    /** Each transcript made in this run, for Gemini Nano's check. */
    private val transcripts = linkedMapOf<String, List<Cue>>()

    /** YAMNet's music parts, for the text model's check. */
    private var music: List<Segment> = emptyList()

    private fun line(text: String) {
        report.append(text).append('\n')
        log(text)
    }

    fun run(): File {
        line("Speech lab, ${LocalDateTime.now()}")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, chip ${chip()}")
        if (measure.charging()) line("The phone charges: the battery figures are not useful. Unplug it for them.")
        try {
            all()
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("The run stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
        line("")
        line("== Summary")
        summary.forEach(::line)
        return File(context.filesDir, "reports/speech-lab.txt").apply {
            parentFile?.mkdirs()
            writeText(report.toString())
        }
    }

    private fun all() {
        for (model in Model.entries) {
            if (downloads.ready(model)) continue
            runCatching { downloads.fetch(model) }.onFailure { line("The download of ${model.label} failed: ${it.message}") }
        }
        val withAds = File(context.cacheDir, "with-adverts.mp3")
        val withoutAds = File(context.cacheDir, "without-adverts.mp3")
        if (withAds.length() < CLIP_BYTES) downloads.download(AUDIO, withAds, bytes = CLIP_BYTES)
        if (withoutAds.length() < CLIP_BYTES) downloads.download(AUDIO, withoutAds, agent = "okhttp/4.12.0", bytes = CLIP_BYTES)

        section("Reference: two downloads compared (MP3 frames)")
        val (truth, compareCost) = measure.run {
            Compare.mp3(Mp3Frames.read(withAds.readBytes()), Mp3Frames.read(withoutAds.readBytes()), secondFromStart = true, secondToEnd = false)
        }
        truth.forEach { line("Advert ${time(it.startMs)} to ${time(it.endMs)}") }
        line("Cost: $compareCost")
        summary += "Compare (reference): ${truth.size} adverts, ${truth.sumOf { it.lengthMs } / 1000} s · $compareCost"

        section("Audio decode to 16 kHz")
        val (pcm, decodeCost) = measure.run {
            val shorts = ShortList()
            AudioDecoder.decode(withAds, 0, CLIP_MS, LogMel.RATE, shorts::add)
            shorts.toArray().let { s -> FloatArray(s.size) { s[it] / 32768f } }
        }
        val audioMs = pcm.size * 1000L / LogMel.RATE
        line("${audioMs / 1000} s of audio. Cost: $decodeCost")
        summary += "Decode ${audioMs / 1000} s of audio: $decodeCost"

        section("Sound analysis (no words: silences, loudness, brightness)")
        val (sound, soundCost) = measure.run { SoundAnalysis.find(pcm) }
        sound.forEach { line("Advert? ${time(it.startMs)} to ${time(it.endMs)}") }
        line("Score: ${SoundAnalysis.score(sound, truth)}. Cost: $soundCost")
        summary += "Sound analysis: ${SoundAnalysis.score(sound, truth)} · $soundCost"

        yamnet(pcm, truth)
        repeats(pcm, truth)
        recogniser(pcm, truth, audioMs)

        val setup = npuCheck()
        var baseWords: Set<String>? = null
        for (model in Model.entries.filter { downloads.ready(it) }) {
            section(model.label)
            try {
                val (cues, cost) = measure.run { transcribe(model, pcm, setup) }
                if (model != Model.WAV2VEC2) transcripts[model.label.substringBefore(" (")] = cues
                val words = words(cues)
                if (model == Model.WHISPER_BASE_EN) baseWords = words
                val sponsors = SponsorFinder.find(cues)
                sponsors.forEach { line("Sponsor or advert words ${time(it.startMs)} to ${time(it.endMs)}") }
                val agree = baseWords?.takeIf { model != Model.WHISPER_BASE_EN }?.let { b -> "${100 * (words intersect b).size / b.size.coerceAtLeast(1)}% of base.en's words" }
                line("Words: ${cues.joinToString(" ") { it.text }.take(WORDS_SHOWN)}")
                val speed = "%.1fx real time".format(audioMs.toDouble() / cost.wallMs)
                line("Cost: $cost ($speed)")
                summary += "${model.label}: $speed · ${SoundAnalysis.score(sponsors, truth)}" + (agree?.let { " · $it" } ?: "") + " · $cost"
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                line("Failed: ${e.javaClass.simpleName}: ${e.message}")
                npuLines().forEach { line("System log: $it") }
                summary += "${model.label}: failed (${e.message?.take(REASON)})"
            }
        }
        textAdverts(truth)
        geminiNano(truth)
    }

    /** The text model on each transcript: alone, and with YAMNet's music marks. */
    private fun textAdverts(truth: List<Segment>) {
        section("Text model (MiniLM): is each 30 s part nearer to example adverts or to example show talk?")
        try {
            val (classifier, readyCost) = measure.run { textModel() }
            line("Ready (with the examples' vectors) in: $readyCost")
            classifier.use { c ->
                for ((label, cues) in transcripts) {
                    line("")
                    line("From $label's transcript (the number: how much nearer to the adverts; an advert from ${TextAdverts.AD_MARGIN}):")
                    val (parts, cost) = measure.run { c.parts(cues) }
                    val musicMs = { p: TextAdverts.Part -> music.sumOf { m -> (minOf(m.endMs, p.endMs) - maxOf(m.startMs, p.startMs)).coerceAtLeast(0) } }
                    val alone = parts.filter { it.margin >= TextAdverts.AD_MARGIN }
                    val withMusic = parts.filter {
                        it.margin >= TextAdverts.AD_MARGIN || (it.margin >= TextAdverts.AD_MARGIN_WITH_MUSIC && musicMs(it) >= TextAdverts.MUSIC_MS)
                    }
                    parts.forEach { p ->
                        val mark = if (p in withMusic) "ADVERT" else "show  "
                        line("%s %+.3f %s%s · %s".format(time(p.startMs), p.margin, mark, if (musicMs(p) >= TextAdverts.MUSIC_MS) " ♪" else "  ", p.text.take(SHOWN_TEXT)))
                    }
                    val textScore = SoundAnalysis.score(alone.map(TextAdverts::segment), truth)
                    val bothScore = SoundAnalysis.score(withMusic.map(TextAdverts::segment), truth)
                    line("Text alone: $textScore")
                    line("Text and music: $bothScore")
                    line("Cost: $cost")
                    summary += "MiniLM on $label's transcript: text alone $textScore; with music $bothScore · $cost"
                }
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            summary += "MiniLM: failed (${e.message?.take(REASON)})"
        }
    }

    private fun geminiNano(truth: List<Segment>) {
        section("Gemini Nano: is each 30 s part of the transcript an advert?")
        try {
            GeminiNano(::line).use { nano ->
                val (name, readyCost) = measure.run { nano.ready() }
                line("Model: $name, ready in: $readyCost")
                for ((label, cues) in transcripts) {
                    line("")
                    line("From $label's transcript:")
                    val (found, cost) = measure.run { nano.adverts(cues) }
                    line("Score: ${SoundAnalysis.score(found, truth)}. Cost: $cost")
                    summary += "Gemini Nano on $label's transcript: ${SoundAnalysis.score(found, truth)} · $cost"
                }
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            summary += "Gemini Nano: failed (${e.message?.take(REASON)})"
        }
    }

    private fun textModel(): TextAdverts {
        val dir = File(context.filesDir, "models/minilm").apply { mkdirs() }
        val model = File(dir, "model_quantized.onnx")
        val vocab = File(dir, "vocab.txt")
        if (model.length() < MINILM_BYTES) downloads.download("$MINILM/onnx/model_quantized.onnx", model)
        if (vocab.length() < VOCAB_BYTES) downloads.download("$MINILM/vocab.txt", vocab)
        val examples = { name: String -> context.assets.open(name).bufferedReader().readLines().filter { it.isNotBlank() } }
        return TextAdverts(model, vocab, examples("advert-examples.txt"), examples("show-examples.txt"))
    }

    private fun yamnetModel() = File(context.filesDir, "models/yamnet.tflite").also {
        if (it.length() < YAMNET_BYTES) downloads.download(YAMNET, it.apply { parentFile?.mkdirs() })
    }

    /** The advert test on whole episodes of five shows: its own report. */
    /** The second-download test: which way of making the second copy gives other adverts. */
    fun runDownloads(): File {
        line("Second-download test, ${LocalDateTime.now()}")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        try {
            val adverts = AdvertTest(context, downloads, measure, ::line, summary) {}
            DownloadTest(context, http, adverts, ::line, summary).run()
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("The run stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
        line("")
        line("== Summary")
        summary.forEach(::line)
        return File(context.filesDir, "reports/download-test.txt").apply {
            parentFile?.mkdirs()
            writeText(report.toString())
        }
    }

    fun runAdverts(): File {
        line("Advert test, ${LocalDateTime.now()}")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        line("Raw data for each episode: Reference (ms), Marks (YAMNet, 1 s each), Loud (dB, 1 s each), T lines (Whisper-Tiny: start ms, end ms, text).")
        try {
            if (!downloads.ready(Model.QUALCOMM_TINY)) downloads.fetch(Model.QUALCOMM_TINY)
            AdvertTest(context, downloads, measure, ::line, summary) { prepare(Setup.APP_PATH) }
                .run(downloads.dir(Model.QUALCOMM_TINY), yamnetModel())
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("The run stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
        line("")
        line("== Summary")
        summary.forEach(::line)
        return File(context.filesDir, "reports/advert-test-2.txt").apply {
            parentFile?.mkdirs()
            writeText(report.toString())
        }
    }

    private fun yamnet(pcm: FloatArray, truth: List<Segment>) {
        section("YAMNet (sound classes: music, speech) on each second")
        try {
            val (result, cost) = measure.run { Yamnet(yamnetModel()).run(pcm) }
            music = result.parts
            line("Each mark is about 1 s. M: music and speech, m: music, s: speech, .: other")
            line(result.timeline)
            result.parts.forEach { line("Music part ${time(it.startMs)} to ${time(it.endMs)}") }
            line("Score: ${SoundAnalysis.score(result.parts, truth)}. Cost: $cost")
            summary += "YAMNet music parts: ${SoundAnalysis.score(result.parts, truth)} · $cost"
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            summary += "YAMNet: failed (${e.message?.take(REASON)})"
        }
    }

    /** A second episode of the same show, downloaded now: the adverts put in today can be the same in both. */
    private fun repeats(pcm: FloatArray, truth: List<Segment>) {
        section("Repeats: audio that plays in this episode and another of the same show")
        try {
            val other = File(context.cacheDir, "other-episode.mp3")
            if (other.length() < CLIP_BYTES) {
                val feed = File(context.cacheDir, "feed.xml")
                downloads.download(FEED, feed)
                val url = Regex("<enclosure url=\"([^\"]+)\"").findAll(feed.readText()).map { it.groupValues[1].replace("&amp;", "&") }
                    .first { !it.contains(EPISODE_ID) }
                line("Other episode: $url")
                downloads.download(url, other, bytes = CLIP_BYTES)
            }
            val (found, cost) = measure.run {
                val shorts = ShortList()
                AudioDecoder.decode(other, 0, CLIP_MS, LogMel.RATE, shorts::add)
                val b = shorts.toArray().let { s -> FloatArray(s.size) { s[it] / 32768f } }
                Repeats.find(pcm, b)
            }
            found.forEach { line("Repeat ${time(it.a.startMs)} to ${time(it.a.endMs)} (other episode at ${time(it.bStartMs)})") }
            val parts = found.map { it.a }
            line("Score: ${SoundAnalysis.score(parts, truth)}. Cost (with the other episode's decode): $cost")
            summary += "Repeats in another episode: ${SoundAnalysis.score(parts, truth)} · $cost"
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            summary += "Repeats: failed (${e.message?.take(REASON)})"
        }
    }

    private fun recogniser(pcm: FloatArray, truth: List<Segment>, audioMs: Long) {
        section("Android's on-device speech recogniser")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            line("Needs Android 13 or later")
            return
        }
        try {
            val (cues, cost) = measure.run { OnDeviceRecogniser(context, ::line).transcribe(pcm, RECOGNISER_LIMIT_MS) }
            transcripts["Android's recogniser"] = cues
            val heardMs = cues.lastOrNull()?.endMs ?: 0
            val sponsors = SponsorFinder.find(cues)
            sponsors.forEach { line("Sponsor or advert words ${time(it.startMs)} to ${time(it.endMs)}") }
            val speed = "%.1fx real time".format(heardMs.toDouble() / cost.wallMs)
            line("Cost: $cost ($speed). This app's CPU and memory only: the recogniser runs in another app. The battery figure has both.")
            summary += "On-device recogniser (${heardMs / 1000} of ${audioMs / 1000} s): $speed · ${SoundAnalysis.score(sponsors, truth)} · $cost"
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            summary += "On-device recogniser: failed (${e.message?.take(REASON)})"
        }
    }

    /** The ways to set QNN up: each opens Qualcomm's Whisper-Tiny. Gives C when it opens the NPU. */
    private fun npuCheck(): Setup {
        section("NPU check")
        if (!downloads.ready(Model.QUALCOMM_TINY)) return Setup.ONNX_RUNTIME_PATH
        val works = Setup.entries.filter { setup ->
            val dir = downloads.dir(Model.QUALCOMM_TINY)
            runCatching { QnnWhisperModel(File(dir, "encoder.onnx"), File(dir, "decoder.onnx"), prepare(setup)).close() }
                .onFailure {
                    line("${setup.label}: does not open the NPU: ${it.message}")
                    npuLines().forEach { l -> line("System log: $l") }
                }
                .onSuccess { line("${setup.label}: opens the NPU") }
                .isSuccess
        }
        summary += "NPU check: " + if (works.isEmpty()) "no way opened the NPU" else works.joinToString { it.label } + " opened it"
        // C sets the path itself each time. A depends on ONNX Runtime setting it, which it did only for the first session.
        return works.firstOrNull { it == Setup.APP_PATH } ?: works.firstOrNull() ?: Setup.APP_PATH
    }

    private fun transcribe(model: Model, pcm: FloatArray, setup: Setup): List<Cue> {
        val dir = downloads.dir(model)
        val vocab = File(dir, "vocab.json").readText()
        if (model == Model.WAV2VEC2) return CtcModel(File(dir, "model_int8.onnx"), vocab).use { it.transcribe(pcm, 0) }
        val qnn = prepare(setup)
        val whisper: WhisperModel = when (model) {
            Model.QUALCOMM_BASE, Model.QUALCOMM_TINY -> QnnWhisperModel(File(dir, "encoder.onnx"), File(dir, "decoder.onnx"), qnn)
            else -> OrtWhisperModel(
                File(dir, "encoder_model.onnx"),
                File(dir, "decoder_model_merged_int8.onnx"),
                useNpu = false, // made for the CPU: on the NPU, base.en gave only repeated words
                cacheDir = File(context.cacheDir, "compiled").apply { mkdirs() },
                qnnOptions = qnn,
            ).also { m -> line("Encoder on the ${m.engine}" + (m.npuError?.let { ": $it" } ?: "")) }
        }
        return whisper.use { Whisper(it, WhisperText.parse(vocab, it.tokens)).transcribe(pcm, 0) }
    }

    /** The three ways to set QNN up (as in MyPodPlayer build 10). */
    enum class Setup(val label: String) {
        ONNX_RUNTIME_PATH("A: ONNX Runtime's own library path"),
        FULL_PATH("B: QNN's library by its full path"),
        APP_PATH("C: the app's own ADSP_LIBRARY_PATH"),
    }

    private fun prepare(setup: Setup): Map<String, String> {
        val libraries = context.applicationInfo.nativeLibraryDir
        if (setup == Setup.APP_PATH) {
            Os.setenv("ADSP_LIBRARY_PATH", "$libraries;/odm/lib/rfsa/adsp;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp;/dsp", true)
        } else {
            Os.unsetenv("ADSP_LIBRARY_PATH")
        }
        return if (setup == Setup.FULL_PATH) mapOf("backend_path" to "$libraries/libQnnHtp.so") else emptyMap()
    }

    /** The app's own system log lines about QNN and the NPU, and every warning or error. */
    private fun npuLines(): List<String> = runCatching {
        ProcessBuilder("logcat", "-d", "-t", "400", "-v", "brief", "--pid=${android.os.Process.myPid()}").redirectErrorStream(true).start()
            .inputStream.bufferedReader().use { it.readLines() }
    }.getOrDefault(emptyList())
        .filter { l -> listOf("qnn", "htp", "rpc", "dsp").any { l.contains(it, true) } || l.startsWith("E/") || l.startsWith("W/onnx") }
        .takeLast(SYSTEM_LINES)
        .also { Runtime.getRuntime().exec(arrayOf("logcat", "-c")) }

    private fun words(cues: List<Cue>) = cues.flatMap { c -> c.text.lowercase().split(Regex("[^a-z']+")).filter { it.length > 2 } }.toSet()

    private fun section(title: String) {
        line("")
        line("== $title")
    }

    private fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    private fun chip() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE

    private companion object {
        const val EPISODE_ID = "69b2f5ec6250eadca2d708c8"
        const val AUDIO = "https://sphinx.acast.com/p/open/s/65f88431cb784e0016bfade9/e/$EPISODE_ID/media.mp3"
        const val FEED = "https://feeds.acast.com/public/shows/65f88431cb784e0016bfade9"
        const val YAMNET = "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite"
        const val YAMNET_BYTES = 4_126_810L
        const val RECOGNISER_LIMIT_MS = 6 * 60_000L
        const val MINILM = "https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/751bff37182d3f1213fa05d7196b954e230abad9"
        const val MINILM_BYTES = 22_972_370L
        const val VOCAB_BYTES = 231_508L
        const val SHOWN_TEXT = 70

        /** About 8 minutes: the adverts at the start of the episode and some of the show. */
        const val CLIP_BYTES = 12L shl 20
        const val CLIP_MS = 8 * 60_000L
        const val WORDS_SHOWN = 400
        const val REASON = 120
        const val SYSTEM_LINES = 40
    }
}
