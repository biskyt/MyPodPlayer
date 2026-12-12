package com.biskyt.mypodplayer.work

import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.BuildConfig
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.analysis.NpuSetup
import com.biskyt.mypodplayer.data.Http
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.data.get
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The speech test (Settings › Test speech models; the owner, 2026-12-12: "I only want to press go, then get a file").
 * It downloads each speech model that is not on the phone, and the first minute of one fixed episode. It runs each
 * model on that minute, and writes where it ran, its times, its words and any error to [reportFile]. The app then
 * offers to share the file. The audio comes from the show's public feed when the test runs: it is not in the app.
 */
class SpeechTestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as PodApp).container
        val report = StringBuilder()
        fun line(text: String) {
            report.append(text).append('\n')
            c.scanLog.add("Speech test: $text")
        }
        Foreground.show(this, Foreground.TEST_NOTE, "Speech test")
        line("MyPodPlayer ${BuildConfig.VERSION_NAME} speech test, ${LocalDateTime.now()}")
        line("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, chip ${chip()}")
        val summary = mutableListOf<String>()
        try {
            val ready = SpeechModel.entries.filter { model ->
                val files = c.speechFiles.getValue(model)
                if (files.ready()) return@filter true
                line("Downloading ${model.label}…")
                try {
                    downloadModel(c.http, files) { share ->
                        setProgress(workDataOf(PART to "Download: ${model.label}", Jobs.PROGRESS to share))
                        Foreground.show(this@SpeechTestWorker, Foreground.TEST_NOTE, "Speech test: download ${model.label}", share)
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    line("The download of ${model.label} failed: ${e.javaClass.simpleName}: ${e.message}")
                    summary += "${model.label}: not downloaded"
                    false
                }
            }
            val clip = clip(c.http)
            line("Audio: the first ${CLIP_MS / 1000} s of \"$TITLE\" (${clip.length() / 1024} KB)")
            if (SpeechModel.QUALCOMM_TINY in ready) summary += npuCheck(c, ::line)
            for (model in ready) {
                line("")
                line("== ${model.label}")
                setProgress(workDataOf(PART to model.label))
                Foreground.show(this, Foreground.TEST_NOTE, "Speech test: ${model.label}")
                summary += testModel(c, clip, model, ::line).let { "${model.label}: $it" }
            }
            line("")
            line("== Summary (estimates for a 1-hour episode: the whole of it, and the first and last 10 minutes only)")
            summary.forEach(::line)
            line("")
            line("End of the test")
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("The test stopped: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            withContext(Dispatchers.IO) { reportFile(applicationContext).apply { parentFile?.mkdirs() }.writeText(report.toString()) }
        }
        return Result.success()
    }

    /**
     * The NPU check: each way to set QNN up opens Qualcomm's Whisper-Tiny. The models then use the first way that opened
     * the NPU, else the first way. Gives the summary line.
     */
    private suspend fun npuCheck(c: AppContainer, line: (String) -> Unit): String {
        line("")
        line("== NPU check")
        setProgress(workDataOf(PART to "NPU check"))
        val works = NpuSetup.entries.filter { setup ->
            c.whisper.opensNpu(setup, line).also { line("${setup.label}: ${if (it) "opens the NPU" else "does not open the NPU"}") }
        }
        c.whisper.npuSetup = works.firstOrNull() ?: NpuSetup.ONNX_RUNTIME_PATH
        return "NPU check: " + if (works.isEmpty()) "no way opened the NPU" else works.joinToString { it.label } + " opened it"
    }

    /** Runs [model] on [clip], and gives its summary line: where it ran and how fast, or why it failed. */
    private suspend fun testModel(c: AppContainer, clip: File, model: SpeechModel, line: (String) -> Unit): String {
        val start = System.currentTimeMillis()
        return try {
            val done = c.transcriptGate.withLock {
                withContext(Dispatchers.Default) { c.whisper.transcribe(clip, listOf(0L..CLIP_MS), model, log = line) { } }
            }
            val seconds = (System.currentTimeMillis() - start) / 1000.0
            val perMinute = seconds * MINUTE_MS / CLIP_MS
            line(
                "Engine: ${done.engine}. Total: %.1f s for %d s of audio (%.1fx real time)".format(
                    seconds,
                    CLIP_MS / 1000,
                    CLIP_MS / 1000.0 / seconds
                )
            )
            line("Words: ${done.cues.joinToString(" ") { it.text }.take(MAX_WORDS)}")
            "%s, %.1f s a minute: whole hour %s, first and last 10 min %s".format(
                done.engine,
                perMinute,
                minutes(perMinute * HOUR_MINUTES),
                minutes(perMinute * SEARCHED_MINUTES),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            line("Failed: ${e.javaClass.simpleName}: ${e.message}")
            "failed (${e.message?.take(MAX_REASON) ?: e.javaClass.simpleName})"
        }
    }

    private fun minutes(seconds: Double) = if (seconds < MINUTE_S) "%.0f s".format(seconds) else "%.1f min".format(seconds / MINUTE_S)

    private fun chip(): String = if (Build.VERSION.SDK_INT >=
        Build.VERSION_CODES.S
    ) {
        "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"
    } else {
        Build.HARDWARE
    }

    /** The first part of the test episode, about [CLIP_BYTES], kept in the cache for the next test. */
    private suspend fun clip(http: okhttp3.OkHttpClient): File = withContext(Dispatchers.IO) {
        val file = File(applicationContext.cacheDir, "speech-test.mp3")
        if (file.length() < CLIP_BYTES) {
            // The request with OkHttp's own user agent: this host then gives the episode with no advert breaks.
            http.get(AUDIO, agent = Http.libraryAgent, range = "bytes=0-${CLIP_BYTES - 1}").use { r ->
                file.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
            }
        }
        file
    }

    companion object {
        /** The part of the test that runs now, for Settings. */
        const val PART = "part"

        /** One fixed episode, so that tests compare across builds and models: The Gadget Show Podcast, from its public feed. */
        private const val TITLE = "The Next Xbox Could Change Gaming Forever"
        private const val AUDIO =
            "https://sphinx.acast.com/p/open/s/65f88431cb784e0016bfade9/e/69b2f5ec6250eadca2d708c8/media.mp3"

        /** About 80 s at 192 kb/s: more than the minute that the test reads. */
        private const val CLIP_BYTES = 2L shl 20
        private const val CLIP_MS = 60_000L
        private const val MAX_WORDS = 600
        private const val MAX_REASON = 120
        private const val MINUTE_MS = 60_000.0
        private const val MINUTE_S = 60.0
        private const val HOUR_MINUTES = 60
        private const val SEARCHED_MINUTES = 20

        fun reportFile(context: Context) = File(context.filesDir, "reports/speech-test.txt")
    }
}
