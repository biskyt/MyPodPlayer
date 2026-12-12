package com.biskyt.mypodplayer.lab

import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Finds the audio that plays in two episodes: jingles, intros and adverts that come again. Each 32 ms gets a 32-bit
 * print of how the energy changes across 33 bands (300 to 2000 Hz). Prints that agree vote for a time difference
 * between the episodes, and a run of near prints at one difference is a repeat. No AI.
 */
object Repeats {
    class Repeat(val a: Segment, val bStartMs: Long)

    fun find(a: FloatArray, b: FloatArray): List<Repeat> {
        val pa = prints(a)
        val pb = prints(b)
        val where = HashMap<Int, MutableList<Int>>()
        pb.forEachIndexed { i, p -> where.getOrPut(p) { mutableListOf() } += i }
        val votes = HashMap<Int, Int>()
        pa.forEachIndexed { i, p ->
            val hits = where[p] ?: return@forEachIndexed
            if (hits.size > COMMON) return@forEachIndexed
            hits.forEach { j -> votes.merge(j - i, 1, Int::plus) }
        }
        val found = mutableListOf<Repeat>()
        for ((shift, _) in votes.entries.filter { it.value >= MIN_VOTES }.sortedByDescending { it.value }.take(TOP)) {
            var start = -1
            for (i in 0..pa.size) {
                val near = i < pa.size && near(pa, pb, i, shift)
                if (near && start < 0) start = i
                if (!near && start >= 0) {
                    if (i - start >= MIN_FRAMES && found.none { overlaps(it.a, start, i) }) {
                        found += Repeat(Segment(start * HOP_MS, i * HOP_MS, SegmentKind.AD, SegmentSource.REPEATED, 0.5f), (start + shift) * HOP_MS)
                    }
                    start = -1
                }
            }
        }
        return found.sortedBy { it.a.startMs }
    }

    private fun overlaps(s: Segment, from: Int, to: Int) = from * HOP_MS < s.endMs && to * HOP_MS > s.startMs

    /** The share of different bits over about 2 s around frame [i] is low. */
    private fun near(pa: IntArray, pb: IntArray, i: Int, shift: Int): Boolean {
        var bits = 0
        var n = 0
        for (k in i - SPAN until i + SPAN) {
            val j = k + shift
            if (k < 0 || k >= pa.size || j < 0 || j >= pb.size) continue
            bits += Integer.bitCount(pa[k] xor pb[j])
            n++
        }
        return n > SPAN && bits.toFloat() / (n * 32) < MAX_BER
    }

    private fun prints(pcm16k: FloatArray): IntArray {
        val pcm = FloatArray(pcm16k.size / 2) { (pcm16k[2 * it] + pcm16k[2 * it + 1]) / 2 }
        val edges = IntArray(BANDS + 1) { k -> (LOW * (HIGH / LOW).pow(k / BANDS.toDouble()) * FFT / RATE).toInt() }
        val window = FloatArray(FFT) { (0.5 - 0.5 * cos(2 * Math.PI * it / FFT)).toFloat() }
        val frames = ((pcm.size - FFT) / HOP).coerceAtLeast(0)
        val out = IntArray(frames)
        val re = FloatArray(FFT)
        val im = FloatArray(FFT)
        var prev = FloatArray(BANDS)
        for (f in 0 until frames) {
            for (i in 0 until FFT) {
                re[i] = pcm[f * HOP + i] * window[i]
                im[i] = 0f
            }
            fft(re, im)
            val e = FloatArray(BANDS) { band ->
                var sum = 1e-9f
                for (bin in edges[band] until edges[band + 1]) sum += re[bin] * re[bin] + im[bin] * im[bin]
                ln(sum)
            }
            var bits = 0
            for (m in 0 until BANDS - 1) if (e[m] - e[m + 1] - (prev[m] - prev[m + 1]) > 0) bits = bits or (1 shl m)
            out[f] = bits
            prev = e
        }
        return out
    }

    private fun fft(re: FloatArray, im: FloatArray) {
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
            val step = n / len
            for (i in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val c = COS[k * step]
                    val s = SIN[k * step]
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
            }
            len = len shl 1
        }
    }

    private val COS = FloatArray(FFT / 2) { cos(-2 * Math.PI * it / FFT).toFloat() }
    private val SIN = FloatArray(FFT / 2) { sin(-2 * Math.PI * it / FFT).toFloat() }
    private const val RATE = 8000
    private const val FFT = 2048
    private const val HOP = 256
    private const val HOP_MS = 32L
    private const val BANDS = 33
    private const val LOW = 300.0
    private const val HIGH = 2000.0
    private const val COMMON = 50
    private const val MIN_VOTES = 15
    private const val TOP = 20
    private const val SPAN = 32
    private const val MAX_BER = 0.3f
    private const val MIN_FRAMES = 94 // 3 s
}
