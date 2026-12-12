package com.biskyt.mypodplayer.analysis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.biskyt.mypodplayer.core.ads.Cue
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes a transcript with the phone's own on-device speech engine. On phones with an NPU (such as the Snapdragon in a
 * Galaxy Z Fold 6, or a Pixel's Tensor), this engine runs on the NPU, so it uses little battery. Nothing leaves the
 * phone.
 *
 * Android 13 and later can give the engine audio from a file (`EXTRA_AUDIO_SOURCE`). The audio goes in parts of
 * [CHUNK_MS], and each part becomes one cue with that part's times: close enough to find a sponsor message.
 */
class SpeechTranscriber(private val context: Context) {
    fun available(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context) &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The cues of each part of [pcm] (mono at [RATE]), which starts at [startMs] in the episode. */
    suspend fun transcribe(pcm: ShortArray, startMs: Long): List<Cue> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptyList()
        val out = mutableListOf<Cue>()
        val chunk = (CHUNK_MS * RATE / 1000).toInt()
        var from = 0
        while (from < pcm.size) {
            val to = minOf(pcm.size, from + chunk)
            val text = withTimeoutOrNull(CHUNK_TIMEOUT_MS) { recognise(pcm, from, to) }
            if (!text.isNullOrBlank()) {
                out += Cue(startMs + from * 1000L / RATE, startMs + to * 1000L / RATE, text)
            }
            from = to
        }
        return out
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun recognise(pcm: ShortArray, from: Int, to: Int): String? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { done ->
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val pipe = ParcelFileDescriptor.createPipe()
            var closed = false
            fun finish(text: String?) {
                if (closed) return
                closed = true
                recognizer.destroy()
                runCatching { pipe[0].close() }
                if (done.isActive) done.resume(text)
            }
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) =
                    finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())

                override fun onError(error: Int) = finish(null)

                override fun onReadyForSpeech(params: Bundle?) = Unit

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onPartialResults(partialResults: Bundle?) = Unit

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
            recognizer.startListening(intent)
            // The pipe is written on a thread of its own: a write blocks until the engine reads.
            thread(name = "speech-feed") {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    val bytes = ByteArray((to - from) * 2)
                    for (i in from until to) {
                        val v = pcm[i].toInt()
                        bytes[(i - from) * 2] = v.toByte()
                        bytes[(i - from) * 2 + 1] = (v shr 8).toByte()
                    }
                    try {
                        out.write(bytes)
                    } catch (_: IOException) {
                        // The engine stopped reading: its listener gives the result or the error.
                    }
                }
            }
            // The engine must be closed on the main thread, where it was made.
            done.invokeOnCancellation { Handler(Looper.getMainLooper()).post { finish(null) } }
        }
    }

    companion object {
        const val RATE = 16_000
        const val CHUNK_MS = 15_000L
        private const val CHUNK_TIMEOUT_MS = 60_000L
    }
}
