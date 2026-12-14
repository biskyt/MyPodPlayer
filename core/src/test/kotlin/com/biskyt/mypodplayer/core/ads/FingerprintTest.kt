package com.biskyt.mypodplayer.core.ads

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerprintTest {
    private val rate = Fingerprint.SAMPLE_RATE

    /** Sound like music: a few notes that change every 150 to 400 ms, from [seed]. */
    private fun sound(seed: Int, seconds: Double): ShortArray {
        val random = Random(seed)
        val out = ShortArray((seconds * rate).toInt())
        var i = 0
        while (i < out.size) {
            val length = random.nextInt(rate * 15 / 100, rate * 40 / 100)
            val notes = List(3) { 300.0 + random.nextDouble() * 1700 }
            val loud = List(3) { 2000 + random.nextDouble() * 6000 }
            for (k in 0 until length) {
                if (i + k >= out.size) break
                val t = (i + k).toDouble() / rate
                var v = 0.0
                for (n in 0 until 3) v += loud[n] * sin(2 * PI * notes[n] * t)
                out[i + k] = v.toInt().coerceIn(-32000, 32000).toShort()
            }
            i += length
        }
        return out
    }

    private fun join(vararg parts: ShortArray) = parts.fold(ShortArray(0)) { a, b -> a + b }

    private fun near(expectedMs: Long, actualMs: Long, slackMs: Long = 600) =
        assertTrue("expected about $expectedMs, was $actualMs", abs(expectedMs - actualMs) <= slackMs)

    @Test
    fun findsInsertedAdvertsInDecodedAudio() {
        val content1 = sound(1, 100.0)
        val content2 = sound(2, 100.0)
        // Lengths that are not whole hops, as real adverts are.
        val first = join(sound(10, 15.013), content1, sound(11, 30.007), content2)
        val second = join(sound(12, 20.031), content1, sound(13, 25.019), content2)
        val ads = Compare.fingerprints(Fingerprint.of(first), Fingerprint.of(second), secondFromStart = true, secondToEnd = true)
        assertEquals(2, ads.size)
        near(0, ads[0].startMs)
        near(15_013, ads[0].endMs)
        near(115_013, ads[1].startMs)
        near(145_020, ads[1].endMs)
    }

    @Test
    fun learnsAnIntroAndFindsItInANewEpisode() {
        val theme = sound(50, 12.0)
        val outroTheme = sound(51, 8.0)
        val startA = Fingerprint.of(join(sound(60, 3.3), theme, sound(61, 60.0)))
        val startB = Fingerprint.of(join(sound(70, 9.1), theme, sound(71, 60.0)))
        val endA = Fingerprint.of(join(sound(62, 60.0), outroTheme))
        val endB = Fingerprint.of(join(sound(72, 61.7), outroTheme, sound(73, 2.0)))
        val clips = Repeated.learn(startA, startB, endA, endB)
        assertEquals(listOf(SegmentKind.INTRO, SegmentKind.OUTRO), clips.map { it.kind })

        val episode = Fingerprint.of(join(sound(80, 30.4), theme, sound(81, 90.0)))
        val found = Repeated.findClips(episode, clips)
        assertEquals(1, found.size)
        assertEquals(SegmentKind.INTRO, found[0].kind)
        near(30_400, found[0].startMs, 1_000)
        near(42_400, found[0].endMs, 1_000)
    }

    @Test
    fun builderInPartsGivesTheSameValues() {
        val pcm = sound(5, 10.0)
        val builder = Fingerprint.Builder()
        pcm.toList().chunked(777).forEach { builder.add(it.toShortArray(), it.size) }
        assertTrue(Fingerprint.of(pcm).values.contentEquals(builder.build().values))
    }
}
