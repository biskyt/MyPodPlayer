package com.biskyt.mypodplayer.core.ads

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp3CompareTest {
    /** One MPEG-1 layer III frame, 128 kbit/s at 44.1 kHz (417 bytes), with bytes from [seed]. */
    private fun frame(seed: Int): ByteArray {
        val bytes = Random(seed).nextBytes(417)
        bytes[0] = 0xff.toByte()
        bytes[1] = 0xfb.toByte()
        bytes[2] = 0x90.toByte()
        bytes[3] = 0x64
        return bytes
    }

    private fun part(from: Int, count: Int) = (from until from + count).map(::frame)

    private fun file(vararg parts: List<ByteArray>, tag: ByteArray = ByteArray(0)): ByteArray =
        parts.toList().flatten().fold(tag) { acc, f -> acc + f }

    /** About 2 minutes each: the show's own parts are longer than one advert. */
    private val content1 = part(10_000, 5_000)
    private val content2 = part(50_000, 5_000)

    private fun id3(size: Int) = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 0, size.toByte()) +
        ByteArray(size)

    @Test
    fun readsFramesAfterATag() {
        val frames = Mp3Frames.read(file(content1, tag = id3(50)))
        assertEquals(5_000, frames.size)
        // 5000 frames of 1152 samples at 44.1 kHz.
        assertEquals(130_612L, frames.endUs / 1000)
    }

    @Test
    fun readsALongFileWithABigTagInParts() {
        val size = 1_500_000
        val syncsafe =
            byteArrayOf(
                (size shr 21 and 0x7f).toByte(),
                (size shr 14 and 0x7f).toByte(),
                (size shr 7 and 0x7f).toByte(),
                (
                    size and
                        0x7f
                    ).toByte()
            )
        val tag = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0) + syncsafe + ByteArray(size)
        val frames = Mp3Frames.read(file(part(0, 6_000), tag = tag).inputStream())
        assertEquals(6_000, frames.size)
        assertEquals(Mp3Frames.read(file(part(0, 6_000))).hashes.toList(), frames.hashes.toList())
    }

    @Test
    fun findsTheAdvertsThatDiffer() {
        val first = Mp3Frames.read(file(part(90_000, 300), content1, part(91_000, 400), content2, tag = id3(30)))
        val second = Mp3Frames.read(file(part(92_000, 250), content1, part(93_000, 300), content2, tag = id3(80)))
        val ads = Compare.mp3(first, second, secondFromStart = true, secondToEnd = true)
        assertEquals(2, ads.size)
        assertEquals(0L, ads[0].startMs)
        assertEquals(first.timeMs(300), ads[0].endMs)
        assertEquals(first.timeMs(5_300), ads[1].startMs)
        assertEquals(first.timeMs(5_700), ads[1].endMs)
    }

    @Test
    fun findsTheSameAdvertsInAnotherOrder() {
        // Real downloads from one host had the same five adverts at the start, in another order each time.
        val ads = List(4) { part(90_000 + it * 1_000, 1_100 + it * 50) }
        val first = Mp3Frames.read(file(ads[0], ads[1], ads[2], ads[3], content1, content2))
        val second = Mp3Frames.read(file(ads[2], ads[0], ads[3], ads[1], content1, content2))
        val found = Compare.mp3(first, second, secondFromStart = true, secondToEnd = true)
        assertEquals(listOf(0L to first.timeMs(ads.sumOf { it.size })), found.map { it.startMs to it.endMs })
    }

    @Test
    fun aColdOpenBeforeTheAdvertsIsTheShow() {
        val open = part(70_000, 1_500)
        val first = Mp3Frames.read(file(open, part(90_000, 1_200), content1))
        val second = Mp3Frames.read(file(open, part(92_000, 900), content1))
        val found = Compare.mp3(first, second, secondFromStart = true, secondToEnd = true)
        assertEquals(listOf(first.timeMs(1_500) to first.timeMs(2_700)), found.map { it.startMs to it.endMs })
    }

    @Test
    fun aRangeOfTheStartSaysNothingAboutWhatComesAfterIt() {
        val first = Mp3Frames.read(file(part(90_000, 300), content1, part(91_000, 400), content2))
        // The second download is only its first 4000 frames: its advert, then most of content1.
        val second = Mp3Frames.read(file(part(92_000, 250), content1).copyOfRange(0, 4_000 * 417 + 100))
        val ads = Compare.mp3(first, second, secondFromStart = true, secondToEnd = false)
        assertEquals(listOf(0L to first.timeMs(300)), ads.map { it.startMs to it.endMs })
    }

    @Test
    fun aRangeOfTheEndFindsAPostRoll() {
        val first = Mp3Frames.read(file(content1, content2, part(91_000, 400)))
        // A range that starts part-way into a frame: the reader finds the next frame.
        val whole = file(content1, content2, part(95_000, 300))
        val second = Mp3Frames.read(whole.copyOfRange(whole.size - 4_000 * 417 - 123, whole.size))
        val ads = Compare.mp3(first, second, secondFromStart = false, secondToEnd = true)
        assertEquals(listOf(first.timeMs(10_000) to first.timeMs(10_400)), ads.map { it.startMs to it.endMs })
    }

    @Test
    fun theSameFileTwiceHasNoAdverts() {
        val f = Mp3Frames.read(file(content1, content2))
        assertTrue(Compare.mp3(f, f, secondFromStart = true, secondToEnd = true).isEmpty())
    }
}
