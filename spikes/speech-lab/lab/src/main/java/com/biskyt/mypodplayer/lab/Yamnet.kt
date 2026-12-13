package com.biskyt.mypodplayer.lab

import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import org.tensorflow.lite.Interpreter

/**
 * YAMNet (Google, 521 sound classes) on each second of audio. Music parts of 5 s or more are marked: adverts, intros and
 * outros often have music under them, and the talk of a show has none.
 */
class Yamnet(private val model: File) {
    class Result(val parts: List<Segment>, val timeline: String, val marks: String)

    fun run(pcm: FloatArray): Result {
        val labels = runCatching { ZipFile(model).use { z -> z.getInputStream(z.entries().nextElement()).bufferedReader().readLines() } }.getOrDefault(emptyList())
        val speech = labels.indexOf("Speech").takeIf { it >= 0 } ?: 0
        val music = labels.indexOf("Music").takeIf { it >= 0 } ?: MUSIC
        val options = Interpreter.Options().setNumThreads(THREADS)
        val marks = StringBuilder()
        val musicOn = mutableListOf<Boolean>()
        Interpreter(model, options).use { tflite ->
            val input = ByteBuffer.allocateDirect(WINDOW * 4).order(ByteOrder.nativeOrder())
            val classes = tflite.getOutputTensor(0).shape().last()
            val out = Array(1) { FloatArray(classes) }
            var at = 0
            while (at + WINDOW <= pcm.size) {
                input.rewind()
                for (i in 0 until WINDOW) input.putFloat(pcm[at + i])
                input.rewind()
                tflite.run(input, out)
                val s = out[0][speech] > SPEECH_ON
                val m = out[0][music] > MUSIC_ON
                musicOn += m
                marks.append(if (m && s) 'M' else if (m) 'm' else if (s) 's' else '.')
                at += WINDOW
            }
        }
        return Result(parts(musicOn), marks.chunked(LINE).mapIndexed { i, l -> "%2d:00 %s".format(i, l) }.joinToString("\n"), marks.toString())
    }

    private fun parts(on: List<Boolean>): List<Segment> {
        val found = mutableListOf<Segment>()
        var start = -1
        var gap = 0
        for (i in 0..on.size) {
            val m = i < on.size && on[i]
            if (m) {
                if (start < 0) start = i
                gap = 0
            } else if (start >= 0 && (++gap > GAP || i == on.size)) {
                val end = i - gap + 1
                if (end - start >= MIN_SECONDS) found += Segment(start * STEP_MS, end * STEP_MS, SegmentKind.AD, SegmentSource.REPEATED, 0.5f)
                start = -1
            }
        }
        return found
    }

    private companion object {
        const val WINDOW = 15_600
        const val STEP_MS = 975L
        const val MUSIC = 132
        const val SPEECH_ON = 0.3f
        const val MUSIC_ON = 0.2f
        const val GAP = 2
        const val MIN_SECONDS = 5
        const val THREADS = 4
        const val LINE = 60
    }
}
