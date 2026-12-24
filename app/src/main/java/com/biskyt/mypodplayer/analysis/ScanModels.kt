package com.biskyt.mypodplayer.analysis

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.biskyt.mypodplayer.core.ads.AdvertClassifier
import com.biskyt.mypodplayer.core.ads.AdvertFinder
import com.biskyt.mypodplayer.core.ads.AdvertText
import com.biskyt.mypodplayer.core.ads.MusicMap
import com.biskyt.mypodplayer.core.ads.WordPiece
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.tensorflow.lite.Interpreter

/**
 * The sound and text models of the scans (the owner, 2026-12-13), downloaded once on Wi-Fi like a speech model:
 * - YAMNet (Google, Apache-2.0, 4 MB): the music map, for the audio scan and the light scan's areas.
 * - all-MiniLM-L6-v2 (Apache-2.0, 23 MB, quantized): the text model of the advert classifier, on the CPU.
 * The classifier's weights are in the app (`assets/advert_classifier.json`, trained on the speech lab's tests).
 */
class ScanModels(private val context: Context) : ModelFiles {
    override val dir = File(context.filesDir, "scan-models")
    override val label = "Sound and text models"
    override val key = "scan-models"
    override val parts = listOf(
        ModelFiles.Part(
            YAMNET,
            "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite",
            4_126_810
        ),
        ModelFiles.Part(MINILM, "$HF_MINILM/onnx/model_quantized.onnx", 22_972_370),
        ModelFiles.Part(VOCAB, "$HF_MINILM/vocab.txt", 231_508),
    )

    /**
     * The music map of [file]: the sound decodes at 16 kHz in one pass into one window's buffer of 0.975 s, and
     * YAMNet runs on the windows that [MusicMap.Builder] asks for.
     */
    fun music(file: File, durationMs: Long, progress: (Float) -> Unit = {}): MusicMap {
        val marks = MusicMap.Builder()
        Interpreter(file(YAMNET), Interpreter.Options().setNumThreads(THREADS)).use { tflite ->
            val out = Array(1) { FloatArray(tflite.getOutputTensor(0).shape().last()) }
            val input = ByteBuffer.allocateDirect(WINDOW * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            val window = input.asFloatBuffer()
            AudioDecoder.decode(file, 0, durationMs, RATE) { pcm, count ->
                for (i in 0 until count) {
                    window.put(pcm[i] / SHORT_SCALE)
                    if (window.hasRemaining()) continue
                    window.rewind()
                    marks.add {
                        input.rewind()
                        tflite.run(input, out)
                        mark(out[0])
                    }
                    progress(marks.size * MusicMap.STEP_MS / durationMs.toFloat())
                }
            }
        }
        return marks.build()
    }

    /** 'M' music with speech, 'm' music, 's' speech, '.' neither ([MusicMap]). */
    private fun mark(scores: FloatArray): Char {
        val speech = scores[SPEECH] > SPEECH_ON
        val music = scores[MUSIC] > MUSIC_ON
        return when {
            music && speech -> 'M'
            music -> 'm'
            speech -> 's'
            else -> '.'
        }
    }

    /** The advert finder, with MiniLM on the CPU. Close it after the scan. */
    fun finder(): Finder = Finder(file(MINILM), WordPiece(file(VOCAB).readLines()), classifier(context))

    class Finder(model: File, private val words: WordPiece, classifier: AdvertClassifier) : AutoCloseable {
        private val env = OrtEnvironment.getEnvironment()
        private val session = env.createSession(model.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS) })
        private val hasTypes = "token_type_ids" in session.inputNames
        val adverts = AdvertFinder(classifier, ::embed)

        /** MiniLM's mean of its last layer, made unit length: one vector for [text]. */
        fun embed(text: String): FloatArray {
            val ids = words.encode(text, MAX_TOKENS)
            val shape = longArrayOf(1, ids.size.toLong())
            val inputs = buildMap {
                put("input_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape))
                put("attention_mask", OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape))
                if (hasTypes) {
                    put("token_type_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size)), shape))
                }
            }
            try {
                session.run(inputs).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val hidden = (result[0].value as Array<Array<FloatArray>>)[0]
                    val mean = FloatArray(hidden[0].size)
                    for (row in hidden) for (i in mean.indices) mean[i] += row[i] / hidden.size
                    return AdvertText.unit(mean)
                }
            } finally {
                inputs.values.forEach { it.close() }
            }
        }

        override fun close() = session.close()
    }

    @Serializable
    private class Weights(val threshold: Float, val weights: List<Float>, val bias: Float)

    companion object {
        const val YAMNET = "yamnet.tflite"
        const val MINILM = "minilm.onnx"
        const val VOCAB = "minilm-vocab.txt"

        /** The classifier as the speech lab trained it. */
        fun classifier(context: Context): AdvertClassifier {
            val w = Json {
                ignoreUnknownKeys = true
            }.decodeFromString<Weights>(context.assets.open("advert_classifier.json").bufferedReader().readText())
            return AdvertClassifier(w.weights.toFloatArray(), w.bias, w.threshold)
        }

        private const val HF_MINILM = "https://huggingface.co/Xenova/all-MiniLM-L6-v2/resolve/751bff37182d3f1213fa05d7196b954e230abad9"
        private const val RATE = 16_000
        private const val WINDOW = 15_600
        private const val SHORT_SCALE = 32_768f

        /** YAMNet's classes "Speech" (0) and "Music" (132), and the scores from which each is heard (the speech lab's). */
        private const val SPEECH = 0
        private const val MUSIC = 132
        private const val SPEECH_ON = 0.3f
        private const val MUSIC_ON = 0.2f
        private const val THREADS = 4

        /** The classifier was trained on windows of up to 256 word pieces. */
        private const val MAX_TOKENS = 256
    }
}
