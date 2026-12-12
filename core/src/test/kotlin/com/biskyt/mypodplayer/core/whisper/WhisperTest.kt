package com.biskyt.mypodplayer.core.whisper

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogMelTest {
    /** The values here are from librosa and the Python reference of Whisper's own features (2026-12-12). */
    @Test
    fun filtersMatchLibrosa() {
        assertEquals(0.02486259490251541, LogMel.filters[0][1], 1e-7)
        assertEquals(0.01990821771323681, LogMel.filters[10][10], 1e-7)
        assertEquals(0.014735566452145576, LogMel.filters[40][43], 1e-7)
        assertEquals(0.0031647118739783764, LogMel.filters[79][192], 1e-7)
        assertEquals(0.0, LogMel.filters[79][185], 0.0)
    }

    @Test
    fun featuresMatchThePythonReference() {
        val pcm = FloatArray(LogMel.SAMPLES) { i ->
            val t = i.toDouble() / LogMel.RATE
            (0.3 * sin(2 * PI * 440 * t) + 0.2 * sin(2 * PI * (200 + 100 * t) * t)).toFloat()
        }
        val mel = LogMel.of(pcm)
        fun at(band: Int, frame: Int) = mel[band * LogMel.FRAMES + frame].toDouble()
        assertEquals(1.0782169103622437, at(0, 0), 2e-3)
        assertEquals(1.2137912511825562, at(5, 10), 2e-3)
        assertEquals(-0.5618096590042114, at(20, 1500), 2e-3)
        assertEquals(-0.1460973024368286, at(40, 2999), 2e-3)
        assertEquals(-0.5618096590042114, at(79, 700), 2e-3)
    }

    @Test
    fun mixedFftMatchesAPlainDft() {
        val n = 400
        val re = DoubleArray(n) { sin(it * 0.37) + 0.5 * cos(it * 1.3) }
        val im = DoubleArray(n)
        val expRe = DoubleArray(n)
        val expIm = DoubleArray(n)
        for (k in 0 until n) {
            for (t in 0 until n) {
                val a = -2 * PI * k * t / n
                expRe[k] += re[t] * cos(a)
                expIm[k] += re[t] * sin(a)
            }
        }
        MixedFft(n).transform(re, im)
        assertArrayEquals(expRe, re, 1e-6)
        assertArrayEquals(expIm, im, 1e-6)
    }
}

class TimestampRulesTest {
    private fun logits(vararg high: Pair<Int, Float>) = FloatArray(Tokens.VOCABULARY).also { l -> high.forEach { (i, v) -> l[i] = v } }

    private fun best(l: FloatArray) = l.indices.maxBy { l[it] }

    @Test
    fun theFirstTokenIsAnEarlyTimeMark() {
        val l = logits(100 to 9f, Tokens.FIRST_TIME + 10 to 5f, Tokens.FIRST_TIME + 500 to 8f)
        TimestampRules.apply(l, emptyList())
        assertEquals(Tokens.FIRST_TIME + 10, best(l))
    }

    @Test
    fun afterTextAndATimeMarkComesAnotherTimeMark() {
        val l = logits(100 to 9f, Tokens.FIRST_TIME + 40 to 5f)
        TimestampRules.apply(l, listOf(Tokens.FIRST_TIME, 100, Tokens.FIRST_TIME + 40))
        assertEquals(Tokens.FIRST_TIME + 40, best(l))
    }

    @Test
    fun afterTwoTimeMarksComesTextAndTimeNeverGoesBack() {
        val l = logits(Tokens.FIRST_TIME + 5 to 9f, 100 to 1f)
        TimestampRules.apply(l, listOf(Tokens.FIRST_TIME, 100, Tokens.FIRST_TIME + 40, Tokens.FIRST_TIME + 40))
        assertEquals(100, best(l))
        val back = logits(Tokens.FIRST_TIME + 5 to 9f, Tokens.FIRST_TIME + 60 to 1f)
        TimestampRules.apply(back, listOf(Tokens.FIRST_TIME, 100, Tokens.FIRST_TIME + 40))
        assertEquals(Tokens.FIRST_TIME + 60, best(back))
    }
}

class WhisperTextTest {
    @Test
    fun readsByteLevelPieces() {
        // "Ġ" is how the word list writes a space; "Ã©" is the two bytes of "é".
        val text = WhisperText(mapOf("Hello" to 1, "Ġcaf" to 2, "Ã©" to 3, "!" to 4))
        assertEquals("Hello café!", text.text(listOf(1, 2, 3, 4, Tokens.FIRST_TIME)))
    }
}

class WhisperLoopTest {
    /** Gives a fixed list of tokens for each window, after the start token. */
    private class FakeModel(private val windows: List<List<Int>>) : WhisperModel {
        var started = 0

        override fun start(features: FloatArray): WhisperModel.Decoding {
            val tokens = windows[started++] + Tokens.END
            return object : WhisperModel.Decoding {
                var i = 0

                override fun next(token: Int): FloatArray = FloatArray(Tokens.VOCABULARY).also { it[tokens[i++]] = 100f }

                override fun close() = Unit
            }
        }
    }

    // Numbers that are not on Whisper's list of tokens never to give.
    private val text = WhisperText(mapOf("Hi" to 100, "Ġthere" to 101, "Bye" to 102))

    private fun time(seconds: Double) = Tokens.FIRST_TIME + (seconds / Tokens.SECONDS_PER_TIME).toInt()

    @Test
    fun cuesHaveTheirTimesAndTheNextWindowStartsAtTheLastWholeSegment() {
        val model = FakeModel(
            listOf(
                // A segment from 0 to 20 s, then text cut off by the window's end.
                listOf(time(0.0), 100, 101, time(20.0), time(20.0), 102),
                // The next window starts at 20 s.
                listOf(time(0.0), 102, time(5.0)),
            ),
        )
        val cues = Whisper(model, text).transcribe(FloatArray(LogMel.RATE * 40), startMs = 60_000)
        assertEquals(2, model.started)
        assertEquals(listOf("Hi there", "Bye"), cues.map { it.text })
        assertEquals(listOf(60_000L to 80_000L, 80_000L to 85_000L), cues.map { it.startMs to it.endMs })
        assertTrue(cues.all { it.endMs > it.startMs })
    }
}
