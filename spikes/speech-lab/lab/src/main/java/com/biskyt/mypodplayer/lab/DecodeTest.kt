package com.biskyt.mypodplayer.lab

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.PowerManager
import com.biskyt.mypodplayer.core.ads.Resampler
import com.biskyt.mypodplayer.core.whisper.LogMel
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The decode test, part 2 (2026-12-24). Part 1 showed that the phone's decoder costs about 1 ms of the app's own
 * processor time for each MP3 frame (26 ms of sound), whatever is done with its output: about 23 times real time.
 * This part tries two ways to pay that cost less often, on the first 10 minutes of one episode, with the screen off:
 * 1. Many MP3 frames in each buffer that goes to the phone's decoder.
 * 2. A decoder inside the app (minimp3), with no call to the phone's decoder.
 * Each way gives the sound as the app needs it (mono, 16 kHz). The number of samples and their sum show whether a way
 * gives the same sound as the app's way.
 */
class DecodeTest(private val context: Context, private val measure: Measure, private val line: (String) -> Unit) {
    private class Sound(val codec: String, val inputs: Int, val outputs: Int) {
        var samples = 0L
        var sum = 0L

        fun add(pcm: ShortArray, count: Int) {
            samples += count
            for (i in 0 until count) sum += abs(pcm[i].toInt())
        }

        override fun toString() = "$codec, $inputs buffers in, $outputs out, $samples samples, sum $sum"
    }

    fun run(file: File) {
        line("File: ${file.length() shr 20} MB. Each way decodes the first ${SPAN_MS / 60_000} minutes to mono at 16 kHz.")
        waitForScreenOff()
        val google = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { !it.isEncoder && it.name == GOOGLE_MP3 }?.name
        line("Android's own MP3 decoder ($GOOGLE_MP3) is ${if (google == null) "NOT on this phone" else "on this phone"}.")
        step("As the app now: 1 frame in each buffer") { system(file, null, 1) }
        if (google != null) step("Android's own decoder by name, 1 frame in each buffer") { system(file, google, 1) }
        for (frames in listOf(4, 16, 64, 1000)) {
            step("The phone's usual decoder, up to $frames frames in each buffer") { system(file, null, frames) }
            if (google != null) step("Android's own decoder, up to $frames frames in each buffer") { system(file, google, frames) }
        }
        step("A decoder inside the app (minimp3)") {
            val sound = Sound("minimp3", 0, 0)
            val samples = Mp3.decode(file.path, SPAN_MS, LogMel.RATE) { pcm, count -> sound.add(pcm, count) }
            check(samples == sound.samples) { "The decoder gave $samples samples, and the app got ${sound.samples}" }
            sound
        }
        step("As the app now, again (to see if the phone's speed changed during the test)") { system(file, null, 1) }
    }

    private fun step(name: String, block: () -> Sound) {
        val result = runCatching { measure.run(block) }
        line(result.fold({ (sound, cost) -> "Step $name: $cost ($sound)" }, { "Step $name: FAILED: ${it.javaClass.simpleName}: ${it.message}" }))
    }

    /** A scan runs with the screen off, when the phone gives the app its slower cores: the test waits for that state. */
    private fun waitForScreenOff() {
        val power = context.getSystemService(PowerManager::class.java)
        if (power.isInteractive) line("TURN THE SCREEN OFF NOW: the test starts when it is off (or after 2 minutes).")
        val end = System.currentTimeMillis() + SCREEN_WAIT_MS
        while (power.isInteractive && System.currentTimeMillis() < end) Thread.sleep(SCREEN_POLL_MS)
        // A moment for the phone to settle after the screen goes off.
        Thread.sleep(SETTLE_MS)
        line("The screen is ${if (power.isInteractive) "ON (the wait ended)" else "off"}: the test starts.")
    }

    /**
     * The first [SPAN_MS] of [file] through the phone's decoder ([codecName], or the phone's choice for the file's
     * type), with up to [frames] MP3 frames in each input buffer.
     */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    private fun system(file: File, codecName: String?, frames: Int): Sound {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        if (frames > 1) format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BIG_INPUT)
        val codec = if (codecName != null) MediaCodec.createByCodecName(codecName) else MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        val toUs = SPAN_MS * 1000
        var inputs = 0
        var outputs = 0
        val sound = Sound(codec.name, 0, 0)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var resampler: Resampler? = null
            var shorts = ShortArray(0)
            while (true) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)!!
                        val timeUs = extractor.sampleTime
                        var size = 0
                        var taken = 0
                        // Whole frames, one after another, while they fit in the buffer.
                        while (taken < frames && extractor.sampleTime in 0..toUs && size + extractor.sampleSize <= buffer.capacity()) {
                            val n = extractor.readSampleData(buffer, size)
                            if (n < 0) break
                            size += n
                            taken++
                            extractor.advance()
                        }
                        if (taken == 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, timeUs, 0)
                            inputs++
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    resampler = null
                } else if (outIndex >= 0) {
                    if (info.size > 0) {
                        outputs++
                        val count = info.size / 2
                        if (shorts.size < count) shorts = ShortArray(count)
                        val buffer = codec.getOutputBuffer(outIndex)!!
                        buffer.position(info.offset)
                        buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts, 0, count)
                        val r = resampler ?: Resampler(rate, channels, LogMel.RATE).also { resampler = it }
                        r.add(shorts, count / channels, sound::add)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
        }
        return Sound(sound.codec, inputs, outputs).also {
            it.samples = sound.samples
            it.sum = sound.sum
        }
    }

    private companion object {
        const val SPAN_MS = 10 * 60_000L
        const val TIMEOUT_US = 10_000L
        const val GOOGLE_MP3 = "c2.android.mp3.decoder"
        const val BIG_INPUT = 1 shl 18
        const val SCREEN_WAIT_MS = 120_000L
        const val SCREEN_POLL_MS = 500L
        const val SETTLE_MS = 5_000L
    }
}
