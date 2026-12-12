package com.biskyt.mypodplayer.core.whisper

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.Buffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs Whisper's two ONNX models with ONNX Runtime. The encoder (most of the work) runs on the phone's NPU through
 * Qualcomm's QNN provider when the phone has one and the model loads there, else on the CPU. The decoder runs on the
 * CPU: it makes one token at a time, which suits the CPU. [engine] says where the encoder runs.
 *
 * The first NPU run compiles the encoder for the chip, which takes a while. The compiled form is kept in [cacheDir],
 * so that later runs start at once.
 */
class OrtWhisperModel(
    encoderFile: File,
    decoderFile: File,
    useNpu: Boolean,
    cacheDir: File,
    threads: Int = 4,
    /** More QNN options, such as `backend_path` with QNN's library by its full path. */
    private val qnnOptions: Map<String, String> = emptyMap(),
) : WhisperModel {
    // INFO, so that QNN's details (such as how many steps it took) reach the system log, which the scan log copies.
    private val env = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO, "MyPodPlayer")

    /** Where the encoder runs: "NPU", "NPU and CPU" (the NPU took most of it) or "CPU". */
    override val engine: String

    /** Why the NPU did not take all the encoder, when it did not: ONNX Runtime's message. */
    var npuError: String? = null
        private set
    private val encoder: OrtSession
    private val decoder: OrtSession

    init {
        // Each model, and each set of QNN options, has its own compiled form. The name of the first builds goes.
        File(cacheDir, COMPILED).delete()
        // A value can be a path: only its last part goes in the file's name.
        val options = qnnOptions.entries.joinToString("") { "-${it.key}-${it.value.substringAfterLast('/')}" }
        val compiled = File(cacheDir, "${encoderFile.parentFile?.name}$options-$COMPILED")
        val npu = if (useNpu) npuEncoder(encoderFile, compiled) else null
        encoder = npu?.first ?: env.createSession(encoderFile.path, cpuOptions(threads))
        engine = npu?.second ?: "CPU"
        // A decoder that cannot load must not leave the encoder's native memory behind.
        decoder = try {
            env.createSession(decoderFile.path, cpuOptions(threads))
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            encoder.close()
            throw e
        }
    }

    private val pastNames = decoder.inputNames.filter { it.startsWith("past_key_values") }

    /** The decoder's cache: its heads and the size of each (8 of 64 in base, 6 of 64 in tiny), read from the model. */
    private val pastShape = (decoder.inputInfo.getValue(pastNames.first()).info as ai.onnxruntime.TensorInfo).shape

    /**
     * The encoder on the NPU with where it runs, or null. A compiled form from an earlier run loads at once. Else the
     * encoder is compiled: all of it on the NPU if it can, else the parts that the NPU can run, with the rest on the
     * CPU. Its compiled form is kept in [compiled], and a marker file says when only a part is on the NPU. ONNX Runtime
     * refuses to write over a compiled form that is there, so a bad one is deleted first.
     */
    private fun npuEncoder(encoderFile: File, compiled: File): Pair<OrtSession, String>? {
        val partMarker = File(compiled.path + ".part")
        if (compiled.exists()) {
            runCatching { env.createSession(compiled.path, npuOptions(keepIn = null, wholeOnNpu = false)) }
                .onFailure { npuError = "The kept compiled encoder did not load: ${message(it)}" }
                .getOrNull()?.let { return it to if (partMarker.exists()) NPU_AND_CPU else NPU }
            compiled.delete()
        }
        partMarker.delete()
        for (whole in listOf(true, false)) {
            val session = runCatching { env.createSession(encoderFile.path, npuOptions(keepIn = compiled, wholeOnNpu = whole)) }
                .onFailure {
                    compiled.delete()
                    npuError = message(it)
                }
                .getOrNull() ?: continue
            if (!compiled.exists()) {
                // No compiled form: the NPU took no part, and the session runs on the CPU with no XNNPACK.
                session.close()
                npuError = "The NPU took no part of the encoder"
                return null
            }
            if (whole) npuError = null else partMarker.createNewFile()
            return session to if (whole) NPU else NPU_AND_CPU
        }
        return null
    }

    /**
     * QNN on the NPU. The input's sizes are fixed (1 x 80 x 3000), so that ONNX Runtime can fold the steps that read
     * sizes: the NPU runs only graphs with fixed sizes. With [keepIn], ONNX Runtime keeps the compiled form there.
     * [wholeOnNpu] refuses a session where any part would run on the CPU.
     */
    private fun npuOptions(keepIn: File?, wholeOnNpu: Boolean) = OrtSession.SessionOptions().apply {
        setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO)
        // The same sizes as the input tensor that [start] makes.
        setSymbolicDimensionValue("batch_size", INPUT_SHAPE[0])
        setSymbolicDimensionValue("feature_size", INPUT_SHAPE[1])
        setSymbolicDimensionValue("encoder_sequence_length", INPUT_SHAPE[2])
        addQnn(
            mapOf(
                "backend_path" to "libQnnHtp.so",
                "htp_performance_mode" to "burst",
                // The model is in 32-bit floats. The NPU works in 16-bit floats, which Whisper's results allow.
                "enable_htp_fp16_precision" to "1",
            ) + qnnOptions,
        )
        // Keep the compiled form for the chip, so that it is compiled once.
        keepIn?.let {
            addConfigEntry("ep.context_enable", "1")
            addConfigEntry("ep.context_file_path", it.path)
        }
        if (wholeOnNpu) addConfigEntry("session.disable_cpu_ep_fallback", "1")
    }

    private fun message(e: Throwable) = e.message ?: e.javaClass.simpleName

    private fun cpuOptions(threads: Int) = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        runCatching { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
    }

    override fun start(features: FloatArray): WhisperModel.Decoding {
        val hidden = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(features),
            INPUT_SHAPE,
        ).use { input -> encoder.run(mapOf("input_features" to input)) }
        return Decoding(hidden)
    }

    /** One window's decoding: it keeps the encoder's output and the decoder's cache from step to step. */
    private inner class Decoding(private val encoderResult: OrtSession.Result) : WhisperModel.Decoding {
        private val hidden = encoderResult.get(0) as OnnxTensor
        private val empty = OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, pastShape[1], 0, pastShape[3]))
        private var past: OrtSession.Result? = null
        private var first: OrtSession.Result? = null

        override fun next(token: Int): FloatArray {
            val ids = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(token.toLong())), longArrayOf(1, 1))
            val useCache = OnnxTensor.createTensor(env, booleanArrayOf(past != null))
            val inputs = HashMap<String, OnnxTensor>()
            inputs["input_ids"] = ids
            inputs["encoder_hidden_states"] = hidden
            inputs["use_cache_branch"] = useCache
            for (name in pastNames) inputs[name] = pastTensor(name)
            val result = decoder.run(inputs)
            ids.close()
            useCache.close()
            // The cross-attention cache comes from the first step only, and stays for the whole window.
            // The last step's result goes, unless it is the first one, which holds that cache.
            if (first == null) first = result else past?.takeIf { it !== first }?.close()
            past = result
            val logits = result.get(0) as OnnxTensor
            val all = logits.floatBuffer
            val out = FloatArray(tokens.vocabulary)
            // Through Buffer: FloatBuffer's own position() is newer than Android 8, and crashes there.
            (all as Buffer).position(all.limit() - tokens.vocabulary)
            all.get(out)
            return out
        }

        /** The cache for an input: the decoder's own from the last step, the encoder's from the first step. */
        private fun pastTensor(name: String): OnnxTensor {
            val output = name.replace("past_key_values", "present")
            val source = if (".encoder." in name) first else past
            return source?.get(output)?.orElse(null) as OnnxTensor? ?: empty
        }

        override fun close() {
            if (past !== first) past?.close()
            first?.close()
            empty.close()
            encoderResult.close()
        }
    }

    override fun close() {
        encoder.close()
        decoder.close()
    }

    private companion object {
        const val COMPILED = "whisper-encoder-npu.onnx"
        const val NPU = "NPU"
        const val NPU_AND_CPU = "NPU and CPU"

        /** The encoder's input: one window of [LogMel.BANDS] by [LogMel.FRAMES]. */
        val INPUT_SHAPE = longArrayOf(1, LogMel.BANDS.toLong(), LogMel.FRAMES.toLong())
    }
}
