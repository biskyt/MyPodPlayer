package com.biskyt.mypodplayer.analysis

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.biskyt.mypodplayer.core.ads.Resampler
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/**
 * Decodes a part of an audio file to mono PCM at a low rate, with the phone's own decoders (they use the phone's
 * audio hardware where it has some). The PCM comes in parts through [onPcm], so a long episode is never all in memory.
 */
object AudioDecoder {
    /** The length of the file in milliseconds, or null when the file gives none. */
    fun durationMs(file: File): Long? = withExtractor(file) { extractor, track ->
        extractor.getTrackFormat(track).takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION)?.div(1000)
    }

    fun decode(file: File, fromMs: Long, toMs: Long, rate: Int, onPcm: (ShortArray, Int) -> Unit) {
        withExtractor(file) { extractor, track ->
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("No audio type")
            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                extractor.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                run(codec, extractor, fromMs * 1000, toMs * 1000, format, rate, onPcm)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongParameterList")
    private fun run(
        codec: MediaCodec,
        extractor: MediaExtractor,
        fromUs: Long,
        toUs: Long,
        format: MediaFormat,
        rate: Int,
        onPcm: (ShortArray, Int) -> Unit,
    ) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var resampler: Resampler? = null
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var shorts = ShortArray(0)
        while (true) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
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
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    inRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    resampler = null
                }
                outIndex >= 0 -> {
                    val buffer = codec.getOutputBuffer(outIndex)!!
                    if (info.size > 0 && info.presentationTimeUs >= fromUs && info.presentationTimeUs <= toUs) {
                        val count = info.size / 2
                        if (shorts.size < count) shorts = ShortArray(count)
                        buffer.position(info.offset)
                        buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts, 0, count)
                        val r = resampler ?: Resampler(inRate, channels, rate).also { resampler = it }
                        r.add(shorts, count / channels, onPcm)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun <T> withExtractor(file: File, block: (MediaExtractor, Int) -> T): T {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track")
            extractor.selectTrack(track)
            return block(extractor, track)
        } finally {
            extractor.release()
        }
    }

    private const val TIMEOUT_US = 10_000L
}
