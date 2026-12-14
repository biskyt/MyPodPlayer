package com.biskyt.mypodplayer.core.whisper

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Whisper's input: the log-mel spectrogram of 30 s of mono audio at 16 kHz, 80 mel bands by 3000 frames of 10 ms.
 * It is the same as Whisper's own (and the Hugging Face feature extractor): a 400-point periodic Hann window, a hop
 * of 160, Slaney mel filters, log10, at most 8 below the peak, then scaled to about -1 to 1.
 */
object LogMel {
    const val RATE = 16_000
    const val SAMPLES = 30 * RATE
    const val BANDS = 80
    const val FRAMES = 3000
    private const val N_FFT = 400
    private const val HOP = 160
    private const val BINS = N_FFT / 2 + 1

    // The mel scale's constants come first: the filters below are made with them when the object starts.
    private const val F_SP = 200.0 / 3
    private const val MIN_LOG_HZ = 1000.0
    private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
    private val logStep = ln(6.4) / 27

    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2 * PI * it / N_FFT) }
    val filters: Array<DoubleArray> = melFilters()

    /** Each filter's bins that are not 0 (a few of the 201): the sum reads only these. */
    private val firstBin = IntArray(BANDS) { m -> filters[m].indexOfFirst { it != 0.0 }.coerceAtLeast(0) }
    private val endBin = IntArray(BANDS) { m -> filters[m].indexOfLast { it != 0.0 } + 1 }
    private val fft = MixedFft(N_FFT)

    /** The features of [pcm] (at most [SAMPLES] values from -1 to 1; a shorter piece is padded with silence), [BANDS] rows of [FRAMES]. */
    fun of(pcm: FloatArray): FloatArray {
        val audio = FloatArray(SAMPLES).also { pcm.copyInto(it, 0, 0, min(pcm.size, SAMPLES)) }
        val out = FloatArray(BANDS * FRAMES)
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        val power = DoubleArray(BINS)
        var peak = Double.NEGATIVE_INFINITY
        for (frame in 0 until FRAMES) {
            val start = frame * HOP - N_FFT / 2
            for (k in 0 until N_FFT) {
                re[k] = reflect(audio, start + k) * window[k]
                im[k] = 0.0
            }
            fft.transform(re, im)
            for (b in 0 until BINS) power[b] = re[b] * re[b] + im[b] * im[b]
            for (m in 0 until BANDS) {
                val f = filters[m]
                var sum = 0.0
                for (b in firstBin[m] until endBin[m]) sum += f[b] * power[b]
                val v = log10(max(sum, 1e-10))
                out[m * FRAMES + frame] = v.toFloat()
                if (v > peak) peak = v
            }
        }
        val floor = (peak - 8).toFloat()
        for (i in out.indices) out[i] = (max(out[i], floor) + 4f) / 4f
        return out
    }

    /** The sample at [i], with the audio mirrored at both ends (numpy's "reflect"), as the centred frames need. */
    private fun reflect(audio: FloatArray, i: Int): Double = when {
        i < 0 -> audio[-i].toDouble()
        i >= audio.size -> audio[2 * audio.size - 2 - i].toDouble()
        else -> audio[i].toDouble()
    }

    /** Slaney mel filters with Slaney area normalisation, as librosa makes them by default. */
    private fun melFilters(): Array<DoubleArray> {
        val fftFreqs = DoubleArray(BINS) { it * (RATE / 2.0) / (BINS - 1) }
        val lowMel = hzToMel(0.0)
        val highMel = hzToMel(RATE / 2.0)
        val melF = DoubleArray(BANDS + 2) { melToHz(lowMel + (highMel - lowMel) * it / (BANDS + 1)) }
        return Array(BANDS) { i ->
            val norm = 2.0 / (melF[i + 2] - melF[i])
            DoubleArray(BINS) { b ->
                val lower = (fftFreqs[b] - melF[i]) / (melF[i + 1] - melF[i])
                val upper = (melF[i + 2] - fftFreqs[b]) / (melF[i + 2] - melF[i + 1])
                max(0.0, min(lower, upper)) * norm
            }
        }
    }

    private fun hzToMel(hz: Double) = if (hz >= MIN_LOG_HZ) MIN_LOG_MEL + ln(hz / MIN_LOG_HZ) / logStep else hz / F_SP

    private fun melToHz(mel: Double) = if (mel >= MIN_LOG_MEL) MIN_LOG_HZ * exp(logStep * (mel - MIN_LOG_MEL)) else mel * F_SP
}

/** A fast Fourier transform for any size whose factors are small primes (Whisper's 400 is 2^4 * 5^2). */
class MixedFft(private val n: Int) {
    private val cosT = DoubleArray(n) { cos(-2 * PI * it / n) }
    private val sinT = DoubleArray(n) { sin(-2 * PI * it / n) }
    private val tmpRe = DoubleArray(n)
    private val tmpIm = DoubleArray(n)

    fun transform(re: DoubleArray, im: DoubleArray) {
        require(re.size == n && im.size == n)
        step(re, im, 0, 1, n, tmpRe, tmpIm)
    }

    /**
     * The transform of the [size] values of [re] and [im] at [offset], [offset] + [stride], …, written back over the
     * same places. Decimation in time by the smallest factor of [size].
     */
    @Suppress("LongParameterList")
    private fun step(re: DoubleArray, im: DoubleArray, offset: Int, stride: Int, size: Int, wRe: DoubleArray, wIm: DoubleArray) {
        if (size == 1) return
        val p = smallestFactor(size)
        val m = size / p
        // The p sub-transforms of length m, each over every p-th value.
        for (r in 0 until p) step(re, im, offset + r * stride, stride * p, m, wRe, wIm)
        // Join them: out[k + q*m] = sum over r of w^(r*(k+q*m)) * sub_r[k].
        val twiddleStep = n / size
        for (k in 0 until m) {
            for (q in 0 until p) {
                var sr = 0.0
                var si = 0.0
                for (r in 0 until p) {
                    val idx = offset + (r + k * p) * stride
                    val t = (r * (k + q * m) % size) * twiddleStep
                    val c = cosT[t]
                    val s = sinT[t]
                    sr += re[idx] * c - im[idx] * s
                    si += re[idx] * s + im[idx] * c
                }
                wRe[k + q * m] = sr
                wIm[k + q * m] = si
            }
        }
        for (i in 0 until size) {
            re[offset + i * stride] = wRe[i]
            im[offset + i * stride] = wIm[i]
        }
    }

    private fun smallestFactor(size: Int): Int {
        var f = 2
        while (f * f <= size) {
            if (size % f == 0) return f
            f++
        }
        return size
    }
}
