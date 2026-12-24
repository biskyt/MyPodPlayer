package com.biskyt.mypodplayer.lab

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import com.biskyt.mypodplayer.core.ads.Resampler
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.TimestampRules
import com.biskyt.mypodplayer.core.whisper.Tokens
import java.io.File
import java.nio.ByteOrder

/**
 * The decode test (2026-12-24): the scan test showed that the decode of the sound is more than half of a scan's time
 * (about 19 times real time). This test finds which part of the decode takes the time, on the first 10 minutes of one
 * episode: the read of the file's frames alone, the phone's decoder with its output not read, with its output copied,
 * and with the change to 16 kHz as the app does it. Each way runs with the thread's usual priority and with a high one.
 * Then Whisper's features and rules alone, which were as slow as its decoder.
 */
class DecodeTest(private val measure: Measure, private val line: (String) -> Unit) {
    private enum class Way(val text: String) {
        FRAMES("the file's frames only, no decoder"),
        DECODER("the decoder, output not read"),
        COPY("the decoder, output copied"),
        RESAMPLE("the decoder, output copied and changed to 16 kHz (as the app)"),
    }

    fun run(file: File) {
        line("File: ${file.length() shr 20} MB. Each way decodes the first ${SPAN_MS / 60_000} minutes.")
        for (priority in listOf(Process.THREAD_PRIORITY_DEFAULT, Process.THREAD_PRIORITY_URGENT_AUDIO)) {
            val before = Process.getThreadPriority(Process.myTid())
            Process.setThreadPriority(priority)
            line("Thread priority $priority (0 is the usual one, -19 is as an audio thread):")
            for (way in Way.entries) {
                val (count, cost) = measure.run { decode(file, way) }
                line("  Step ${way.text}: $cost ($count buffers)")
            }
            Process.setThreadPriority(before)
        }
        val pcm = FloatArray(LogMel.SAMPLES) { (Math.sin(it * 0.05) * 0.3).toFloat() }
        val (_, features) = measure.run { repeat(WINDOWS) { LogMel.of(pcm) } }
        line("Step Whisper's features, $WINDOWS windows of 30 s: $features")
        val tokens = Tokens.MULTILINGUAL
        val logits = FloatArray(tokens.vocabulary) { (it % 97) / 10f }
        val (_, rules) = measure.run { repeat(RULE_STEPS) { TimestampRules.apply(logits.copyOf(), listOf(tokens.firstTime, 300, 400), tokens) } }
        line("Step Whisper's rules, $RULE_STEPS decoder steps: $rules")
    }

    /** One pass over the first [SPAN_MS] of [file]. Gives the number of buffers. */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    private fun decode(file: File, way: Way): Int {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val toUs = SPAN_MS * 1000
        var buffers = 0
        if (way == Way.FRAMES) {
            val buffer = java.nio.ByteBuffer.allocateDirect(1 shl 16)
            while (extractor.readSampleData(buffer, 0) >= 0 && extractor.sampleTime <= toUs) {
                buffers++
                extractor.advance()
            }
            extractor.release()
            return buffers
        }
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var resampler: Resampler? = null
        var shorts = ShortArray(0)
        var samples = 0L
        while (true) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(inIndex)!!, 0)
                    if (size < 0 || extractor.sampleTime > toUs) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else if (outIndex >= 0) {
                buffers++
                if (way != Way.DECODER && info.size > 0) {
                    val count = info.size / 2
                    if (shorts.size < count) shorts = ShortArray(count)
                    val buffer = codec.getOutputBuffer(outIndex)!!
                    buffer.position(info.offset)
                    buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts, 0, count)
                    if (way == Way.RESAMPLE) {
                        val r = resampler ?: Resampler(rate, channels, LogMel.RATE).also { resampler = it }
                        r.add(shorts, count / channels) { _, n -> samples += n }
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        runCatching { codec.stop() }
        codec.release()
        extractor.release()
        return buffers
    }

    private companion object {
        const val SPAN_MS = 10 * 60_000L
        const val TIMEOUT_US = 10_000L
        const val WINDOWS = 20
        const val RULE_STEPS = 2_000
    }
}
