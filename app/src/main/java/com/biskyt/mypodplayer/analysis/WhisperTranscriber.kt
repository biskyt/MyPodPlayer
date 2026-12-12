package com.biskyt.mypodplayer.analysis

import android.content.Context
import android.system.Os
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.OrtWhisperModel
import com.biskyt.mypodplayer.core.whisper.QnnWhisperModel
import com.biskyt.mypodplayer.core.whisper.Whisper
import com.biskyt.mypodplayer.core.whisper.WhisperModel
import com.biskyt.mypodplayer.core.whisper.WhisperText
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.ui.clock
import java.io.File

/**
 * A speech model's files on the phone, downloaded once on Wi-Fi. Only the download uses the network: the transcripts
 * are made on the phone. Each model has a fixed version of its files, so that a change on the host never breaks the
 * app.
 */
class WhisperFiles(context: Context, val model: SpeechModel) {
    val dir = File(context.filesDir, if (model == SpeechModel.WHISPER_BASE_EN) "whisper" else "whisper-${model.name.lowercase()}")

    /**
     * A file of the model: its name, its address and its size, which a whole download must have. A zip has
     * [unpacked]: the files to take out of it, with their sizes. The zip goes once they are out.
     */
    data class Part(val name: String, val url: String, val bytes: Long, val unpacked: Map<String, Long> = emptyMap())

    val parts: List<Part> = when (model) {
        SpeechModel.WHISPER_BASE_EN -> listOf(
            Part(ENCODER, "$HF_BASE_EN/onnx/encoder_model.onnx", 82_468_078),
            Part(DECODER, "$HF_BASE_EN/onnx/decoder_model_merged_int8.onnx", 53_692_803),
            Part(VOCAB, "$HF_BASE_EN/vocab.json", 999_186),
        )
        // Qualcomm's release v0.55.0, built with QNN 2.42: the app's QNN runtime is 2.42 too. Later releases need 2.50.
        SpeechModel.QUALCOMM_BASE -> listOf(
            Part(
                "qualcomm.zip",
                "https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/whisper_base/releases/v0.55.0/" +
                    "whisper_base-precompiled_qnn_onnx-float-qualcomm_snapdragon_8gen3.zip",
                180_643_085,
                unpacked = mapOf(
                    QNN_ENCODER to 1_556,
                    "encoder_qairt_context.bin" to 49_459_200,
                    QNN_DECODER to 4_483,
                    "decoder_qairt_context.bin" to 151_855_104,
                ),
            ),
            // The multilingual word list of OpenAI's whisper-base, which Qualcomm's model was made from.
            Part(VOCAB, "https://huggingface.co/openai/whisper-base/resolve/e37978b90ca9030d5170a5c07aadb050351a65bb/vocab.json", 835_550),
        )
    }

    val totalBytes get() = parts.sumOf { it.bytes }

    fun file(name: String) = File(dir, name)

    fun file(part: Part) = file(part.name)

    /** True when each file is there, whole. */
    fun ready() = parts.all { isWhole(it) }

    fun isWhole(part: Part) = if (part.unpacked.isEmpty()) {
        file(part).length() == part.bytes
    } else {
        part.unpacked.all { (name, size) -> file(name).length() == size }
    }

    companion object {
        const val ENCODER = "encoder_model.onnx"
        const val DECODER = "decoder_model_merged_int8.onnx"
        const val VOCAB = "vocab.json"
        const val QNN_ENCODER = "encoder.onnx"
        const val QNN_DECODER = "decoder.onnx"

        private const val HF_BASE_EN = "https://huggingface.co/onnx-community/whisper-base.en/resolve/" +
            "51eefc0af78b103839eda9e7e4f4186acc6517fe"
    }
}

/**
 * Makes timed transcripts with a speech model, on the NPU where the phone has one: Whisper base.en
 * ([OrtWhisperModel]) or Qualcomm's Whisper-Base ([QnnWhisperModel]).
 */
class WhisperTranscriber(
    private val context: Context,
    private val files: Map<SpeechModel, WhisperFiles>,
    private val log: (String) -> Unit,
) {
    fun ready(model: SpeechModel) = files.getValue(model).ready()

    /** A transcript, and where its model ran: "NPU", "NPU and CPU" or "CPU". */
    data class Transcribed(val cues: List<Cue>, val engine: String)

    /**
     * Tells Qualcomm's NPU driver where the app's NPU libraries are. The driver loads a part of QNN (the "skel"
     * library, such as libQnnHtpV75Skel.so) on the NPU itself, and finds it only in the folders of ADSP_LIBRARY_PATH.
     * Without the app's own folder there, the NPU does not start, and Whisper runs on the CPU.
     */
    private val npuPathSet: Unit by lazy { npuLibraries() }

    private fun npuLibraries() {
        val folders = listOf(context.applicationInfo.nativeLibraryDir) + SYSTEM_DSP_FOLDERS
        runCatching { Os.setenv("ADSP_LIBRARY_PATH", folders.joinToString(";"), true) }
            .onFailure { log("ADSP_LIBRARY_PATH could not be set: ${it.message}") }
    }

    /**
     * The app's own lines in Android's system log about QNN and the NPU: ONNX Runtime writes the NPU's details there,
     * not in its error. An app can read its own process's lines.
     */
    private fun logNpuLines(log: (String) -> Unit) = npuSystemLog().forEach { log("System log: $it") }

    private fun npuSystemLog(): List<String> = runCatching {
        val logcat = ProcessBuilder("logcat", "-d", "-t", "2000", "-v", "brief", "--pid=${android.os.Process.myPid()}")
            .redirectErrorStream(true)
            .start()
        logcat.inputStream.bufferedReader().use { it.readLines() }
    }.getOrDefault(emptyList())
        .filter { line -> NPU_WORDS.any { line.contains(it, ignoreCase = true) } && "ScanLog" !in line }
        .takeLast(MAX_SYSTEM_LINES)

    /**
     * Opens [speech]'s model. When it does not start on the NPU, the log says why, with the system log's NPU lines.
     * A Qualcomm model that does not start at all fails, with the same lines.
     */
    private fun open(speech: SpeechModel, log: (String) -> Unit): WhisperModel {
        val f = files.getValue(speech)
        npuPathSet
        val opening = System.currentTimeMillis()
        val model = try {
            when (speech) {
                SpeechModel.WHISPER_BASE_EN -> {
                    val cacheDir = File(context.cacheDir, "whisper").apply { mkdirs() }
                    OrtWhisperModel(f.file(WhisperFiles.ENCODER), f.file(WhisperFiles.DECODER), useNpu = true, cacheDir = cacheDir)
                }
                SpeechModel.QUALCOMM_BASE -> QnnWhisperModel(f.file(WhisperFiles.QNN_ENCODER), f.file(WhisperFiles.QNN_DECODER))
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            log("${speech.label} did not start: ${e.message ?: e.javaClass.simpleName}")
            logNpuLines(log)
            throw e
        }
        log("${speech.label} is ready on the ${model.engine} after ${seconds(opening)}")
        (model as? OrtWhisperModel)?.npuError?.let { error ->
            log("The NPU did not start: $error")
            logNpuLines(log)
        }
        return model
    }

    /**
     * The cues of each range of [file] (in ms), made with [speech]'s model. [progress] gets how far the whole job is,
     * from 0 to 1. [log] gets each step's time.
     */
    fun transcribe(
        file: File,
        ranges: List<LongRange>,
        speech: SpeechModel,
        log: (String) -> Unit = this.log,
        progress: (Float) -> Unit,
    ): Transcribed {
        val vocab = files.getValue(speech).file(WhisperFiles.VOCAB).readText()
        return open(speech, log).use { model ->
            val whisper = Whisper(model, WhisperText.parse(vocab, model.tokens))
            val total = ranges.sumOf { it.last - it.first }.coerceAtLeast(1)
            var done = 0L
            val cues = ranges.flatMap { pieces(it) }.flatMap { range ->
                val pcm = ShortList()
                val decoding = System.currentTimeMillis()
                AudioDecoder.decode(file, range.first, range.last, LogMel.RATE, pcm::add)
                log("Audio from ${clock(range.first)} to ${clock(range.last)} decoded in ${seconds(decoding)}")
                val shorts = pcm.toArray()
                val audio = FloatArray(shorts.size) { shorts[it] / 32768f }
                val span = range.last - range.first
                var windowStart = System.currentTimeMillis()
                val cues = whisper.transcribe(audio, range.first) { part ->
                    log("Transcript to ${clock(range.first + (span * part).toLong())} took ${seconds(windowStart)}")
                    windowStart = System.currentTimeMillis()
                    progress((done + span * part) / total)
                }
                done += span
                cues
            }
            Transcribed(cues, model.engine)
        }
    }
}

/**
 * [range] in pieces of at most [PIECE_MS]. A whole episode does not fit in memory as 16 kHz audio (2 hours are about
 * 460 MB as floats), so each piece is decoded and transcribed alone.
 */
internal fun pieces(range: LongRange): List<LongRange> =
    (range.first until range.last step PIECE_MS).map { start -> start..minOf(start + PIECE_MS, range.last) }

/** 10 minutes: about 30 MB of audio as floats. */
private const val PIECE_MS = 10 * 60_000L

/** The phone's own folders for NPU libraries, after the app's folder. */
private val SYSTEM_DSP_FOLDERS = listOf("/odm/lib/rfsa/adsp", "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/system/lib/rfsa/adsp", "/dsp")

/** Words in the system log's lines about the NPU. */
private val NPU_WORDS = listOf("qnn", "htp", "fastrpc", "adsprpc", "onnxruntime", "dsp")

/** The most system log lines that a failed NPU start adds to the scan log. */
private const val MAX_SYSTEM_LINES = 60
