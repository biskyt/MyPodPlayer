package com.biskyt.mypodplayer.analysis

import android.content.Context
import android.system.Os
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.OrtWhisperModel
import com.biskyt.mypodplayer.core.whisper.Whisper
import com.biskyt.mypodplayer.core.whisper.WhisperText
import com.biskyt.mypodplayer.ui.clock
import java.io.File

/**
 * Whisper's files on the phone: the model (base.en, from Hugging Face's ONNX copy), downloaded once on Wi-Fi. Only
 * the download uses the network: the transcripts are made on the phone.
 */
class WhisperFiles(context: Context) {
    val dir = File(context.filesDir, "whisper")

    /** A file of the model: its name, its address and its size, which a whole download must have. */
    data class Part(val name: String, val url: String, val bytes: Long)

    val encoder = Part("encoder_model.onnx", "$BASE/onnx/encoder_model.onnx", 82_468_078)
    val decoder = Part("decoder_model_merged_int8.onnx", "$BASE/onnx/decoder_model_merged_int8.onnx", 53_692_803)
    val vocab = Part("vocab.json", "$BASE/vocab.json", 999_186)
    val parts = listOf(encoder, decoder, vocab)

    val totalBytes get() = parts.sumOf { it.bytes }

    fun file(part: Part) = File(dir, part.name)

    /** True when each file is there, whole. */
    fun ready() = parts.all { isWhole(it) }

    fun isWhole(part: Part) = file(part).length() == part.bytes

    private companion object {
        /** One fixed version of the files, so that a change on Hugging Face never breaks the app. */
        const val BASE = "https://huggingface.co/onnx-community/whisper-base.en/resolve/" +
            "51eefc0af78b103839eda9e7e4f4186acc6517fe"
    }
}

/** Makes timed transcripts with Whisper, on the NPU where the phone has one (see [OrtWhisperModel]). */
class WhisperTranscriber(private val context: Context, private val files: WhisperFiles, private val log: (String) -> Unit) {
    /** "NPU" or "CPU": where the encoder ran last. */
    var engine: String? = null
        private set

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

    /** The cues of each range of [file] (in ms). [progress] gets how far the whole job is, from 0 to 1. */
    fun transcribe(file: File, ranges: List<LongRange>, progress: (Float) -> Unit): List<Cue> {
        val text = WhisperText.parse(files.file(files.vocab).readText())
        val cacheDir = File(context.cacheDir, "whisper").apply { mkdirs() }
        npuPathSet
        val opening = System.currentTimeMillis()
        return OrtWhisperModel(files.file(files.encoder), files.file(files.decoder), useNpu = true, cacheDir = cacheDir).use { model ->
            engine = model.engine
            log("Whisper is ready on the ${model.engine} after ${seconds(opening)}")
            model.npuError?.let { log("The NPU did not start: $it") }
            val whisper = Whisper(model, text)
            val total = ranges.sumOf { it.last - it.first }.coerceAtLeast(1)
            var done = 0L
            ranges.flatMap { pieces(it) }.flatMap { range ->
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
