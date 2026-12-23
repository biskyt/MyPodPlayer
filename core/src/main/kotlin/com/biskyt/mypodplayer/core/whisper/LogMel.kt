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

    /** The features of [pcm] (at most [SAMPLES] values from -1 to 1; a shorter piece is padded with silence), [BANDS] rows of [FRAMES]. */
    fun of(pcm: FloatArray): FloatArray {
        val audio = FloatArray(SAMPLES).also { pcm.copyInto(it, 0, 0, min(pcm.size, SAMPLES)) }
        val out = FloatArray(BANDS * FRAMES)
        // Its own arrays for each call, so that two calls at once do not share them.
        val spectrum = RealSpectrum(N_FFT)
        val windowed = DoubleArray(N_FFT)
        val power = DoubleArray(BINS)
        var peak = Double.NEGATIVE_INFINITY
        for (frame in 0 until FRAMES) {
            val start = frame * HOP - N_FFT / 2
            if (start >= 0 && start + N_FFT <= SAMPLES) {
                for (k in 0 until N_FFT) windowed[k] = audio[start + k] * window[k]
            } else {
                // Only the first and last frames reach past the audio's ends.
                for (k in 0 until N_FFT) windowed[k] = reflect(audio, start + k) * window[k]
            }
            spectrum.power(windowed, power)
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

/**
 * The power of each frequency of real values, from 0 to half the rate: [size] values give [size] / 2 + 1 powers.
 * The values go in pairs through a transform of half the size (the even ones as the real parts, the odd ones as the
 * imaginary parts), which is less than half the work of a transform of all of them. [size] must be even.
 */
class RealSpectrum(private val size: Int) {
    private val half = size / 2
    private val fft = MixedFft(half)
    private val re = DoubleArray(half)
    private val im = DoubleArray(half)
    private val cosT = DoubleArray(half + 1) { cos(-2 * PI * it / size) }
    private val sinT = DoubleArray(half + 1) { sin(-2 * PI * it / size) }

    init {
        require(size % 2 == 0) { "The size must be even: $size" }
    }

    fun power(values: DoubleArray, out: DoubleArray) {
        for (i in 0 until half) {
            re[i] = values[2 * i]
            im[i] = values[2 * i + 1]
        }
        fft.transform(re, im)
        for (k in 0..half) {
            val a = if (k == half) 0 else k
            val b = if (k == 0) 0 else half - k
            // The transforms of the even values (e) and of the odd ones (o), from the joined transform.
            val er = (re[a] + re[b]) / 2
            val ei = (im[a] - im[b]) / 2
            val or = (im[a] + im[b]) / 2
            val oi = (re[b] - re[a]) / 2
            val xr = er + cosT[k] * or - sinT[k] * oi
            val xi = ei + cosT[k] * oi + sinT[k] * or
            out[k] = xr * xr + xi * xi
        }
    }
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
            val first = offset + k * p * stride
            for (q in 0 until p) {
                val turn = k + q * m
                // The first sub-transform's value has no turn (w^0 is 1).
                var sr = re[first]
                var si = im[first]
                // r * turn, kept below size by a subtraction: it grows by turn (less than size) at each r.
                var t = 0
                for (r in 1 until p) {
                    t += turn
                    if (t >= size) t -= size
                    val idx = first + r * stride
                    val c = cosT[t * twiddleStep]
                    val s = sinT[t * twiddleStep]
                    sr += re[idx] * c - im[idx] * s
                    si += re[idx] * s + im[idx] * c
                }
                wRe[turn] = sr
                wIm[turn] = si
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
