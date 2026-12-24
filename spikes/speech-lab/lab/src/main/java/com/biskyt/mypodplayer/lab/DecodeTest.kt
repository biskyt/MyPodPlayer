package com.biskyt.mypodplayer.lab

import android.content.Context
import android.os.PowerManager
import com.biskyt.mypodplayer.analysis.AudioDecoder as NewDecoder
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.TimestampRules
import com.biskyt.mypodplayer.core.whisper.Tokens
import java.io.File
import kotlin.math.abs

/**
 * The decode test, part 2 (2026-12-24). Part 1 showed that the phone's decoder costs about 1 ms of the app's own
 * processor time for each MP3 frame (26 ms of sound), whatever is done with its output: about 23 times real time.
 * This part tries two ways to pay that cost less often, on the first 10 minutes of one episode, with the screen off:
 * 1. Many MP3 frames in each buffer that goes to the phone's decoder.
 * 2. A decoder inside the app (minimp3), with no call to the phone's decoder.
 * Each way gives the sound as the app needs it (mono, 16 kHz). The number of samples and their sum show whether a way
 * gives the same sound as the app's way.
 */
class DecodeTest(private val context: Context, private val measure: Measure, private val line: (String) -> Unit) {
    private class Sound(val codec: String, val inputs: Int, val outputs: Int) {
        var samples = 0L
        var sum = 0L

        fun add(pcm: ShortArray, count: Int) {
            samples += count
            for (i in 0 until count) sum += abs(pcm[i].toInt())
        }

        override fun toString() = "$codec, $inputs buffers in, $outputs out, $samples samples, sum $sum"
    }

    /**
     * Part 3: the app's own new decoder (`analysis/AudioDecoder.kt`, 64 frames in each buffer, with its check) against
     * the old way, on three parts of the file. The amounts of sound must be the same but for the parts' ends.
     */
    fun run(file: File) {
        val lengthMs = AudioDecoder.durationMs(file) ?: error("No length")
        line("File: ${file.length() shr 20} MB, ${lengthMs / 1000} s.")
        waitForScreenOff()
        val parts = listOf(0L..600_000L, 1_234_567L..1_300_000L, (lengthMs - 300_000)..lengthMs, 0L..lengthMs)
        for (part in parts) {
            val name = "${part.first / 1000.0}–${part.last / 1000.0} s"
            step("Old way, $name") {
                Sound("as before", 0, 0).also { AudioDecoder.decode(file, part.first, part.last, LogMel.RATE, it::add) }
            }
            step("The app's new decoder, $name") {
                Sound("new", 0, 0).also { NewDecoder.decode(file, part.first, part.last, LogMel.RATE, it::add) }
            }
        }
        val tokens = Tokens.MULTILINGUAL
        val logits = FloatArray(tokens.vocabulary) { (it % 97) / 10f }
        val history = listOf(tokens.firstTime, 300, 400)
        val (_, rules) = measure.run { repeat(RULE_STEPS) { TimestampRules.next(logits.copyOf(), history, tokens) } }
        line("Step Whisper's rules, the quick form, $RULE_STEPS decoder steps (0.8 ms a step before): $rules")
    }

    private fun step(name: String, block: () -> Sound) {
        val result = runCatching { measure.run(block) }
        line(result.fold({ (sound, cost) -> "Step $name: $cost ($sound)" }, { "Step $name: FAILED: ${it.javaClass.simpleName}: ${it.message}" }))
    }

    /** A scan runs with the screen off, when the phone gives the app its slower cores: the test waits for that state. */
    private fun waitForScreenOff() {
        val power = context.getSystemService(PowerManager::class.java)
        if (power.isInteractive) line("TURN THE SCREEN OFF NOW: the test starts when it is off (or after 2 minutes).")
        val end = System.currentTimeMillis() + SCREEN_WAIT_MS
        while (power.isInteractive && System.currentTimeMillis() < end) Thread.sleep(SCREEN_POLL_MS)
        // A moment for the phone to settle after the screen goes off.
        Thread.sleep(SETTLE_MS)
        line("The screen is ${if (power.isInteractive) "ON (the wait ended)" else "off"}: the test starts.")
    }

    private companion object {
        const val RULE_STEPS = 2_000
        const val SCREEN_WAIT_MS = 120_000L
        const val SCREEN_POLL_MS = 500L
        const val SETTLE_MS = 5_000L
    }
}
