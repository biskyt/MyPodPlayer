package com.biskyt.mypodplayer.core.whisper

import com.biskyt.mypodplayer.core.ads.Cue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The model under [Whisper]: the app runs it with ONNX Runtime, on the NPU where it can. Tests give a fake one. */
interface WhisperModel : AutoCloseable {
    /** Where the model runs: "NPU", "NPU and CPU" or "CPU". */
    val engine: String get() = "CPU"

    /** The model's token numbers. */
    val tokens: Tokens get() = Tokens.ENGLISH

    /** The most decoder steps in one window, its prompt included. */
    val maxSteps: Int get() = Int.MAX_VALUE

    /** Encodes 30 s of features ([LogMel.of]), and starts a decoding of them. */
    fun start(features: FloatArray): Decoding

    override fun close() {}

    interface Decoding : AutoCloseable {
        /** Gives the decoder the next token, and gets the scores (logits) of every token to come after it. */
        fun next(token: Int): FloatArray
    }
}

/**
 * A Whisper model's token numbers. English-only models (base.en) and multilingual ones (base) number their special
 * tokens differently. [prompt] starts each window: for a multilingual model it also says English and "transcribe".
 */
class Tokens(
    val end: Int,
    val prompt: List<Int>,
    val noTimestamps: Int,
    val firstTime: Int,
    val vocabulary: Int,
    /** Tokens that the model must never give (from its generation_config.json). */
    val suppress: IntArray,
) {
    fun isTime(token: Int) = token >= firstTime

    fun seconds(token: Int) = (token - firstTime) * SECONDS_PER_TIME

    companion object {
        const val SECONDS_PER_TIME = 0.02

        /** whisper-base.en and the other English-only models. */
        val ENGLISH = Tokens(
            end = 50256,
            prompt = listOf(50257),
            noTimestamps = 50362,
            firstTime = 50363,
            vocabulary = 51864,
            suppress = intArrayOf(
                1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63, 90, 91, 92, 93, 357, 366, 438, 532,
                685, 705, 796, 930, 1058, 1220, 1267, 1279, 1303, 1343, 1377, 1391, 1635, 1782, 1875, 2162, 2361, 2488,
                3467, 4008, 4211, 4600, 4808, 5299, 5855, 6329, 7203, 9609, 9959, 10563, 10786, 11420, 11709, 11907,
                13163, 13697, 13700, 14808, 15306, 16410, 16791, 17992, 19203, 19510, 20724, 22305, 22935, 27007, 30109,
                30420, 33409, 34949, 40283, 40493, 40549, 47282, 49146, 50257, 50357, 50358, 50359, 50360, 50361,
            ),
        )

        /** whisper-base and the other multilingual models: start, English, transcribe. */
        val MULTILINGUAL = Tokens(
            end = 50257,
            prompt = listOf(50258, 50259, 50359),
            noTimestamps = 50363,
            firstTime = 50364,
            vocabulary = 51865,
            suppress = intArrayOf(
                1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63, 90, 91, 92, 93, 359, 503, 522, 542,
                873, 893, 902, 918, 922, 931, 1350, 1853, 1982, 2460, 2627, 3246, 3253, 3268, 3536, 3846, 3961, 4183,
                4667, 6585, 6647, 7273, 9061, 9383, 10428, 10929, 11938, 12033, 12331, 12562, 13793, 14157, 14635, 15265,
                15618, 16553, 16604, 18362, 18956, 20075, 21675, 22520, 26130, 26161, 26435, 28279, 29464, 31650, 32302,
                32470, 36865, 42863, 47425, 49870, 50254, 50258, 50358, 50359, 50360, 50361, 50362,
            ),
        )
    }
}

/**
 * Whisper's rules for the time marks, as in OpenAI's decoder: the text comes in segments, each with a time mark
 * before and after it. Marks come in pairs, never go back, and the first is at most 1 s in.
 */
object TimestampRules {
    private const val MAX_FIRST_TIME = 50 // 1.0 s

    /** Changes [logits] in place, so that the most likely token keeps to the rules after [tokens] (the text so far). */
    fun apply(logits: FloatArray, tokens: List<Int>, vocab: Tokens = Tokens.ENGLISH) {
        for (t in vocab.suppress) if (t < logits.size) logits[t] = Float.NEGATIVE_INFINITY
        logits[vocab.noTimestamps] = Float.NEGATIVE_INFINITY
        if (tokens.isEmpty()) {
            // The first token is a time mark, near the start.
            for (i in 0 until vocab.firstTime) logits[i] = Float.NEGATIVE_INFINITY
            for (i in vocab.firstTime + MAX_FIRST_TIME + 1 until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            return
        }
        val last = tokens.last()
        val beforeLast = tokens.getOrNull(tokens.size - 2)
        if (vocab.isTime(last)) {
            if (beforeLast == null || vocab.isTime(beforeLast)) {
                // A segment ended: text comes next (or the end).
                for (i in vocab.firstTime until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            } else {
                // A segment's text ended with its time: another time mark (the next segment's start) comes next.
                for (i in 0 until vocab.end) logits[i] = Float.NEGATIVE_INFINITY
            }
        }
        // Time never goes back.
        val lastTime = tokens.lastOrNull { vocab.isTime(it) }
        if (lastTime != null) for (i in vocab.firstTime until lastTime) logits[i] = Float.NEGATIVE_INFINITY
        // When a time mark is more likely, all together, than any one text token, a time mark comes.
        if (timesWin(logits, vocab.firstTime)) for (i in 0 until vocab.firstTime) logits[i] = Float.NEGATIVE_INFINITY
    }

    private fun timesWin(logits: FloatArray, firstTime: Int): Boolean {
        val top = logits.max()
        if (top == Float.NEGATIVE_INFINITY) return false
        // Only the time marks need exp(): the best text token is the largest logit before them.
        var textTop = Float.NEGATIVE_INFINITY
        for (i in 0 until firstTime) if (logits[i] > textTop) textTop = logits[i]
        var timeSum = 0.0
        for (i in firstTime until logits.size) timeSum += kotlin.math.exp((logits[i] - top).toDouble())
        return timeSum > kotlin.math.exp((textTop - top).toDouble())
    }
}

/** Turns token numbers into text, with Whisper's byte-level word list (vocab.json). */
class WhisperText(vocab: Map<String, Int>, private val numbers: Tokens = Tokens.ENGLISH) {
    private val pieces: Array<String?> = arrayOfNulls<String>(numbers.vocabulary).also { a ->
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
            if (t >= numbers.end) continue
            pieces.getOrNull(t)?.forEach { c -> bytes[c]?.let(out::write) }
        }
        return out.toString(Charsets.UTF_8.name()).trim()
    }

    companion object {
        fun parse(vocabJson: String, tokens: Tokens = Tokens.ENGLISH): WhisperText = WhisperText(
            Json.parseToJsonElement(vocabJson).jsonObject.mapValues { it.value.jsonPrimitive.int },
            tokens,
        )
    }
}

/**
 * Makes timed text from audio with Whisper, 30 s at a time. Each window starts where the last whole segment of the
 * one before ended, so that no word is cut in two.
 */
class Whisper(private val model: WhisperModel, private val text: WhisperText) {
    private val numbers = model.tokens

    /**
     * The cues of [pcm] (mono, 16 kHz, -1 to 1), which starts at [startMs] in the episode. [progress] gets how much of
     * the audio is done, from 0 to 1.
     */
    fun transcribe(pcm: FloatArray, startMs: Long, progress: (Float) -> Unit = {}): List<Cue> {
        val cues = mutableListOf<Cue>()
        var offset = 0
        while (offset < pcm.size - MIN_SAMPLES) {
            val window = pcm.copyOfRange(offset, minOf(pcm.size, offset + LogMel.SAMPLES))
            val (tokens, full) = decode(window)
            val (segments, rest) = segments(tokens)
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
            // Go on from the last whole segment, or from the window's end when there is none (or the text ran to it). A
            // window that ran out of tokens ([full]) did not hear its end: it goes on from its last whole segment.
            val lastEnd = segments.lastOrNull()?.endSamples ?: 0
            val fromLast = lastEnd > 0 && window.size == LogMel.SAMPLES && (full || lastEnd > LogMel.SAMPLES / 2)
            if (!fromLast) {
                // The next window starts after this one: words with no closing time mark are this window's last cue,
                // to its end. Before, they were dropped, and the phone's transcript lost 30 s (the owner, 2026-12-15).
                // Not a run of repeats that filled the decoder's steps: Whisper loops now and then.
                rest?.takeIf { (from, words) -> from < window.size && !(full && repeats(words)) }?.let { (from, words) ->
                    cues +=
                        Cue(startMs + (offset + from) * 1000L / LogMel.RATE, startMs + (offset + window.size) * 1000L / LogMel.RATE, words)
                }
            }
            offset += if (fromLast) lastEnd else window.size
            progress((offset.toFloat() / pcm.size).coerceAtMost(1f))
        }
        return cues
    }

    /** The tokens of one window, and true when they stopped at the model's limit, not at the end token. */
    private fun decode(window: FloatArray): Pair<List<Int>, Boolean> {
        val out = mutableListOf<Int>()
        // A model with a fixed number of steps (Qualcomm's: 199) gives fewer tokens: its prompt takes steps too.
        val most = minOf(MAX_TOKENS, model.maxSteps - numbers.prompt.size)
        model.start(LogMel.of(window)).use { decoding ->
            var logits = numbers.prompt.map { decoding.next(it) }.last()
            while (out.size < most) {
                TimestampRules.apply(logits, out, numbers)
                val next = argmax(logits)
                if (next == numbers.end) return out to false
                out += next
                if (out.size < most) logits = decoding.next(next)
            }
        }
        return out to true
    }

    private class Segment(val startSamples: Int, val endSamples: Int, val text: String)

    /**
     * The segments between pairs of time marks, and the words after the last pair (cut off by the window, or with no
     * closing mark) with where they start, or null when there are none.
     */
    private fun segments(tokens: List<Int>): Pair<List<Segment>, Pair<Int, String>?> {
        val out = mutableListOf<Segment>()
        var start: Int? = null
        var lastMark = 0
        val words = mutableListOf<Int>()
        for (t in tokens) {
            if (!numbers.isTime(t)) {
                words += t
                continue
            }
            val at = (numbers.seconds(t) * LogMel.RATE).toInt()
            lastMark = at
            val s = start
            if (s != null && words.isNotEmpty()) {
                out += Segment(s, at, text.text(words))
                words.clear()
                start = null
            } else {
                start = at
            }
        }
        val rest = text.text(words).takeIf { it.isNotBlank() }?.let { (start ?: lastMark) to it }
        return out to rest
    }

    /** True when fewer than half of the words differ: a decoder that loops ("you you you"). */
    private fun repeats(words: String): Boolean {
        val all = words.lowercase().split(' ').filter { it.isNotBlank() }
        return all.size >= MIN_REPEATS && all.toSet().size * 2 < all.size
    }

    private fun argmax(a: FloatArray): Int {
        var best = 0
        for (i in 1 until a.size) if (a[i] > a[best]) best = i
        return best
    }

    private companion object {
        /** Fewer words than this are never counted as a loop. */
        const val MIN_REPEATS = 8

        /** The most tokens in one 30 s window (Whisper's own limit). */
        const val MAX_TOKENS = 224

        /** Less audio than this at the end is not worth a window. */
        const val MIN_SAMPLES = LogMel.RATE / 2
    }
}
