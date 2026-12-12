package com.biskyt.mypodplayer.core.whisper

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.biskyt.mypodplayer.core.ads.Cue
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.sqrt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A CTC speech model (Wav2Vec2 base 960h): it hears 16 kHz audio and gives a letter, a word break or nothing for each
 * 20 ms, all in one pass, with no word-by-word decoder. On the CPU. Its words are poorer than Whisper's on talk, as it
 * has no language model: the speech test compares the two.
 */
class CtcModel(modelFile: File, vocabJson: String, threads: Int = 4) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(modelFile.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) })

    /** Each output number's letter: "|" breaks words, and number 0 is "nothing" (the CTC blank). */
    private val letters: Map<Int, String> =
        Json.parseToJsonElement(vocabJson).jsonObject.entries.associate { (letter, id) -> id.jsonPrimitive.int to letter }

    /** The cues of [pcm] (mono, 16 kHz, -1 to 1), which starts at [startMs]: [WINDOW] at a time, a line of words each. */
    fun transcribe(pcm: FloatArray, startMs: Long, progress: (Float) -> Unit = {}): List<Cue> {
        val cues = mutableListOf<Cue>()
        var offset = 0
        // Less than half a second at the end is not worth a window (a few samples failed in the model's first layers).
        while (offset < pcm.size - MIN_WINDOW) {
            val window = pcm.copyOfRange(offset, minOf(pcm.size, offset + WINDOW))
            cues += lines(words(window), startMs + offset * 1000L / LogMel.RATE)
            offset += WINDOW
            progress((offset.toFloat() / pcm.size).coerceAtMost(1f))
        }
        return cues
    }

    private class Word(val text: String, val startMs: Long, val endMs: Long)

    /** The words of one window: the best letter of each 20 ms, with repeats and blanks taken out. */
    private fun words(window: FloatArray): List<Word> {
        val input = normalised(window)
        val logits = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, input.size.toLong())).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { (it.get(0) as OnnxTensor).floatBuffer }
        }
        val size = letters.size
        val frames = logits.limit() / size
        val words = mutableListOf<Word>()
        val word = StringBuilder()
        var wordStart = -1
        var previous = -1
        for (f in 0 until frames) {
            var best = 0
            for (i in 1 until size) if (logits.get(f * size + i) > logits.get(f * size + best)) best = i
            if (best != previous && best != BLANK) {
                val letter = letters[best].orEmpty()
                if (letter == BREAK) {
                    if (word.isNotEmpty()) words += Word(word.toString().lowercase(), wordStart * FRAME_MS, f * FRAME_MS)
                    word.clear()
                } else if (letter.length == 1) {
                    if (word.isEmpty()) wordStart = f
                    word.append(letter)
                }
            }
            previous = best
        }
        if (word.isNotEmpty()) words += Word(word.toString().lowercase(), wordStart * FRAME_MS, frames * FRAME_MS)
        return words
    }

    /** Words grouped into lines of up to [LINE_WORDS], each a cue, timed from [startMs]. */
    private fun lines(words: List<Word>, startMs: Long): List<Cue> = words.chunked(LINE_WORDS).map { line ->
        Cue(startMs + line.first().startMs, startMs + line.last().endMs, line.joinToString(" ") { it.text })
    }

    /** Zero mean and unit variance, as the model's feature extractor does ("do_normalize"). */
    private fun normalised(x: FloatArray): FloatArray {
        val mean = x.average()
        val variance = x.sumOf { (it - mean) * (it - mean) } / x.size.coerceAtLeast(1)
        val scale = 1.0 / sqrt(variance + VARIANCE_FLOOR)
        return FloatArray(x.size) { ((x[it] - mean) * scale).toFloat() }
    }

    override fun close() = session.close()

    private companion object {
        /** 30 s windows, as Whisper's. */
        const val WINDOW = 30 * LogMel.RATE

        /** Half a second: a shorter piece at the end is not worth a window. */
        const val MIN_WINDOW = LogMel.RATE / 2

        /** The model gives one output for each 320 samples: 20 ms. */
        const val FRAME_MS = 20L
        const val BLANK = 0
        const val BREAK = "|"
        const val LINE_WORDS = 12
        const val VARIANCE_FLOOR = 1e-7
    }
}
