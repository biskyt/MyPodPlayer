package com.biskyt.mypodplayer.core.whisper

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.IntBuffer
import java.nio.ShortBuffer

/**
 * Qualcomm's Whisper (Base or Tiny) for its NPU (AI Hub, Apache-2.0): an encoder and a decoder, each compiled for one chip
 * family (here the Snapdragon 8 Gen 3) and run whole on the NPU through ONNX Runtime's QNN provider. Unlike
 * [OrtWhisperModel], the decoder also runs on the NPU.
 *
 * Its sizes are fixed. The encoder takes one 30 s window (1 x 80 x 3000) and gives each layer's cross-attention cache.
 * The decoder takes one token at a time, with a self-attention cache of [SELF_LENGTH] places and a mask of
 * [MASK_LENGTH] that opens one place from the right at each step, as in Qualcomm's own app. Values are 16-bit floats.
 * A session that has any part off the NPU is refused: then the scan says why.
 */
class QnnWhisperModel(
    encoderFile: File,
    decoderFile: File,
    /** More QNN options, such as `backend_path` with QNN's library by its full path. */
    private val qnnOptions: Map<String, String> = emptyMap(),
) : WhisperModel {
    private val env = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO, "MyPodPlayer")

    override val engine = "NPU"
    override val tokens = Tokens.MULTILINGUAL
    override val maxSteps = SELF_LENGTH

    private val encoder = env.createSession(encoderFile.path, options())
    private val decoder = try {
        env.createSession(decoderFile.path, options())
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        encoder.close()
        throw e
    }

    /** The decoder's layers, and each cache's shape (heads, 1, head size, places), read from the model: base or tiny. */
    private val layers = decoder.inputNames.count { it.startsWith("k_cache_self_") }
    private val keyShape = (decoder.inputInfo.getValue("k_cache_self_0_in").info as ai.onnxruntime.TensorInfo).shape
    private val valueShape = (decoder.inputInfo.getValue("v_cache_self_0_in").info as ai.onnxruntime.TensorInfo).shape

    /** The cache names of each layer, made once. */
    private val crossKeys = Array(layers) { "k_cache_cross_$it" }
    private val crossValues = Array(layers) { "v_cache_cross_$it" }
    private val selfKeysIn = Array(layers) { "k_cache_self_${it}_in" }
    private val selfValuesIn = Array(layers) { "v_cache_self_${it}_in" }
    private val selfKeysOut = Array(layers) { "k_cache_self_${it}_out" }
    private val selfValuesOut = Array(layers) { "v_cache_self_${it}_out" }

    /** The empty self-attention caches of the first step, the same for each window. */
    private val emptyKey = zeros(keyShape)
    private val emptyValue = zeros(valueShape)

    private fun options() = OrtSession.SessionOptions().apply {
        setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO)
        addQnn(mapOf("backend_path" to "libQnnHtp.so", "htp_performance_mode" to "burst") + qnnOptions)
        addConfigEntry("session.disable_cpu_ep_fallback", "1")
    }

    private fun zeros(shape: LongArray): OnnxTensor =
        OnnxTensor.createTensor(env, ShortBuffer.wrap(ShortArray(shape.fold(1L) { a, b -> a * b }.toInt())), shape, OnnxJavaType.FLOAT16)

    override fun start(features: FloatArray): WhisperModel.Decoding {
        val half = ShortArray(features.size) { Half.fromFloat(features[it]) }
        val cross = OnnxTensor.createTensor(env, ShortBuffer.wrap(half), INPUT_SHAPE, OnnxJavaType.FLOAT16).use { input ->
            encoder.run(mapOf("input_features" to input))
        }
        return Decoding(cross)
    }

    /** One window's decoding: the encoder's caches, and the decoder's self-attention caches from step to step. */
    private inner class Decoding(private val cross: OrtSession.Result) : WhisperModel.Decoding {
        private var step = 0
        private val mask = ShortArray(MASK_LENGTH) { MASKED }
        private var self: OrtSession.Result? = null

        /** The decoder's inputs: the cross caches are the same at each step, so they go in once. */
        private val inputs = HashMap<String, OnnxTensor>().apply {
            for (layer in 0 until layers) {
                put(crossKeys[layer], cross.tensor(crossKeys[layer]))
                put(crossValues[layer], cross.tensor(crossValues[layer]))
            }
        }

        /** The scores of each step, in one array: [Whisper] reads them before it asks for the next step. */
        private val scores = FloatArray(tokens.vocabulary)
        private val halves = ShortArray(tokens.vocabulary)

        override fun next(token: Int): FloatArray {
            check(step < SELF_LENGTH) { "Qualcomm's decoder takes at most $SELF_LENGTH steps" }
            mask[MASK_LENGTH - 1 - step] = OPEN
            val ids = OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(token)), longArrayOf(1, 1))
            val position = OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(step)), longArrayOf(1))
            // ONNX Runtime copies a heap buffer when it makes the tensor, so the mask can change after it.
            val attention = OnnxTensor.createTensor(
                env,
                ShortBuffer.wrap(mask),
                longArrayOf(1, 1, 1, MASK_LENGTH.toLong()),
                OnnxJavaType.FLOAT16
            )
            try {
                inputs["input_ids"] = ids
                inputs["position_ids"] = position
                inputs["attention_mask"] = attention
                for (layer in 0 until layers) {
                    inputs[selfKeysIn[layer]] = self?.tensor(selfKeysOut[layer]) ?: emptyKey
                    inputs[selfValuesIn[layer]] = self?.tensor(selfValuesOut[layer]) ?: emptyValue
                }
                val out = decoder.run(inputs)
                // The new caches replace the old ones, which this run read: they can go now.
                self?.close()
                self = out
                step++
                out.tensor("logits").shortBuffer.get(halves)
                Half.toFloats(halves, scores)
                return scores
            } finally {
                ids.close()
                position.close()
                attention.close()
            }
        }

        override fun close() {
            self?.close()
            cross.close()
        }
    }

    override fun close() {
        emptyKey.close()
        emptyValue.close()
        encoder.close()
        decoder.close()
    }

    private fun OrtSession.Result.tensor(name: String) = get(name).get() as OnnxTensor

    companion object {

        /** The decoder's fixed caches: [SELF_LENGTH] past tokens, and a mask one longer (the token of this step). */
        const val SELF_LENGTH = 199
        const val MASK_LENGTH = 200

        /** The mask's values, as halves: 0 lets a place be seen, -100 hides it (Qualcomm's MASK_NEG). */
        val OPEN: Short = Half.fromFloat(0f)
        val MASKED: Short = Half.fromFloat(-100f)

        private val INPUT_SHAPE = longArrayOf(1, LogMel.BANDS.toLong(), LogMel.FRAMES.toLong())
    }
}
