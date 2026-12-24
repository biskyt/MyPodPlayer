package com.biskyt.mypodplayer.lab

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import android.net.Uri
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * The lab: one run of the scan test ([ScanTest], 2026-12-23), then one report, saved to the Download folder. It shows
 * where a scan's time and battery go on the phone, step by step.
 */
class Lab(private val context: Context, private val log: (String) -> Unit) {
    private val report = StringBuilder()
    private val measure = Measure(context)
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val downloads = Downloads(File(context.filesDir, "models"), http, ::line)

    /** The report in the Download folder, written line by line: a run that Android stops keeps its results so far. */
    private var out: OutputStream? = null

    private fun line(text: String) {
        report.append(text).append('\n')
        runCatching { out?.apply { write("$text\n".toByteArray()) }?.flush() }
        log(text)
    }

    /**
     * Runs the test in two phases, and gives the name of the report in the Download folder:
     * 1. Every download: the models, then each episode with one second copy (the reference adverts). Then
     *    [downloadsDone]: the rest needs no network.
     * 2. The scan test on the kept episodes.
     * Each finished step goes in the record ([LabState]). A run that Android stopped goes on after its last finished step.
     */
    fun run(downloadsDone: () -> Unit): String {
        val state = LabState(context)
        val resumed = state.report
        val name = if (resumed != null) {
            reopen(resumed.second)
            line("")
            line("######## Resumed at ${LocalDateTime.now()}: the finished steps are kept.")
            resumed.first
        } else {
            removeOldFiles()
            val started = LocalDateTime.now()
            val (saved, address) = open("scan-test-${started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))}.txt")
            state.report = saved to address
            line("Scan test, $started")
            line("The report: $saved, written as the run goes.")
            line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}" + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ", chip ${Build.SOC_MODEL}" else "")
            line(if (measure.charging()) "The phone is ON THE CHARGER: the battery numbers mean nothing in this run." else "The phone is not on the charger: the battery numbers count.")
            saved
        }
        LabService.report = name
        state.dir.mkdirs()
        val summary = mutableListOf<String>()
        val test = ScanTest(context, measure, ::line, summary) { prepareNpu() }

        if (!state.done("models")) {
            step("Models") {
                if (!downloads.ready(Model.QUALCOMM_TINY)) downloads.fetch(Model.QUALCOMM_TINY)
                models()
                state.finished("models")
            }
        }
        ScanTest.SHOWS.forEachIndexed { i, show ->
            if (state.done("download $i")) return@forEachIndexed
            // A download that fails (Wi-Fi gone, a host's error) tries again twice, 30 s apart, before the run goes on.
            for (attempt in 1..DOWNLOAD_TRIES) {
                val ok = step("Download ${i + 1} of ${ScanTest.SHOWS.size}: ${show.name}, try $attempt") {
                    val episode = test.episode(show) { url, file -> downloads.download(url, file) } ?: error("No episode")
                    line("${episode.title}: ${episode.url}")
                    val a = File(state.dir, "$i.mp3")
                    val b = File(context.cacheDir, "copy-b.mp3")
                    // The first copy as the app's download on "Ask" (the library's own agent), the second as the app's
                    // compare: another agent, on a new connection.
                    downloads.download(episode.url, a, agent = ASK_AGENT)
                    downloads.download(episode.url, b, agent = APP_AGENT, newConnection = true)
                    val (truth, cost) = measure.run { test.reference(a, b) }
                    line("Step compare (the frames of two copies, ${a.length() shr 20} MB and ${b.length() shr 20} MB): $cost")
                    b.delete()
                    File(state.dir, "$i.txt").writeText(
                        listOf(episode.title.replace('\n', ' '), episode.description.replace('\n', ' ')).joinToString("\n") + "\n" +
                            truth.joinToString("\n") { "${it.startMs} ${it.endMs}" },
                    )
                }
                if (ok) break
                if (attempt < DOWNLOAD_TRIES) Thread.sleep(RETRY_MS)
            }
            state.finished("download $i")
        }
        line("")
        line("######## ALL DOWNLOADS ARE DONE. It is safe to turn off Wi-Fi: the scan test needs no network.")
        downloadsDone()

        step("Scan test") {
            val left = ScanTest.SHOWS.indices.filterNot { state.done("scan $it") }.mapNotNull { i -> saved(state, i) }
            test.run(models(), left) { e ->
                val i = ScanTest.SHOWS.indexOf(e.show)
                summary.forEach { state.summary("scan", it) }
                summary.clear()
                state.finished("scan $i")
                e.file.delete()
            }
        }
        line("")
        line("== Summary")
        state.summaries("scan").forEach(::line)
        line("")
        line("The run ended.")
        runCatching { out?.close() }
        out = null
        state.clear()
        return name
    }

    /** The short decode test ([DecodeTest]) on one episode, with its own report. Gives the report's name. */
    fun runDecodeTest(): String {
        val started = LocalDateTime.now()
        val (saved, _) = open("decode-test-${started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))}.txt")
        LabService.report = saved
        line("Decode test, $started")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}. The screen is " +
            (if (context.getSystemService(android.os.PowerManager::class.java).isInteractive) "on" else "off") + " at the start.")
        step("Decode test") {
            val show = ScanTest.SHOWS[1]
            val test = ScanTest(context, measure, ::line, mutableListOf()) {}
            val episode = test.episode(show) { url, file -> downloads.download(url, file) } ?: error("No episode")
            val file = File(context.cacheDir, "decode-test.mp3")
            line("${show.name} · ${episode.title}")
            downloads.download(episode.url, file, agent = ASK_AGENT)
            try {
                DecodeTest(context, measure, ::line).run(file)
            } finally {
                file.delete()
            }
        }
        line("")
        line("The run ended.")
        runCatching { out?.close() }
        out = null
        return saved
    }

    /** A downloaded episode from the record, or null when its download failed. */
    private fun saved(state: LabState, i: Int): ScanTest.Saved? {
        val file = File(state.dir, "$i.mp3").takeIf { it.exists() } ?: return null
        val lines = File(state.dir, "$i.txt").takeIf { it.exists() }?.readLines() ?: return null
        val truth = lines.drop(2).filter { it.isNotBlank() }.map { l ->
            l.split(' ').let { Segment(it[0].toLong(), it[1].toLong(), SegmentKind.AD, SegmentSource.COMPARE) }
        }
        return ScanTest.Saved(ScanTest.SHOWS[i], lines[0], lines.getOrElse(1) { "" }, file, truth)
    }

    /** Runs one step, and says whether it worked. A step that fails is noted in the report. */
    private fun step(name: String, block: () -> Unit): Boolean {
        line("")
        line("######## $name")
        return try {
            block()
            true
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("$name stopped: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    /** Makes the report in Download/Speech lab (Android 10 and later), else in the app's own folder: its name and address. */
    private fun open(name: String): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("No Download folder")
            out = context.contentResolver.openOutputStream(uri, "wa")
            return "Download/$FOLDER/$name" to uri.toString()
        }
        val file = File(context.getExternalFilesDir(null), name)
        out = file.outputStream()
        return file.path to file.path
    }

    /** Opens the report of a run that stopped, to add to its end. */
    private fun reopen(address: String) {
        out = if (address.startsWith("content:")) context.contentResolver.openOutputStream(Uri.parse(address), "wa") else FileOutputStream(address, true)
    }

    /** Deletes what the earlier tests left: the other models, old records and copies of episodes. */
    private fun removeOldFiles() {
        val keep = setOf(downloads.dir(Model.QUALCOMM_TINY).name, YAMNET_FILE, MINILM_FILE, VOCAB_FILE)
        val old = File(context.filesDir, "models").listFiles().orEmpty().filter { it.name !in keep } +
            context.filesDir.listFiles().orEmpty().filter { it.name !in setOf("models", "scan-state.txt", "scan-episodes") } +
            context.cacheDir.listFiles().orEmpty()
        if (old.isEmpty()) return
        val bytes = old.sumOf { f -> f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
        old.forEach { it.deleteRecursively() }
        line("Deleted the files of earlier tests: ${bytes shr 20} MB")
    }

    /** The scan's models, as the app has them: Qualcomm's Whisper-Tiny, YAMNet, and MiniLM with its word list. */
    private fun models(): ScanTest.Models {
        fun file(name: String, url: String, bytes: Long) = File(context.filesDir, "models/$name").also {
            if (it.length() != bytes) {
                line("Downloading $name (${bytes shr 20} MB)")
                downloads.download(url, it.apply { parentFile?.mkdirs() })
            }
            check(it.length() == bytes) { "$name is not whole" }
        }
        return ScanTest.Models(
            downloads.dir(Model.QUALCOMM_TINY),
            file(YAMNET_FILE, YAMNET, YAMNET_BYTES),
            file(MINILM_FILE, "$HF_MINILM/onnx/model_quantized.onnx", MINILM_BYTES),
            file(VOCAB_FILE, "$HF_MINILM/vocab.txt", VOCAB_BYTES),
        )
    }

    /** QNN's NPU driver finds its "skel" library only in ADSP_LIBRARY_PATH: set it before each QNN session. */
    private fun prepareNpu() {
        val libraries = context.applicationInfo.nativeLibraryDir
        Os.setenv("ADSP_LIBRARY_PATH", "$libraries;/odm/lib/rfsa/adsp;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp;/dsp", true)
    }

    private companion object {
        const val FOLDER = "Speech lab"
        const val DOWNLOAD_TRIES = 3
        const val RETRY_MS = 30_000L
        const val ASK_AGENT = "okhttp/4.12.0"
        const val APP_AGENT = "MyPodPlayer/lab (+https://biskyt.github.io/mypodplayer/privacy.html)"
        const val YAMNET_FILE = "yamnet.tflite"
        const val MINILM_FILE = "minilm.onnx"
        const val VOCAB_FILE = "minilm-vocab.txt"
        const val YAMNET = "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite"
        const val YAMNET_BYTES = 4_126_810L
        const val HF_MINILM = "https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/751bff37182d3f1213fa05d7196b954e230abad9"
        const val MINILM_BYTES = 22_972_370L
        const val VOCAB_BYTES = 231_508L
    }
}
