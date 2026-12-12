package com.biskyt.mypodplayer.core.ads

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * An audio fingerprint: one 32-bit value for each [HOP_MS] of sound. Each bit says whether the energy difference
 * between two neighbouring frequency bands went up or down since the last frame (the Philips method of Haitsma and
 * Kalker). The values stay the same when the sound is encoded again or played at another volume, so the same piece
 * of audio gives the same values in two episodes or two downloads.
 */
class Fingerprint(val values: IntArray) {
    val size get() = values.size

    fun timeMs(index: Int): Long = index.toLong() * HOP_MS

    companion object {
        /** The sample rate that the app gives: mono, 8000 samples a second. */
        const val SAMPLE_RATE = 8000
        const val FRAME = 2048
        const val HOP = 256
        const val HOP_MS = HOP * 1000L / SAMPLE_RATE

        private const val BANDS = 33
        private const val LOW_HZ = 300.0
        private const val HIGH_HZ = 2000.0

        /** Bits that may differ between two values of the same sound. */
        const val MAX_BIT_ERRORS = 10

        fun close(a: Int, b: Int) = Integer.bitCount(a xor b) <= MAX_BIT_ERRORS

        private val window = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1)) }

        /** The FFT bin where each band starts: log-spaced from [LOW_HZ] to [HIGH_HZ]. */
        private val bandEdges = IntArray(BANDS + 1) { b ->
            val hz = LOW_HZ * (HIGH_HZ / LOW_HZ).pow(b.toDouble() / BANDS)
            (hz * FRAME / SAMPLE_RATE).toInt()
        }

        /** Makes the fingerprint of mono PCM at [SAMPLE_RATE]. */
        fun of(pcm: ShortArray): Fingerprint = Builder().apply { add(pcm, pcm.size) }.build()
    }

    /** Makes a fingerprint from PCM given in parts, so that the app never holds a whole episode in memory. */
    class Builder {
        private val buffer = ShortArray(FRAME)
        private var filled = 0
        private val out = IntList()
        private var energy = DoubleArray(BANDS)
        private var previous = DoubleArray(BANDS)
        private var hasPrevious = false
        private val re = DoubleArray(FRAME)
        private val im = DoubleArray(FRAME)

        fun add(pcm: ShortArray, count: Int) {
            var i = 0
            while (i < count) {
                val take = minOf(FRAME - filled, count - i)
                System.arraycopy(pcm, i, buffer, filled, take)
                filled += take
                i += take
                if (filled == FRAME) {
                    frame()
                    System.arraycopy(buffer, HOP, buffer, 0, FRAME - HOP)
                    filled = FRAME - HOP
                }
            }
        }

        fun build() = Fingerprint(out.toArray())

        private fun frame() {
            for (k in 0 until FRAME) {
                re[k] = buffer[k] * window[k]
                im[k] = 0.0
            }
            Fft.transform(re, im)
            for (b in 0 until BANDS) {
                var sum = 0.0
                for (k in bandEdges[b] until maxOf(bandEdges[b + 1], bandEdges[b] + 1)) sum += re[k] * re[k] + im[k] * im[k]
                energy[b] = ln(1 + sum)
            }
            val last = previous
            if (hasPrevious) {
                var bits = 0
                for (m in 0 until BANDS - 1) {
                    val d = (energy[m] - energy[m + 1]) - (last[m] - last[m + 1])
                    if (d > 0) bits = bits or (1 shl m)
                }
                out.add(bits)
            }
            // The two arrays swap roles, so that no array is made for each frame.
            previous = energy
            energy = last
            hasPrevious = true
        }
    }
}

/** An in-place radix-2 FFT. The size must be a power of two. */
internal object Fft {
    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2 * PI / len
            val wr = cos(angle)
            val wi = sin(angle)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
