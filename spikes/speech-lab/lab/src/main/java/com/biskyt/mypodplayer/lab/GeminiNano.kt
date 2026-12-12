package com.biskyt.mypodplayer.lab

import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Gemini Nano (on the phone, through Android's AICore and ML Kit's Prompt API) reads each 30 s part of a transcript
 * and says if it is an advert. AICore runs it in its own process, on the phone's AI hardware where it can.
 */
class GeminiNano(private val log: (String) -> Unit) : AutoCloseable {
    private val model: GenerativeModel = Generation.getClient()

    /** Makes the model ready: downloads it when the phone does not have it yet. Gives its name. */
    fun ready(): String = runBlocking {
        when (val status = model.checkStatus()) {
            FeatureStatus.AVAILABLE -> Unit
            FeatureStatus.UNAVAILABLE -> throw IOException("Gemini Nano is not available on this phone")
            else -> {
                log(if (status == FeatureStatus.DOWNLOADING) "Gemini Nano downloads now: waiting" else "Downloading Gemini Nano")
                withTimeout(DOWNLOAD_MS) {
                    model.download().collect { step ->
                        when (step) {
                            is DownloadStatus.DownloadProgress -> if (step.totalBytesDownloaded % LOG_BYTES < STEP_BYTES) log("Downloaded ${step.totalBytesDownloaded shr 20} MB")
                            is DownloadStatus.DownloadFailed -> throw IOException("The download failed: ${step.e.message}")
                            else -> Unit
                        }
                    }
                }
            }
        }
        model.warmup()
        model.getBaseModelName()
    }

    /** Each part of 30 s that the model calls an advert. */
    fun adverts(cues: List<Cue>): List<Segment> = runBlocking {
        parts(cues).mapNotNull { (startMs, endMs, text) ->
            if (text.isBlank()) return@mapNotNull null
            val answer = model.generateContent(PROMPT + text).candidates.firstOrNull()?.text.orEmpty().trim()
            val advert = Regex("\\bAD\\b").containsMatchIn(answer.uppercase())
            log("%d:%02d %s · %s".format(startMs / 60_000, startMs / 1000 % 60, if (advert) "ADVERT" else "show  ", text.take(SHOWN)))
            Segment(startMs, endMs, SegmentKind.AD, SegmentSource.TRANSCRIPT, 0.5f).takeIf { advert }
        }
    }

    private fun parts(cues: List<Cue>) = cues.groupBy { it.startMs / PART_MS }.toSortedMap().map { (n, inPart) ->
        Triple(n * PART_MS, maxOf(inPart.maxOf { it.endMs }, n * PART_MS + 1), inPart.joinToString(" ") { it.text.trim() })
    }

    override fun close() = model.close()

    private companion object {
        const val PART_MS = 30_000L
        const val DOWNLOAD_MS = 15 * 60_000L
        const val LOG_BYTES = 100L shl 20
        const val STEP_BYTES = 1L shl 20
        const val SHOWN = 90

        const val PROMPT = "You check podcast transcripts. Below is a 30-second part of a podcast, written by a speech " +
            "recogniser, so some words can be wrong. Answer AD if this part is an advertisement, a sponsor message, or a " +
            "promotion of a product, a service or another podcast, also when it has no words such as 'sponsor'. " +
            "Answer SHOW if it is the show's own talk. Answer with one word only.\n\nPart:\n"
    }
}
