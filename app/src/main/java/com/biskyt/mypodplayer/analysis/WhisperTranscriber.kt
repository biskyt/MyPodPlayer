package com.biskyt.mypodplayer.analysis

import android.content.Context
import android.system.Os
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.whisper.CtcModel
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
        SpeechModel.WHISPER_TINY_EN -> listOf(
            Part(ENCODER, "$HF_TINY_EN/onnx/encoder_model.onnx", 32_904_992),
            Part(DECODER, "$HF_TINY_EN/onnx/decoder_model_merged_int8.onnx", 30_718_858),
            Part(VOCAB, "$HF_TINY_EN/vocab.json", 999_186),
        )
        // Qualcomm's release v0.55.0, built with QNN 2.42: the app's QNN runtime is 2.42 too. Later releases need 2.50.
        SpeechModel.QUALCOMM_BASE -> qualcomm("whisper_base", 180_643_085, qnnFiles(1_556, 49_459_200, 4_483, 151_855_104))
        SpeechModel.QUALCOMM_TINY -> qualcomm("whisper_tiny", 105_721_734, qnnFiles(1_136, 19_869_696, 3_163, 97_161_216))
        SpeechModel.WAV2VEC2 -> listOf(
            Part(CTC_MODEL, "$HF_WAV2VEC2/onnx/model_int8.onnx", 95_212_776),
            Part(VOCAB, "$HF_WAV2VEC2/vocab.json", 358),
        )
    }

    /** The four files in one of Qualcomm's zips, with their sizes. */
    private fun qnnFiles(encoderOnnx: Long, encoderBin: Long, decoderOnnx: Long, decoderBin: Long) = mapOf(
        QNN_ENCODER to encoderOnnx,
        "encoder_qairt_context.bin" to encoderBin,
        QNN_DECODER to decoderOnnx,
        "decoder_qairt_context.bin" to decoderBin,
    )

    /** One of Qualcomm's zips for the Snapdragon 8 Gen 3, and the multilingual word list of OpenAI's Whisper. */
    private fun qualcomm(name: String, zip: Long, unpacked: Map<String, Long>) = listOf(
        Part(
            "qualcomm.zip",
            "https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/$name/releases/v0.55.0/" +
                "$name-precompiled_qnn_onnx-float-qualcomm_snapdragon_8gen3.zip",
            zip,
            unpacked = unpacked,
        ),
        // The multilingual word list of OpenAI's Whisper (the same for tiny and base).
        Part(VOCAB, "https://huggingface.co/openai/whisper-base/resolve/e37978b90ca9030d5170a5c07aadb050351a65bb/vocab.json", 835_550),
    )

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
        const val CTC_MODEL = "model_int8.onnx"

        private const val HF_BASE_EN = "https://huggingface.co/onnx-community/whisper-base.en/resolve/" +
            "51eefc0af78b103839eda9e7e4f4186acc6517fe"
        private const val HF_TINY_EN = "https://huggingface.co/onnx-community/whisper-tiny.en/resolve/" +
            "794207fec2761281fe63a23a94b7e9f53a4efbc1"
        private const val HF_WAV2VEC2 = "https://huggingface.co/onnx-community/wav2vec2-base-960h-ONNX/resolve/" +
            "729c1a6730fb549c20a1c73a3d3f96f11020225e"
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

    /** How the app sets QNN up. The speech test tries each way; scans use the one that opened the NPU until the app stops. */
    @Volatile var npuSetup: NpuSetup = NpuSetup.ONNX_RUNTIME_PATH

    /**
     * Sets [setup] up for the next QNN session, and gives its QNN options. ADSP_LIBRARY_PATH says where the NPU's
     * driver finds QNN's "skel" library, which runs on the NPU itself. With none, ONNX Runtime sets its own; it warned
     * that the app's own setting "may cause the HTP backend to fail" (speech test, 2026-12-12).
     */
    private fun prepare(setup: NpuSetup): Map<String, String> {
        val libraries = context.applicationInfo.nativeLibraryDir
        runCatching {
            if (setup == NpuSetup.APP_PATH) {
                Os.setenv("ADSP_LIBRARY_PATH", (listOf(libraries) + SYSTEM_DSP_FOLDERS).joinToString(";"), true)
            } else {
                Os.unsetenv("ADSP_LIBRARY_PATH")
            }
        }.onFailure { log("ADSP_LIBRARY_PATH could not be changed: ${it.message}") }
        return if (setup == NpuSetup.FULL_PATH) mapOf("backend_path" to "$libraries/libQnnHtp.so") else emptyMap()
    }

    /**
     * True when Qualcomm's Whisper-Tiny opens on the NPU with [setup]: the speech test's NPU check. Its files must be on
     * the phone. When it does not open, [log] gets why, with the system log's QNN lines.
     */
    fun opensNpu(setup: NpuSetup, log: (String) -> Unit): Boolean {
        val f = files.getValue(SpeechModel.QUALCOMM_TINY)
        return try {
            QnnWhisperModel(f.file(WhisperFiles.QNN_ENCODER), f.file(WhisperFiles.QNN_DECODER), prepare(setup)).close()
            true
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            log("${setup.label}: ${e.message ?: e.javaClass.simpleName}")
            logNpuLines(log)
            false
        }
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
        // QNN's lines, and every warning or error: ONNX Runtime's other lines (memory, graph steps) say nothing of the NPU.
        .filter { line ->
            "ScanLog" !in line && (NPU_WORDS.any { line.contains(it, ignoreCase = true) } || ERROR_LINE.containsMatchIn(line))
        }
        .takeLast(MAX_SYSTEM_LINES)

    /** An open speech model: where it runs, and how it makes the cues of some audio. */
    private class Opened(val engine: String, val model: AutoCloseable, val cues: (FloatArray, Long, (Float) -> Unit) -> List<Cue>)

    /**
     * Opens [speech]'s model, with [npuSetup] for the NPU. When a model does not start on the NPU, the log says why,
     * with the system log's NPU lines. A Qualcomm model that does not start at all fails, with the same lines.
     */
    private fun open(speech: SpeechModel, log: (String) -> Unit): Opened {
        val f = files.getValue(speech)
        val qnn = if (speech.onNpu) prepare(npuSetup) else emptyMap()
        val opening = System.currentTimeMillis()
        val vocab = f.file(WhisperFiles.VOCAB).readText()
        val opened = try {
            when (speech) {
                SpeechModel.WHISPER_BASE_EN, SpeechModel.WHISPER_TINY_EN -> {
                    val cacheDir = File(context.cacheDir, "whisper").apply { mkdirs() }
                    whisper(
                        OrtWhisperModel(f.file(WhisperFiles.ENCODER), f.file(WhisperFiles.DECODER), true, cacheDir, qnnOptions = qnn),
                        vocab
                    )
                }
                SpeechModel.QUALCOMM_BASE, SpeechModel.QUALCOMM_TINY ->
                    whisper(QnnWhisperModel(f.file(WhisperFiles.QNN_ENCODER), f.file(WhisperFiles.QNN_DECODER), qnn), vocab)
                SpeechModel.WAV2VEC2 -> CtcModel(f.file(WhisperFiles.CTC_MODEL), vocab).let { m -> Opened("CPU", m, m::transcribe) }
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            log("${speech.label} did not start: ${e.message ?: e.javaClass.simpleName}")
            logNpuLines(log)
            throw e
        }
        log(
            "${speech.label} is ready on the ${opened.engine} after ${seconds(opening)}" +
                if (qnn.isEmpty()) "" else " (QNN: $qnn)"
        )
        ((opened.model as? OrtWhisperModel)?.npuError)?.let { error ->
            log("The NPU did not start: $error")
            logNpuLines(log)
        }
        return opened
    }

    private fun whisper(model: WhisperModel, vocab: String): Opened {
        val whisper = Whisper(model, WhisperText.parse(vocab, model.tokens))
        return Opened(model.engine, model, whisper::transcribe)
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
        val opened = open(speech, log)
        return opened.model.use {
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
                val cues = opened.cues(audio, range.first) { part ->
                    log("Transcript to ${clock(range.first + (span * part).toLong())} took ${seconds(windowStart)}")
                    windowStart = System.currentTimeMillis()
                    progress((done + span * part) / total)
                }
                done += span
                cues
            }
            Transcribed(cues, opened.engine)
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
private val NPU_WORDS = listOf("qnn", "htp", "fastrpc", "adsprpc", "dsp", "cdsp", "rpcmem")

/** A system log line at the warning or error level ("W/" or "E/" in the brief format). */
private val ERROR_LINE = Regex("^[WE]/")

/** The most system log lines that a failed NPU start adds to the scan log. */
private const val MAX_SYSTEM_LINES = 60

/** The ways to set QNN up that the speech test tries, in this order. */
enum class NpuSetup(val label: String) {
    ONNX_RUNTIME_PATH("A: ONNX Runtime's own library path"),
    FULL_PATH("B: QNN's library by its full path"),
    APP_PATH("C: the app's own ADSP_LIBRARY_PATH"),
}
