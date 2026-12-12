package com.biskyt.mypodplayer.lab

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import java.io.File
import java.nio.LongBuffer
import java.text.Normalizer
import kotlin.math.sqrt

/**
 * A small text model (all-MiniLM-L6-v2, 8-bit, 23 MB, on the CPU) gives each 30 s part of a transcript a meaning
 * vector. A part is an advert when it is nearer to the example adverts than to the example show talk (the three
 * nearest of each). The examples are made up, in assets: none is from the test episode.
 */
class TextAdverts(model: File, vocabFile: File, adExamples: List<String>, showExamples: List<String>) : AutoCloseable {
    class Part(val startMs: Long, val endMs: Long, val text: String, val margin: Float)

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(model.path, OrtSession.SessionOptions())
    private val vocab = vocabFile.readLines().withIndex().associate { (i, w) -> w to i.toLong() }
    private val ads = adExamples.map(::embed)
    private val show = showExamples.map(::embed)

    fun parts(cues: List<Cue>): List<Part> = cues.groupBy { it.startMs / PART_MS }.toSortedMap().mapNotNull { (n, inPart) ->
        val text = inPart.joinToString(" ") { it.text.trim() }.trim()
        if (text.isEmpty()) return@mapNotNull null
        val v = embed(text)
        Part(n * PART_MS, maxOf(inPart.maxOf { it.endMs }, n * PART_MS + 1), text, nearest(ads, v) - nearest(show, v))
    }

    private fun nearest(examples: List<FloatArray>, v: FloatArray) =
        examples.map { e -> e.indices.sumOf { (e[it] * v[it]).toDouble() }.toFloat() }.sortedDescending().take(NEAREST).average().toFloat()

    private fun embed(text: String): FloatArray {
        val ids = ids(text)
        val shape = longArrayOf(1, ids.size.toLong())
        val tensors = listOf(ids, LongArray(ids.size) { 1 }, LongArray(ids.size)).map { OnnxTensor.createTensor(env, LongBuffer.wrap(it), shape) }
        try {
            session.run(mapOf("input_ids" to tensors[0], "attention_mask" to tensors[1], "token_type_ids" to tensors[2])).use { out ->
                @Suppress("UNCHECKED_CAST")
                val hidden = (out[0].value as Array<Array<FloatArray>>)[0]
                val mean = FloatArray(hidden[0].size) { d -> hidden.sumOf { it[d].toDouble() }.toFloat() / hidden.size }
                val norm = sqrt(mean.sumOf { (it * it).toDouble() }).toFloat()
                return FloatArray(mean.size) { mean[it] / norm }
            }
        } finally {
            tensors.forEach { it.close() }
        }
    }

    /** BERT's lower-case WordPiece tokens, with [CLS] and [SEP], at most 256. */
    private fun ids(text: String): LongArray {
        val out = mutableListOf(vocab.getValue("[CLS]"))
        for (word in words(text)) out += pieces(word)
        return (out.take(MAX_TOKENS - 1) + vocab.getValue("[SEP]")).toLongArray()
    }

    private fun words(text: String): List<String> {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        val words = mutableListOf<String>()
        val word = StringBuilder()
        fun end() {
            if (word.isNotEmpty()) words += word.toString()
            word.clear()
        }
        for (c in plain) {
            when {
                c.isWhitespace() -> end()
                !c.isLetterOrDigit() -> {
                    end()
                    words += c.toString()
                }
                else -> word.append(c)
            }
        }
        end()
        return words
    }

    private fun pieces(word: String): List<Long> {
        val unknown = listOf(vocab.getValue("[UNK]"))
        if (word.length > MAX_WORD) return unknown
        val ids = mutableListOf<Long>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var found: Long? = null
            while (start < end) {
                found = vocab[if (start == 0) word.substring(start, end) else "##" + word.substring(start, end)]
                if (found != null) break
                end--
            }
            if (found == null) return unknown
            ids += found
            start = end
        }
        return ids
    }

    override fun close() = session.close()

    companion object {
        const val PART_MS = 30_000L
        const val NEAREST = 3
        const val MAX_TOKENS = 256
        const val MAX_WORD = 100

        /** A part this much nearer to the adverts is an advert. Set from a test on made-up and real parts. */
        const val AD_MARGIN = 0.04f

        /** With music under it for 5 s or more (YAMNet), a part needs less. */
        const val AD_MARGIN_WITH_MUSIC = 0.0f
        const val MUSIC_MS = 5_000L

        fun segment(p: Part) = Segment(p.startMs, p.endMs, SegmentKind.AD, SegmentSource.TRANSCRIPT, 0.5f)
    }
}
