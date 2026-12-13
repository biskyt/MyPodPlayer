package com.biskyt.mypodplayer.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.audio.SkipTone

/**
 * Plays [SkipTone]: one beep for an intro or outro, two for an advert, three for a sponsor message. It goes to the media stream, as the podcast does, so it follows the volume and the headphones.
 */
object SkipSound {
    private const val RATE = 44_100

    /** One beep and the gap after it: the track plays it again for each more beep (its loop points). */
    private val pcm by lazy { SkipTone.beepAndGap(RATE) }

    /** One track, made at the first skip and used again: a static track can play its data again. */
    private val track by lazy {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .also { it.write(pcm, 0, pcm.size) }
    }

    /** A phone that refuses the track gets no bleep: the skip itself must never fail. */
    @Synchronized
    fun play(kind: SegmentKind) {
        runCatching {
            if (track.state != AudioTrack.STATE_INITIALIZED) return
            track.stop()
            track.reloadStaticData()
            track.setLoopPoints(0, pcm.size, SkipTone.beeps(kind) - 1)
            track.play()
        }
    }
}
