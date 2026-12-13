package com.biskyt.mypodplayer.core.audio

import com.biskyt.mypodplayer.core.ads.SegmentKind
import kotlin.math.PI
import kotlin.math.sin

/**
 * The short, soft tone that plays when the player skips a part: a low sine wave (no harsh overtones), quiet, with a
 * fade in and out so that it does not click. The number of beeps tells what was skipped (the owner, 2026-12-13): one
 * for an intro, an outro or the show's own promotion, two for an advert, three for a sponsor message.
 */
object SkipTone {
    const val HZ = 587.0
    const val MS = 140
    const val GAP_MS = 90
    const val LEVEL = 0.12

    fun beeps(kind: SegmentKind) = when (kind) {
        SegmentKind.AD -> 2
        SegmentKind.SPONSOR -> 3
        else -> 1
    }

    /** Mono 16-bit PCM of [count] beeps at [rate] samples a second. */
    fun pcm(rate: Int, count: Int = 1): ShortArray {
        val one = beepAndGap(rate)
        val gap = rate * GAP_MS / 1000
        return ShortArray(count * one.size - gap) { one[it % one.size] }
    }

    /** One beep and the silence after it: a player can loop it to play more beeps. */
    fun beepAndGap(rate: Int): ShortArray = beep(rate).copyOf(rate * MS / 1000 + rate * GAP_MS / 1000)

    private fun beep(rate: Int): ShortArray {
        val count = rate * MS / 1000
        return ShortArray(count) { i ->
            // A sine-shaped fade over the whole beep: it starts and ends at silence.
            val fade = sin(PI * i / (count - 1))
            (sin(2 * PI * HZ * i / rate) * fade * LEVEL * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
