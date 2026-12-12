package com.biskyt.mypodplayer.core.ads

import java.io.InputStream

/**
 * Finds the audio frames of an MP3 file without decoding them. Each frame gets a hash of its bytes and its start
 * time. A server that puts adverts into a file joins encoded frames together, so the show's own frames are the same
 * bytes in every download. Comparing hashes is then enough to find the adverts, and it needs almost no battery.
 */
object Mp3Frames {
    class Frames(val hashes: LongArray, val startUs: LongArray, val endUs: Long) {
        val size get() = hashes.size

        fun timeMs(index: Int) = (if (index >= size) endUs else startUs[index]) / 1000
    }

    private val bitratesV1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val bitratesV1L2 = intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
    private val bitratesV2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val rates = intArrayOf(44100, 48000, 32000)

    private class Header(val length: Int, val samples: Int, val sampleRate: Int)

    /** Reads every frame in [data]. A part that is not MP3 (a tag, damage, the cut start of a range) is skipped. */
    fun read(data: ByteArray): Frames = read(data.inputStream())

    /** As [read], from a stream, so that a long file is never all in memory. */
    fun read(input: InputStream): Frames = Reader(input).run()

    /** Reads frames from a buffer that it fills again as it goes. */
    private class Reader(private val input: InputStream) {
        private val hashes = LongList()
        private val starts = LongList()
        private val buf = ByteArray(CHUNK)
        private var len = fill(input, buf, 0)
        private var eof = len < buf.size
        private var skip = Id3.tagSize(buf, len)
        private var pos = 0
        private var lastEnd = -1

        // Times come from the count of samples, so that no rounding builds up over an hour of frames.
        private var samples = 0L
        private var rate = 0
        private var baseUs = 0L

        private fun nowUs() = if (rate == 0) baseUs else baseUs + samples * 1_000_000L / rate

        fun run(): Frames {
            while (more()) {
                if (skip > 0) {
                    val take = minOf(skip, len - pos)
                    pos += take
                    skip -= take
                } else {
                    step()
                }
            }
            return Frames(hashes.toArray(), starts.toArray(), nowUs())
        }

        /** Fills the buffer when a frame's room (and the next header) is not left. False at the end of the data. */
        private fun more(): Boolean {
            if (!eof && len - pos < MAX_FRAME * 2) {
                System.arraycopy(buf, pos, buf, 0, len - pos)
                len -= pos
                if (lastEnd >= 0) lastEnd -= pos
                pos = 0
                val read = fill(input, buf, len)
                eof = read < buf.size - len
                len += read
            }
            return if (skip > 0) pos < len || !eof else pos + 4 <= len
        }

        private fun step() {
            val header = header(buf, pos)
            val fits = header != null && pos + header.length <= len
            // A frame that follows a gap must have a good frame after it: four bytes can look like a header by chance.
            val confirmed = fits && (lastEnd == pos || followedByFrame(buf, len, pos + header.length))
            if (header == null || !confirmed) {
                pos++
                return
            }
            if (header.sampleRate != rate) {
                baseUs = nowUs()
                samples = 0
                rate = header.sampleRate
            }
            hashes.add(hash(buf, pos + 4, pos + header.length))
            starts.add(nowUs())
            samples += header.samples
            pos += header.length
            lastEnd = pos
        }
    }

    private fun fill(input: InputStream, buf: ByteArray, from: Int): Int {
        var n = from
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n - from
    }

    private const val CHUNK = 1 shl 20
    private const val MAX_FRAME = 4_096

    private fun followedByFrame(data: ByteArray, len: Int, pos: Int): Boolean {
        if (pos + 4 > len) return pos == len
        return header(data, pos) != null
    }

    @Suppress("ReturnCount")
    private fun header(data: ByteArray, pos: Int): Header? {
        val b1 = data[pos].toInt() and 0xff
        val b2 = data[pos + 1].toInt() and 0xff
        val b3 = data[pos + 2].toInt() and 0xff
        if (b1 != 0xff || b2 and 0xe0 != 0xe0) return null
        val version = b2 shr 3 and 3 // 0: MPEG 2.5, 2: MPEG 2, 3: MPEG 1
        val layer = b2 shr 1 and 3 // 1: layer III, 2: layer II
        if (version == 1 || layer == 0 || layer == 3) return null
        val bitrateIndex = b3 shr 4
        val rateIndex = b3 shr 2 and 3
        if (bitrateIndex == 0 || bitrateIndex == 15 || rateIndex == 3) return null
        val padding = b3 shr 1 and 1
        val mpeg1 = version == 3
        val kbps = when {
            mpeg1 && layer == 1 -> bitratesV1L3[bitrateIndex]
            mpeg1 -> bitratesV1L2[bitrateIndex]
            else -> bitratesV2[bitrateIndex]
        }
        val sampleRate = rates[rateIndex] / if (mpeg1) {
            1
        } else if (version == 2) {
            2
        } else {
            4
        }
        val samples = if (layer == 1 && !mpeg1) 576 else 1152
        val length = samples / 8 * kbps * 1000 / sampleRate + padding
        return if (length < 24) null else Header(length, samples, sampleRate)
    }

    /** FNV-1a, 64 bits. */
    private fun hash(data: ByteArray, from: Int, to: Int): Long {
        var h = -0x340d631b7bdddcdbL
        for (i in from until to) {
            h = h xor (data[i].toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h
    }
}
