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
 * The lab: one run of the tests whose results are still needed (2026-12-13), then one report, saved to the
 * Download folder:
 * 1. The second-download test: which way of making a second copy of an episode gives other adverts.
 * 2. Advert test 2: the raw data of 10 new episodes, with Qualcomm's Whisper-Tiny on the NPU.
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
     * Runs the tests in two phases, and gives the name of the report in the Download folder:
     * 1. Every download: the models, then each episode with its second copies (the second-download test). The
     *    episodes stay on the phone. Then [downloadsDone]: the rest needs no network.
     * 2. The speech tests on the kept episodes (advert test 2).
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
            val (saved, address) = open("speech-lab-${started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))}.txt")
            state.report = saved to address
            line("Speech lab, $started")
            line("The report: $saved, written as the run goes.")
            line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            saved
        }
        LabService.report = name
        state.dir.mkdirs()
        val downloadSummary = mutableListOf<String>()
        val advertSummary = mutableListOf<String>()
        val adverts = AdvertTest(context, downloads, measure, ::line, advertSummary) { prepareNpu() }
        val copies = DownloadTest(context, http, adverts, ::line, downloadSummary)

        if (!state.done("models")) {
            step("Models") {
                if (!downloads.ready(Model.QUALCOMM_TINY)) downloads.fetch(Model.QUALCOMM_TINY)
                yamnetModel()
                state.finished("models")
            }
        }
        AdvertTest.SHOWS.forEachIndexed { i, show ->
            if (state.done("download $i")) return@forEachIndexed
            // A download that fails (Wi-Fi gone, a host's error) tries again twice, 30 s apart, before the run goes on.
            for (attempt in 1..DOWNLOAD_TRIES) {
                downloadSummary.clear()
                val ok = step("Download ${i + 1} of ${AdvertTest.SHOWS.size}: ${show.name}, try $attempt") {
                    val episode = adverts.episode(show) ?: error("No episode")
                    val truth = copies.one(show, episode.first, episode.second, File(state.dir, "$i.mp3"))
                    File(state.dir, "$i.txt").writeText(
                        episode.first + "\n" + (truth?.joinToString("\n") { "${it.startMs} ${it.endMs}" } ?: "none"),
                    )
                }
                if (ok) break
                if (attempt < DOWNLOAD_TRIES) Thread.sleep(RETRY_MS)
            }
            downloadSummary.forEach { state.summary("copies", it) }
            downloadSummary.clear()
            state.finished("download $i")
        }
        line("")
        line("######## ALL DOWNLOADS ARE DONE. It is safe to turn off Wi-Fi: the speech tests need no network.")
        downloadsDone()

        step("Advert test 2") {
            line("Raw data for each episode: Reference (ms), Marks (YAMNet, 1 s each), Loud (dB, 1 s each), T lines (Whisper-Tiny: start ms, end ms, text).")
            val left = AdvertTest.SHOWS.indices.filterNot { state.done("speech $it") }.mapNotNull { i -> saved(state, i) }
            adverts.run(downloads.dir(Model.QUALCOMM_TINY), yamnetModel(), left) { e ->
                val i = AdvertTest.SHOWS.indexOf(e.show)
                advertSummary.forEach { state.summary("speech", it) }
                advertSummary.clear()
                state.finished("speech $i")
                e.file.delete()
            }
        }
        line("")
        line("== Summary: second-download test")
        state.summaries("copies").forEach(::line)
        line("")
        line("== Summary: advert test 2")
        state.summaries("speech").forEach(::line)
        line("")
        line("The run ended.")
        runCatching { out?.close() }
        out = null
        state.clear()
        return name
    }

    /** A downloaded episode from the record, or null when its download failed. */
    private fun saved(state: LabState, i: Int): AdvertTest.Saved? {
        val file = File(state.dir, "$i.mp3").takeIf { it.exists() } ?: return null
        val lines = File(state.dir, "$i.txt").takeIf { it.exists() }?.readLines() ?: return null
        val truth = lines.drop(1).takeUnless { it == listOf("none") }?.map { l ->
            l.split(' ').let { Segment(it[0].toLong(), it[1].toLong(), SegmentKind.AD, SegmentSource.COMPARE) }
        }
        return AdvertTest.Saved(AdvertTest.SHOWS[i], lines.first(), file, truth)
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

    /** Deletes what the earlier tests left: the other models, the test clip, old reports and copies of episodes. */
    private fun removeOldFiles() {
        val keep = setOf(downloads.dir(Model.QUALCOMM_TINY).name, "yamnet.tflite")
        val old = File(context.filesDir, "models").listFiles().orEmpty().filter { it.name !in keep } +
            context.filesDir.listFiles().orEmpty().filter { it.name !in setOf("models", "lab-state.txt", "lab-episodes") } +
            context.cacheDir.listFiles().orEmpty()
        if (old.isEmpty()) return
        val bytes = old.sumOf { f -> f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }
        old.forEach { it.deleteRecursively() }
        line("Deleted the files of earlier tests: ${bytes shr 20} MB")
    }

    private fun yamnetModel() = File(context.filesDir, "models/yamnet.tflite").also {
        if (it.length() < YAMNET_BYTES) downloads.download(YAMNET, it.apply { parentFile?.mkdirs() })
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
        const val YAMNET = "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite"
        const val YAMNET_BYTES = 4_126_810L
    }
}
