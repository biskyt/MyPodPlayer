package com.biskyt.mypodplayer.core.whisper

import com.biskyt.mypodplayer.core.ads.Cue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The model under [Whisper]: the app runs it with ONNX Runtime, on the NPU where it can. Tests give a fake one. */
interface WhisperModel {
    /** Encodes 30 s of features ([LogMel.of]), and starts a decoding of them. */
    fun start(features: FloatArray): Decoding

    interface Decoding : AutoCloseable {
        /** Gives the decoder the next token, and gets the scores (logits) of every token to come after it. */
        fun next(token: Int): FloatArray
    }
}

/** The token numbers of Whisper's English-only models (base.en and its kin). */
object Tokens {
    const val END = 50256
    const val START = 50257
    const val NO_TIMESTAMPS = 50362
    const val FIRST_TIME = 50363
    const val SECONDS_PER_TIME = 0.02
    const val VOCABULARY = 51864

    /** Tokens that the model must never give (from its generation_config.json). */
    val SUPPRESS = intArrayOf(
        1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63, 90, 91, 92, 93, 357, 366, 438, 532, 685,
        705, 796, 930, 1058, 1220, 1267, 1279, 1303, 1343, 1377, 1391, 1635, 1782, 1875, 2162, 2361, 2488, 3467, 4008,
        4211, 4600, 4808, 5299, 5855, 6329, 7203, 9609, 9959, 10563, 10786, 11420, 11709, 11907, 13163, 13697, 13700,
        14808, 15306, 16410, 16791, 17992, 19203, 19510, 20724, 22305, 22935, 27007, 30109, 30420, 33409, 34949, 40283,
        40493, 40549, 47282, 49146, 50257, 50357, 50358, 50359, 50360, 50361,
    )

    fun isTime(token: Int) = token >= FIRST_TIME

    fun seconds(token: Int) = (token - FIRST_TIME) * SECONDS_PER_TIME
}

/**
 * Whisper's rules for the time marks, as in OpenAI's decoder: the text comes in segments, each with a time mark
 * before and after it. Marks come in pairs, never go back, and the first is at most 1 s in.
 */
object TimestampRules {
    private const val MAX_FIRST_TIME = 50 // 1.0 s

    /** Changes [logits] in place, so that the most likely token keeps to the rules after [tokens] (the text so far). */
    fun apply(logits: FloatArray, tokens: List<Int>) {
        for (t in Tokens.SUPPRESS) if (t < logits.size) logits[t] = Float.NEGATIVE_INFINITY
        logits[Tokens.NO_TIMESTAMPS] = Float.NEGATIVE_INFINITY
        if (tokens.isEmpty()) {
            // The first token is a time mark, near the start.
            for (i in 0 until Tokens.FIRST_TIME) logits[i] = Float.NEGATIVE_INFINITY
            for (i in Tokens.FIRST_TIME + MAX_FIRST_TIME + 1 until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            return
        }
        val last = tokens.last()
        val beforeLast = tokens.getOrNull(tokens.size - 2)
        if (Tokens.isTime(last)) {
            if (beforeLast == null || Tokens.isTime(beforeLast)) {
                // A segment ended: text comes next (or the end).
                for (i in Tokens.FIRST_TIME until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            } else {
                // A segment's text ended with its time: another time mark (the next segment's start) comes next.
                for (i in 0 until Tokens.END) logits[i] = Float.NEGATIVE_INFINITY
            }
        }
        // Time never goes back.
        val lastTime = tokens.lastOrNull { Tokens.isTime(it) }
        if (lastTime != null) for (i in Tokens.FIRST_TIME until lastTime) logits[i] = Float.NEGATIVE_INFINITY
        // When a time mark is more likely, all together, than any one text token, a time mark comes.
        if (timesWin(logits)) for (i in 0 until Tokens.FIRST_TIME) logits[i] = Float.NEGATIVE_INFINITY
    }

    private fun timesWin(logits: FloatArray): Boolean {
        val top = logits.max()
        if (top == Float.NEGATIVE_INFINITY) return false
        // Only the time marks need exp(): the best text token is the largest logit before them.
        var textTop = Float.NEGATIVE_INFINITY
        for (i in 0 until Tokens.FIRST_TIME) if (logits[i] > textTop) textTop = logits[i]
        var timeSum = 0.0
        for (i in Tokens.FIRST_TIME until logits.size) timeSum += kotlin.math.exp((logits[i] - top).toDouble())
        return timeSum > kotlin.math.exp((textTop - top).toDouble())
    }
}

/** Turns token numbers into text, with Whisper's byte-level word list (vocab.json). */
class WhisperText(vocab: Map<String, Int>) {
    private val pieces: Array<String?> = arrayOfNulls<String>(Tokens.VOCABULARY).also { a ->
        for ((piece, id) in vocab) if (id in a.indices) a[id] = piece
    }

    /** GPT-2's map of shown characters back to bytes. */
    private val bytes: Map<Char, Int> = run {
        val shown = (('!'.code..'~'.code) + ('¡'.code..'¬'.code) + ('®'.code..'ÿ'.code)).toMutableList()
        val chars = shown.toMutableList()
        var extra = 0
        for (b in 0..255) {
            if (b !in shown) {
                shown += b
                chars += 256 + extra++
            }
        }
        shown.indices.associate { chars[it].toChar() to shown[it] }
    }

    fun text(tokens: List<Int>): String {
        val out = java.io.ByteArrayOutputStream()
        for (t in tokens) {
            if (t >= Tokens.END) continue
            pieces.getOrNull(t)?.forEach { c -> bytes[c]?.let(out::write) }
        }
        return out.toString(Charsets.UTF_8.name()).trim()
    }

    companion object {
        fun parse(vocabJson: String): WhisperText = WhisperText(
            Json.parseToJsonElement(vocabJson).jsonObject.mapValues { it.value.jsonPrimitive.int },
        )
    }
}

/**
 * Makes timed text from audio with Whisper, 30 s at a time. Each window starts where the last whole segment of the
 * one before ended, so that no word is cut in two.
 */
class Whisper(private val model: WhisperModel, private val text: WhisperText) {
    /**
     * The cues of [pcm] (mono, 16 kHz, -1 to 1), which starts at [startMs] in the episode. [progress] gets how much of
     * the audio is done, from 0 to 1.
     */
    fun transcribe(pcm: FloatArray, startMs: Long, progress: (Float) -> Unit = {}): List<Cue> {
        val cues = mutableListOf<Cue>()
        var offset = 0
        while (offset < pcm.size - MIN_SAMPLES) {
            val window = pcm.copyOfRange(offset, minOf(pcm.size, offset + LogMel.SAMPLES))
            val tokens = decode(window)
            val segments = segments(tokens)
            for (s in segments) {
                if (s.text.isNotBlank()) {
                    cues +=
                        Cue(
                            startMs + (offset + s.startSamples) * 1000L / LogMel.RATE,
                            startMs + (offset + s.endSamples) * 1000L / LogMel.RATE,
                            s.text
                        )
                }
            }
            // Go on from the last whole segment, or from the window's end when there is none (or the text ran to it).
            val lastEnd = segments.lastOrNull()?.endSamples ?: 0
            offset += if (lastEnd > LogMel.SAMPLES / 2 && window.size == LogMel.SAMPLES) lastEnd else window.size
            progress((offset.toFloat() / pcm.size).coerceAtMost(1f))
        }
        return cues
    }

    private fun decode(window: FloatArray): List<Int> {
        val out = mutableListOf<Int>()
        model.start(LogMel.of(window)).use { decoding ->
            var logits = decoding.next(Tokens.START)
            while (out.size < MAX_TOKENS) {
                TimestampRules.apply(logits, out)
                val next = argmax(logits)
                if (next == Tokens.END) break
                out += next
                logits = decoding.next(next)
            }
        }
        return out
    }

    private class Segment(val startSamples: Int, val endSamples: Int, val text: String)

    /** The segments between pairs of time marks. Text after the last mark (cut off by the window) is left for the next window. */
    private fun segments(tokens: List<Int>): List<Segment> {
        val out = mutableListOf<Segment>()
        var start: Int? = null
        val words = mutableListOf<Int>()
        for (t in tokens) {
            if (!Tokens.isTime(t)) {
                words += t
                continue
            }
            val at = (Tokens.seconds(t) * LogMel.RATE).toInt()
            val s = start
            if (s != null && words.isNotEmpty()) {
                out += Segment(s, at, text.text(words))
                words.clear()
                start = null
            } else {
                start = at
            }
        }
        return out
    }

    private fun argmax(a: FloatArray): Int {
        var best = 0
        for (i in 1 until a.size) if (a[i] > a[best]) best = i
        return best
    }

    private companion object {
        /** The most tokens in one 30 s window (Whisper's own limit). */
        const val MAX_TOKENS = 224

        /** Less audio than this at the end is not worth a window. */
        const val MIN_SAMPLES = LogMel.RATE / 2
    }
}
