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

class RealSpectrumTest {
    @Test
    fun thePowersMatchAPlainDft() {
        val n = 400
        val values = DoubleArray(n) { sin(it * 0.37) + 0.5 * cos(it * 1.3) + 0.01 * it }
        val expected = DoubleArray(n / 2 + 1) { k ->
            var re = 0.0
            var im = 0.0
            for (t in 0 until n) {
                val a = -2 * PI * k * t / n
                re += values[t] * cos(a)
                im += values[t] * sin(a)
            }
            re * re + im * im
        }
        val power = DoubleArray(n / 2 + 1)
        val spectrum = RealSpectrum(n)
        // Twice: the spectrum keeps its arrays from one frame to the next.
        repeat(2) { spectrum.power(values, power) }
        for (k in expected.indices) assertEquals(expected[k], power[k], 1e-9 * (1 + expected[k]))
    }
}

/**
 * Whisper's rules for the time marks, written plainly, as in OpenAI's decoder: the reference for [TimestampRules.next].
 * It changes the logits in place, so that the largest one is the token that keeps to the rules.
 */
private object PlainRules {
    private const val MAX_FIRST_TIME = 50 // 1.0 s

    /**
     * Changes [logits] in place, so that the most likely token keeps to the rules after [tokens] (the text so far).
     * This is the rules written plainly: [next] gives the same token with less work, and the tests compare the two.
     */
    fun apply(logits: FloatArray, tokens: List<Int>, vocab: Tokens = Tokens.ENGLISH) {
        for (t in vocab.suppress) if (t < logits.size) logits[t] = Float.NEGATIVE_INFINITY
        logits[vocab.noTimestamps] = Float.NEGATIVE_INFINITY
        if (tokens.isEmpty()) {
            // The first token is a time mark, near the start.
            for (i in 0 until vocab.firstTime) logits[i] = Float.NEGATIVE_INFINITY
            for (i in vocab.firstTime + MAX_FIRST_TIME + 1 until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            return
        }
        val last = tokens.last()
        val beforeLast = tokens.getOrNull(tokens.size - 2)
        if (vocab.isTime(last)) {
            if (beforeLast == null || vocab.isTime(beforeLast)) {
                // A segment ended: text comes next (or the end).
                for (i in vocab.firstTime until logits.size) logits[i] = Float.NEGATIVE_INFINITY
            } else {
                // A segment's text ended with its time: another time mark (the next segment's start) comes next.
                for (i in 0 until vocab.end) logits[i] = Float.NEGATIVE_INFINITY
            }
        }
        // Time never goes back.
        val lastTime = tokens.lastOrNull { vocab.isTime(it) }
        if (lastTime != null) for (i in vocab.firstTime until lastTime) logits[i] = Float.NEGATIVE_INFINITY
        // When a time mark is more likely, all together, than any one text token, a time mark comes.
        if (timesWin(logits, vocab.firstTime)) for (i in 0 until vocab.firstTime) logits[i] = Float.NEGATIVE_INFINITY
    }

    private fun timesWin(logits: FloatArray, firstTime: Int): Boolean {
        val top = logits.max()
        if (top == Float.NEGATIVE_INFINITY) return false
        // Only the time marks need exp(): the best text token is the largest logit before them.
        var textTop = Float.NEGATIVE_INFINITY
        for (i in 0 until firstTime) if (logits[i] > textTop) textTop = logits[i]
        var timeSum = 0.0
        for (i in firstTime until logits.size) timeSum += kotlin.math.exp((logits[i] - top).toDouble())
        return timeSum > kotlin.math.exp((textTop - top).toDouble())
    }
}

class TimestampRulesTest {
    /** [TimestampRules.next] must give the token that the plain rules ([PlainRules]) make the largest. */
    @Test
    fun theQuickFormGivesTheSameTokenAsThePlainRules() {
        val random = java.util.Random(7)
        for (vocab in listOf(Tokens.ENGLISH, Tokens.MULTILINGUAL)) {
            val time = { vocab.firstTime + random.nextInt(vocab.vocabulary - vocab.firstTime) }
            val text = { random.nextInt(vocab.end) }
            val histories = listOf(
                { emptyList() },
                { listOf(time()) },
                { listOf(time(), text()) },
                { listOf(time(), text(), text()) },
                { listOf(time(), text(), time()) },
                { listOf(time(), text(), time(), time()) },
                { listOf(time(), text(), time(), time(), text()) },
                { listOf(text()) },
            )
            repeat(300) { round ->
                val tokens: List<Int> = histories[round % histories.size]()
                // Now and then a time mark, the end or a text token is far the largest, and now and then the values are equal.
                val logits = FloatArray(vocab.vocabulary) { if (round % 7 == 0) 0f else random.nextGaussian().toFloat() }
                when (round % 5) {
                    0 -> logits[time()] += 12f
                    1 -> logits[vocab.end] += 12f
                    2 -> logits[text()] += 12f
                    3 -> for (i in vocab.firstTime until vocab.vocabulary) logits[i] -= 6f
                }
                val plain = logits.copyOf().also { PlainRules.apply(it, tokens, vocab) }
                assertEquals("round $round, after $tokens", best(plain), TimestampRules.next(logits.copyOf(), tokens, vocab))
            }
        }
    }

    @Test
    fun withNothingAllowedTheQuickFormGivesTheFirstToken() {
        val vocab = Tokens.ENGLISH
        val logits = FloatArray(vocab.vocabulary) { Float.NEGATIVE_INFINITY }
        assertEquals(0, TimestampRules.next(logits, listOf(vocab.firstTime, 300), vocab))
    }

    private fun logits(vararg high: Pair<Int, Float>) =
        FloatArray(Tokens.ENGLISH.vocabulary).also { l -> high.forEach { (i, v) -> l[i] = v } }

    private fun best(l: FloatArray) = l.indices.maxBy { l[it] }

    @Test
    fun theFirstTokenIsAnEarlyTimeMark() {
        val l = logits(100 to 9f, Tokens.ENGLISH.firstTime + 10 to 5f, Tokens.ENGLISH.firstTime + 500 to 8f)
        assertEquals(Tokens.ENGLISH.firstTime + 10, TimestampRules.next(l, emptyList()))
    }

    @Test
    fun afterTextAndATimeMarkComesAnotherTimeMark() {
        val l = logits(100 to 9f, Tokens.ENGLISH.firstTime + 40 to 5f)
        assertEquals(
            Tokens.ENGLISH.firstTime + 40,
            TimestampRules.next(
                l,
                listOf(
                    Tokens.ENGLISH.firstTime,
                    100,
                    Tokens.ENGLISH.firstTime + 40
                )
            )
        )
    }

    @Test
    fun afterTwoTimeMarksComesTextAndTimeNeverGoesBack() {
        val l = logits(Tokens.ENGLISH.firstTime + 5 to 9f, 100 to 1f)
        val closed = listOf(Tokens.ENGLISH.firstTime, 100, Tokens.ENGLISH.firstTime + 40, Tokens.ENGLISH.firstTime + 40)
        assertEquals(100, TimestampRules.next(l, closed))
        val back = logits(Tokens.ENGLISH.firstTime + 5 to 9f, Tokens.ENGLISH.firstTime + 60 to 1f)
        assertEquals(
            Tokens.ENGLISH.firstTime + 60,
            TimestampRules.next(
                back,
                listOf(
                    Tokens.ENGLISH.firstTime,
                    100,
                    Tokens.ENGLISH.firstTime + 40
                )
            )
        )
    }
}

class WhisperTextTest {
    @Test
    fun readsByteLevelPieces() {
        // "Ġ" is how the word list writes a space; "Ã©" is the two bytes of "é".
        val text = WhisperText(mapOf("Hello" to 1, "Ġcaf" to 2, "Ã©" to 3, "!" to 4))
        assertEquals("Hello café!", text.text(listOf(1, 2, 3, 4, Tokens.ENGLISH.firstTime)))
    }
}

class WhisperLoopTest {
    /** Gives a fixed list of tokens for each window, after the start token. */
    private class FakeModel(private val windows: List<List<Int>>) : WhisperModel {
        var started = 0

        override fun start(features: FloatArray): WhisperModel.Decoding {
            val tokens = windows[started++] + Tokens.ENGLISH.end
            return object : WhisperModel.Decoding {
                var i = 0

                override fun next(token: Int): FloatArray = FloatArray(Tokens.ENGLISH.vocabulary).also { it[tokens[i++]] = 100f }

                override fun close() = Unit
            }
        }
    }

    // Numbers that are not on Whisper's list of tokens never to give.
    private val text = WhisperText(mapOf("Hi" to 100, "Ġthere" to 101, "Bye" to 102))

    private fun time(seconds: Double) = Tokens.ENGLISH.firstTime + (seconds / Tokens.SECONDS_PER_TIME).toInt()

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

    /**
     * Words with no closing time mark are the window's last cue, to its end, when the next window starts after it
     * (the owner, 2026-12-15: before, the phone's transcript lost these 30 s).
     */
    @Test
    fun wordsWithNoClosingMarkAreNotLost() {
        val model = FakeModel(
            listOf(
                // Text from 1 s with no closing mark: the decoder ended.
                listOf(time(1.0), 100, 101),
                listOf(time(0.0), 102, time(5.0)),
            ),
        )
        val cues = Whisper(model, text).transcribe(FloatArray(LogMel.RATE * 40), startMs = 0)
        assertEquals(listOf("Hi there", "Bye"), cues.map { it.text })
        assertEquals(listOf(1_000L to 30_000L, 30_000L to 35_000L), cues.map { it.startMs to it.endMs })
    }
}

class HalfTest {
    @Test
    fun halvesKeepTheValuesThatWhisperUses() {
        // Values from numpy's float16: 1.0 is 0x3C00, -100 is 0xD640, 65504 is the largest, 2^-24 the smallest.
        assertEquals(0x3C00.toShort(), Half.fromFloat(1f))
        assertEquals(0xD640.toShort(), Half.fromFloat(-100f))
        assertEquals(0x7BFF.toShort(), Half.fromFloat(65504f))
        assertEquals(0x0001.toShort(), Half.fromFloat(5.9604645e-8f))
        assertEquals(0x7C00.toShort(), Half.fromFloat(1e6f))
        for (f in listOf(0f, 1f, -2.5f, 0.333f, 1234.5f, -100f, 6.1e-5f)) {
            val back = Half.toFloat(Half.fromFloat(f))
            assertEquals(f, back, kotlin.math.abs(f) / 1000 + 1e-7f)
        }
    }

    @Test
    fun manyHalvesAtOnceAreTheSameAsOneByOne() {
        val halves = ShortArray(1 shl 16) { it.toShort() }
        val floats = FloatArray(halves.size)
        Half.toFloats(halves, floats)
        // The bits, so that infinity and NaN count too.
        for (i in halves.indices) assertEquals(Half.toFloat(halves[i]).toRawBits(), floats[i].toRawBits())
        assertEquals(-100f, floats[0xD640])
    }

    @Test
    fun aMultilingualModelStartsWithItsPromptAndStopsWithinItsSteps() {
        // A model like Qualcomm's: multilingual numbers, and few steps. It says "Hi" forever after its prompt.
        val n = Tokens.MULTILINGUAL
        val seen = mutableListOf<Int>()
        val model = object : WhisperModel {
            override val tokens = n
            override val maxSteps = 10

            override fun start(features: FloatArray) = object : WhisperModel.Decoding {
                var step = 0

                override fun next(token: Int): FloatArray {
                    seen += token
                    step++
                    check(step <= maxSteps)
                    return FloatArray(n.vocabulary).also { it[if (step == n.prompt.size) n.firstTime else 100] = 100f }
                }

                override fun close() = Unit
            }
        }
        Whisper(model, WhisperText(mapOf("Hi" to 100), n)).transcribe(FloatArray(LogMel.RATE * 10), startMs = 0)
        assertEquals(n.prompt, seen.take(3))
        // The prompt's 3 steps, then 7 tokens at most: the 7th one's own step is not run, as nothing reads it.
        assertEquals(9, seen.size)
    }
}
