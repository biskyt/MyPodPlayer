package com.biskyt.mypodplayer.lab

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import java.io.File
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

    /** Runs both tests, and gives the name of the report in the Download folder. */
    fun run(): String {
        val started = LocalDateTime.now()
        val saved = open("speech-lab-${started.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}.txt")
        LabService.report = saved
        line("Speech lab, $started")
        line("The report: $saved, written as the run goes.")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        removeOldFiles()
        val downloadSummary = mutableListOf<String>()
        val advertSummary = mutableListOf<String>()
        val adverts = AdvertTest(context, downloads, measure, ::line, advertSummary) { prepareNpu() }
        step("Second-download test") { DownloadTest(context, http, adverts, ::line, downloadSummary).run() }
        step("Advert test 2") {
            line("Raw data for each episode: Reference (ms), Marks (YAMNet, 1 s each), Loud (dB, 1 s each), T lines (Whisper-Tiny: start ms, end ms, text).")
            if (!downloads.ready(Model.QUALCOMM_TINY)) downloads.fetch(Model.QUALCOMM_TINY)
            adverts.run(downloads.dir(Model.QUALCOMM_TINY), yamnetModel())
        }
        line("")
        line("== Summary: second-download test")
        downloadSummary.forEach(::line)
        line("")
        line("== Summary: advert test 2")
        advertSummary.forEach(::line)
        line("")
        line("The run ended.")
        runCatching { out?.close() }
        out = null
        return saved
    }

    private fun step(name: String, block: () -> Unit) {
        line("")
        line("######## $name")
        try {
            block()
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("$name stopped: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Makes the report in Download/Speech lab (Android 10 and later), else in the app's own folder on the storage. */
    private fun open(name: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("No Download folder")
            out = context.contentResolver.openOutputStream(uri, "wa")
            return "Download/$FOLDER/$name"
        }
        val file = File(context.getExternalFilesDir(null), name)
        out = file.outputStream()
        return file.path
    }

    /** Deletes what the earlier tests left: the other models, the test clip, old reports and copies of episodes. */
    private fun removeOldFiles() {
        val keep = setOf(downloads.dir(Model.QUALCOMM_TINY).name, "yamnet.tflite")
        val old = File(context.filesDir, "models").listFiles().orEmpty().filter { it.name !in keep } +
            context.filesDir.listFiles().orEmpty().filter { it.name != "models" } +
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
        const val YAMNET = "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite"
        const val YAMNET_BYTES = 4_126_810L
    }
}
