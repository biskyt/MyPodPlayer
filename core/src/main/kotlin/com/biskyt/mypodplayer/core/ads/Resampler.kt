package com.biskyt.mypodplayer.core.ads

/**
 * Turns decoded 16-bit PCM (any channels, any rate) into mono at a lower rate, in parts. Each output sample is the
 * mean of the input samples in its time, which also removes most sound above the new rate's limit.
 */
class Resampler(private val inRate: Int, private val channels: Int, private val outRate: Int) {
    private var sum = 0L
    private var count = 0
    private var position = 0.0
    private val step = inRate.toDouble() / outRate

    init {
        require(inRate >= outRate && channels >= 1) { "Can only make the rate lower: $inRate to $outRate" }
    }

    private var out = ShortArray(0)

    /**
     * Takes [frames] input frames (each with all channels) from [pcm], and gives the output samples to [onPcm]. The
     * array is used again at the next call, so [onPcm] must copy what it keeps.
     */
    fun add(pcm: ShortArray, frames: Int, onPcm: (ShortArray, Int) -> Unit) {
        val needed = (frames / step).toInt() + 2
        if (out.size < needed) out = ShortArray(needed)
        var n = 0
        for (f in 0 until frames) {
            var mono = 0
            for (c in 0 until channels) mono += pcm[f * channels + c]
            sum += mono / channels
            count++
            position += 1.0
            if (position >= step) {
                position -= step
                out[n++] = (sum / count).toInt().toShort()
                sum = 0
                count = 0
            }
        }
        if (n > 0) onPcm(out, n)
    }
}
