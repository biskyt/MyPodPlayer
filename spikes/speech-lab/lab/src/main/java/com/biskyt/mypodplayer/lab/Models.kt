package com.biskyt.mypodplayer.lab

import java.io.File
import java.util.zip.ZipInputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/** A file to download: its address and size, or a zip and the files (with their sizes) to take out of it. */
data class Part(val name: String, val url: String, val bytes: Long, val unpacked: Map<String, Long> = emptyMap())

/** The speech models of the test, each with its files at a fixed version (as in the app). */
enum class Model(val label: String, val parts: List<Part>) {
    WHISPER_BASE_EN("Whisper base.en (CPU)", whisper(HF_BASE_EN, 82_468_078, 53_692_803)),
    WHISPER_TINY_EN("Whisper tiny.en (CPU)", whisper(HF_TINY_EN, 32_904_992, 30_718_858)),
    QUALCOMM_BASE("Qualcomm Whisper-Base (NPU)", qualcomm("whisper_base", 180_643_085, 1_556, 49_459_200, 4_483, 151_855_104)),
    QUALCOMM_TINY("Qualcomm Whisper-Tiny (NPU)", qualcomm("whisper_tiny", 105_721_734, 1_136, 19_869_696, 3_163, 97_161_216)),
    WAV2VEC2(
        "Wav2Vec2 base 960h (CTC, CPU)",
        listOf(Part("model_int8.onnx", "$HF_W2V/onnx/model_int8.onnx", 95_212_776), Part("vocab.json", "$HF_W2V/vocab.json", 358)),
    ),
}

private const val HF_BASE_EN = "https://huggingface.co/onnx-community/whisper-base.en/resolve/51eefc0af78b103839eda9e7e4f4186acc6517fe"
private const val HF_TINY_EN = "https://huggingface.co/onnx-community/whisper-tiny.en/resolve/794207fec2761281fe63a23a94b7e9f53a4efbc1"
private const val HF_W2V = "https://huggingface.co/onnx-community/wav2vec2-base-960h-ONNX/resolve/729c1a6730fb549c20a1c73a3d3f96f11020225e"
private const val MULTI_VOCAB = "https://huggingface.co/openai/whisper-base/resolve/e37978b90ca9030d5170a5c07aadb050351a65bb/vocab.json"

private fun whisper(base: String, encoder: Long, decoder: Long) = listOf(
    Part("encoder_model.onnx", "$base/onnx/encoder_model.onnx", encoder),
    Part("decoder_model_merged_int8.onnx", "$base/onnx/decoder_model_merged_int8.onnx", decoder),
    Part("vocab.json", "$base/vocab.json", 999_186),
)

@Suppress("LongParameterList")
private fun qualcomm(name: String, zip: Long, encOnnx: Long, encBin: Long, decOnnx: Long, decBin: Long) = listOf(
    Part(
        "qualcomm.zip",
        "https://qaihub-public-assets.s3.us-west-2.amazonaws.com/qai-hub-models/models/$name/releases/v0.55.0/" +
            "$name-precompiled_qnn_onnx-float-qualcomm_snapdragon_8gen3.zip",
        zip,
        mapOf("encoder.onnx" to encOnnx, "encoder_qairt_context.bin" to encBin, "decoder.onnx" to decOnnx, "decoder_qairt_context.bin" to decBin),
    ),
    Part("vocab.json", MULTI_VOCAB, 835_550),
)

/** Downloads the files of each model that are missing, into one folder for each model. */
class Downloads(private val root: File, private val http: OkHttpClient, private val log: (String) -> Unit) {
    fun dir(model: Model) = File(root, model.name.lowercase()).apply { mkdirs() }

    fun ready(model: Model) = model.parts.all { whole(dir(model), it) }

    private fun whole(dir: File, part: Part) = if (part.unpacked.isEmpty()) {
        File(dir, part.name).length() == part.bytes
    } else {
        part.unpacked.all { (n, size) -> File(dir, n).length() == size }
    }

    fun fetch(model: Model) {
        val dir = dir(model)
        for (part in model.parts.filterNot { whole(dir, it) }) {
            log("Downloading ${model.label}: ${part.name} (${part.bytes / 1_048_576} MB)")
            val file = File(dir, part.name)
            if (file.length() != part.bytes) download(part.url, file)
            check(file.length() == part.bytes) { "${part.name} is not whole" }
            if (part.unpacked.isNotEmpty()) {
                ZipInputStream(file.inputStream().buffered()).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        val n = e.name.substringAfterLast('/')
                        if (!e.isDirectory && n in part.unpacked) File(dir, n).outputStream().use { z.copyTo(it) }
                        e = z.nextEntry
                    }
                }
                file.delete()
            }
        }
    }

    /** Downloads [url] to [file], or its first [bytes] when given, with the user agent [agent]. */
    fun download(url: String, file: File, agent: String = "SpeechLab/0.1 (MyPodPlayer test app)", bytes: Long? = null, newConnection: Boolean = false) {
        // A new connection pool: an advert server gave the same copy again on the same connection (2026-12-13).
        val http = if (newConnection) http.newBuilder().connectionPool(okhttp3.ConnectionPool()).build() else http
        val request = Request.Builder().url(url).header("User-Agent", agent).apply { bytes?.let { header("Range", "bytes=0-${it - 1}") } }.build()
        http.newCall(request).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code} for $url" }
            file.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
    }
}
