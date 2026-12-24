package com.biskyt.mypodplayer.analysis

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import com.biskyt.mypodplayer.core.ads.Resampler
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/**
 * Decodes a part of an audio file to mono PCM at a low rate, with the phone's decoders. The PCM comes in parts
 * through [onPcm], so a long episode is never all in memory.
 *
 * An MP3 file goes to the decoder [BATCH] frames at a time (1.1.7). The phone's decoder costs the app about 1 ms of
 * processor time for each buffer, whatever is in it, and an MP3 frame is only 26 ms of sound: one frame in each
 * buffer decoded at 23 times real time on the owner's Fold 6, and was more than half of a scan's time. With 64 frames
 * in each buffer, the same sound came 12 times as fast (the lab's decode tests, 2026-12-24).
 *
 * Only Android's own MP3 decoder gets many frames: in the lab's test it gave all the sound also with 500 frames in a
 * buffer, and Samsung's gave 14% of it then, with no error. A phone without that decoder, and each other file type,
 * gets one frame in each buffer, as before. When Android's decoder fails on a file, the phone's usual decoder goes on
 * from the same place. If it ever gives much less sound than the frames that went in, the decode fails ([SoundLost]),
 * the scan runs again, and the app gives one frame in each buffer from then on ([lostSound]).
 */
object AudioDecoder {
    /** The length of the file in milliseconds, or null when the file gives none. */
    fun durationMs(file: File): Long? = withExtractor(file) { extractor, track ->
        extractor.getTrackFormat(track).takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION)?.div(1000)
    }

    fun decode(file: File, fromMs: Long, toMs: Long, rate: Int, onPcm: (ShortArray, Int) -> Unit) {
        val span = Span(maxOf(0, fromMs) * 1000, toMs * 1000)
        // The samples that the quick way gave before it failed: the usual way then goes on after them.
        var given = 0L
        if (!lost) {
            try {
                val done = decode(file, span, rate, many = true) { pcm, count ->
                    given += count
                    onPcm(pcm, count)
                }
                if (done) return
            } catch (e: CancellationException) {
                // From [onPcm]: the scan was stopped.
                throw e
            } catch (e: SoundLost) {
                lost = true
                throw e
            } catch (_: IOException) {
                // Android's decoder cannot be made, or the file cannot be read this way.
            } catch (_: IllegalArgumentException) {
                // It refuses the file's format with room for many frames.
            } catch (_: IllegalStateException) {
                // It stopped on a frame that it cannot decode: the phone's usual decoder can know more.
            }
        }
        decode(file, span, rate, many = false, after(given, onPcm))
    }

    /** [onPcm] for a decode that starts again: it leaves out the first [given] samples, which [onPcm] has already. */
    internal fun after(given: Long, onPcm: (ShortArray, Int) -> Unit): (ShortArray, Int) -> Unit {
        var left = given
        return { pcm, count ->
            val skip = minOf(left, count.toLong()).toInt()
            left -= skip
            if (skip < count) {
                if (skip > 0) pcm.copyInto(pcm, 0, skip, count)
                onPcm(pcm, count - skip)
            }
        }
    }

    /**
     * One way to decode [span]. [many]: Android's own MP3 decoder, with [BATCH] frames in each buffer. Gives false,
     * with nothing decoded, when that way is not for this file or this phone. Else the phone's usual decoder for the
     * file's type, with one frame in each buffer.
     */
    private fun decode(file: File, span: Span, rate: Int, many: Boolean, onPcm: (ShortArray, Int) -> Unit): Boolean =
        withExtractor(file) { extractor, track ->
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IOException("No audio type")
            if (many && !(mime == MP3 && hasAndroidMp3)) return@withExtractor false
            // Room for many frames in one buffer.
            if (many) format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BATCH * FRAME_ROOM)
            val codec = if (many) MediaCodec.createByCodecName(ANDROID_MP3) else MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                extractor.seekTo(span.fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                run(codec, extractor, span, format, rate, if (many) BATCH else 1, onPcm)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            true
        }

    /**
     * What an MP3 frame's header (its second to fourth bytes) says of the decoded sound's form: the MPEG version, the
     * sample rate and mono or not. Two frames with the same number decode to the same rate and channel count.
     */
    internal fun mp3Kind(second: Byte, third: Byte, fourth: Byte): Int {
        val version = second.toInt() shr 3 and 3
        val rate = third.toInt() shr 2 and 3
        val mono = if (fourth.toInt() shr 6 and 3 == MONO) 1 else 0
        return version shl 3 or (rate shl 1) or mono
    }

    /** The part of the file to decode, in microseconds. */
    internal class Span(val fromUs: Long, val toUs: Long)

    private val hasAndroidMp3 by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { !it.isEncoder && it.name == ANDROID_MP3 }
        }.getOrDefault(false)
    }

    /** The decoder gave much less sound than the frames that went in: one frame in each buffer until the app's process ends. */
    @Volatile private var lost = false

    /**
     * True when the decoder gave much less sound ([outUs]) than the frames that went in hold ([inUs], from the first
     * frame's start to the last one's): it dropped frames. Not for a very short part, where the ends count for much.
     */
    internal fun lostSound(inUs: Long, outUs: Long) = inUs > MIN_CHECK_US && outUs * LOST_PARTS < inUs * (LOST_PARTS - 1)

    /**
     * The frames of a decoded buffer that are in the wanted part. The buffer starts at [startUs] and has [frames]
     * frames at [rate]. With many of the file's frames in one buffer, a buffer is seconds long, so the part's ends
     * are inside buffers.
     */
    internal fun inSpan(startUs: Long, frames: Int, rate: Int, span: Span): IntRange {
        // Frame i is at startUs + i / rate: the first one at or after the part's start, to the last one at or before its end.
        val first = (-Math.floorDiv(-(span.fromUs - startUs) * rate, US_IN_S)).coerceIn(0, frames.toLong()).toInt()
        val end = (Math.floorDiv((span.toUs - startUs) * rate, US_IN_S) + 1).coerceIn(0, frames.toLong()).toInt()
        return first until end
    }

    @Suppress("CyclomaticComplexMethod", "LongParameterList")
    private fun run(
        codec: MediaCodec,
        extractor: MediaExtractor,
        span: Span,
        format: MediaFormat,
        rate: Int,
        frames: Int,
        onPcm: (ShortArray, Int) -> Unit,
    ) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var resampler: Resampler? = null
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var inRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var shorts = ShortArray(0)
        // What went in (the first frame's start to the last one's) and the sound that came out, for [lostSound].
        var firstInUs = -1L
        var lastInUs = -1L
        var outUs = 0L
        while (true) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val timeUs = extractor.sampleTime
                    val size = fill(extractor, buffer, span.toUs, frames) { lastInUs = it }
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        if (firstInUs < 0) firstInUs = timeUs
                        codec.queueInputBuffer(inIndex, 0, size, timeUs, 0)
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
                    val decoded = info.size / 2 / channels
                    outUs += decoded * US_IN_S / inRate
                    val wanted = inSpan(info.presentationTimeUs, decoded, inRate, span)
                    if (!wanted.isEmpty()) {
                        val count = (wanted.last - wanted.first + 1) * channels
                        if (shorts.size < count) shorts = ShortArray(count)
                        val buffer = codec.getOutputBuffer(outIndex)!!
                        buffer.position(info.offset + wanted.first * channels * 2)
                        buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts, 0, count)
                        val r = resampler ?: Resampler(inRate, channels, rate).also { resampler = it }
                        r.add(shorts, count / channels, onPcm)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
        if (frames > 1 && lostSound(lastInUs - firstInUs, outUs)) {
            throw SoundLost("The decoder gave ${outUs / US_IN_S} s of sound for ${(lastInUs - firstInUs) / US_IN_S} s of the file")
        }
    }

    /**
     * Puts up to [frames] of the file's next frames into [buffer], one after another, while they start before [toUs]
     * and the buffer has room for one more. [took] gets each frame's start. Gives the bytes put in (a frame can have
     * none), or -1 when no frame is left in the file or in the wanted part.
     *
     * The frames of one buffer are all of one kind ([mp3Kind]): the decoder says one rate and one channel count for a
     * whole decoded buffer, and a host can put a stereo advert into a mono episode. A frame of another kind starts the
     * next buffer, and the decoder then says its new format first.
     */
    private inline fun fill(extractor: MediaExtractor, buffer: java.nio.ByteBuffer, toUs: Long, frames: Int, took: (Long) -> Unit): Int {
        var size = 0
        var taken = 0
        var first = 0
        var more = true
        // A frame's time can be before 0 (an M4A file's first one). The read gives -1 at the file's end.
        while (more && taken < frames && extractor.sampleTime <= toUs && (taken == 0 || buffer.capacity() - size >= FRAME_ROOM)) {
            val n = extractor.readSampleData(buffer, size)
            val kind = if (frames > 1 &&
                n >= MP3_HEADER
            ) {
                mp3Kind(buffer.get(size + 1), buffer.get(size + 2), buffer.get(size + 3))
            } else {
                first
            }
            // A frame of another kind is not taken: it stays the file's next frame, and its bytes are after the ones
            // that go to the decoder.
            more = n >= 0 && (taken == 0 || kind == first)
            if (more) {
                first = kind
                took(extractor.sampleTime)
                size += n
                taken++
                extractor.advance()
            }
        }
        return if (taken == 0) -1 else size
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
    private const val US_IN_S = 1_000_000L
    private const val MP3 = "audio/mpeg"
    private const val ANDROID_MP3 = "c2.android.mp3.decoder"

    /** An MP3 frame's header is 4 bytes, and its channel mode 3 is mono. */
    private const val MP3_HEADER = 4
    private const val MONO = 3

    /** The MP3 frames in each buffer to the decoder: 1.7 s of sound. */
    private const val BATCH = 64

    /** The room that a buffer must have for one more frame: the largest MP3 frame is 1.4 kB. */
    private const val FRAME_ROOM = 4096

    /** [lostSound] counts from 5 s of frames, and a tenth less sound than that is lost sound. */
    private const val MIN_CHECK_US = 5 * US_IN_S
    private const val LOST_PARTS = 10
}

/**
 * Android's MP3 decoder gave much less sound than the frames that went in: what the scan got has holes. The scan runs
 * again, and the decoder then gets one frame in each buffer (`AnalysisWorker`).
 */
class SoundLost(message: String) : IOException(message)
