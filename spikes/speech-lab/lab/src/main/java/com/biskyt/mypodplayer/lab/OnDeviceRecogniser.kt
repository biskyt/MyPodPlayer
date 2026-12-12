package com.biskyt.mypodplayer.lab

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.biskyt.mypodplayer.core.ads.Cue
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Android's own on-device speech recogniser (Samsung's or Google's), fed 30 s parts of the audio from a file
 * (Android 13 and later). It runs in another app's process, so this app's CPU time and memory do not include it.
 */
class OnDeviceRecogniser(private val context: Context, private val log: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    fun transcribe(pcm: FloatArray, limitMs: Long): List<Cue> {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) throw IOException("This phone has no on-device recogniser")
        val recogniser = onMain { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
        try {
            support(recogniser)
            val cues = mutableListOf<Cue>()
            val started = System.currentTimeMillis()
            var at = 0
            while (at < pcm.size) {
                if (System.currentTimeMillis() - started > limitMs) {
                    log("Stopped at ${at / RATE} s: the time limit for this test")
                    break
                }
                val end = minOf(pcm.size, at + PART)
                val text = part(recogniser, pcm, at, end)
                cues += Cue(at * 1000L / RATE, end * 1000L / RATE, text)
                log("Part from ${at / RATE} s: ${text.take(SHOWN)}")
                at = end
            }
            return cues
        } finally {
            main.post { recogniser.destroy() }
        }
    }

    private fun intent(file: ParcelFileDescriptor? = null) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB")
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        if (file != null) {
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, file)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
    }

    /** Says which languages are on the phone, and asks for en-GB to download when it is not. */
    private fun support(recogniser: SpeechRecognizer) {
        val done = CountDownLatch(1)
        main.post {
            recogniser.checkRecognitionSupport(
                intent(),
                Executors.newSingleThreadExecutor(),
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        log("Installed: ${support.installedOnDeviceLanguages}; can download: ${support.supportedOnDeviceLanguages.size} languages")
                        if (support.installedOnDeviceLanguages.none { it.startsWith("en") }) {
                            log("No English on the phone: asking it to download en-GB")
                            main.post { recogniser.triggerModelDownload(intent()) }
                        }
                        done.countDown()
                    }

                    override fun onError(error: Int) {
                        log("Support check: error $error")
                        done.countDown()
                    }
                },
            )
        }
        done.await(WAIT_S, TimeUnit.SECONDS)
    }

    private fun part(recogniser: SpeechRecognizer, pcm: FloatArray, from: Int, to: Int): String {
        val file = File(context.cacheDir, "part.pcm")
        file.outputStream().buffered().use { out ->
            for (i in from until to) {
                val s = (pcm[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out.write(s and 0xff)
                out.write(s shr 8 and 0xff)
            }
        }
        val texts = mutableListOf<String>()
        var error: Int? = null
        val done = CountDownLatch(1)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            main.post {
                recogniser.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onSegmentResults(segment: Bundle) {
                            segment.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { synchronized(texts) { texts += it } }
                        }

                        override fun onEndOfSegmentedSession() = done.countDown()

                        override fun onResults(results: Bundle) {
                            results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { synchronized(texts) { texts += it } }
                            done.countDown()
                        }

                        override fun onError(code: Int) {
                            error = code
                            done.countDown()
                        }

                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    },
                )
                recogniser.startListening(intent(fd))
            }
            if (!done.await(PART_WAIT_S, TimeUnit.SECONDS)) {
                main.post { recogniser.cancel() }
                throw IOException("No answer in $PART_WAIT_S s")
            }
        }
        error?.let { if (it != SpeechRecognizer.ERROR_NO_MATCH && it != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) throw IOException("Recogniser error ${name(it)}") }
        return synchronized(texts) { texts.joinToString(" ") }
    }

    private fun <T> onMain(block: () -> T): T {
        var value: T? = null
        val done = CountDownLatch(1)
        main.post {
            value = block()
            done.countDown()
        }
        done.await()
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun name(code: Int) = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "NETWORK"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "SERVER"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "LANGUAGE_NOT_SUPPORTED"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "LANGUAGE_UNAVAILABLE"
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "CANNOT_CHECK_SUPPORT"
        else -> code.toString()
    }

    private companion object {
        const val RATE = 16_000
        const val PART = 30 * RATE
        const val PART_WAIT_S = 90L
        const val WAIT_S = 20L
        const val SHOWN = 120
    }
}
