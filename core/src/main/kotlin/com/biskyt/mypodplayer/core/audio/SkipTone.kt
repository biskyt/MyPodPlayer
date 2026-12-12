package com.biskyt.mypodplayer.core.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * The short, soft tone that plays when the player skips a part: a low sine wave (no harsh overtones), quiet, with a
 * fade in and out so that it does not click.
 */
object SkipTone {
    const val HZ = 587.0
    const val MS = 160
    const val LEVEL = 0.12

    /** Mono 16-bit PCM of the tone at [rate] samples a second. */
    fun pcm(rate: Int): ShortArray {
        val count = rate * MS / 1000
        return ShortArray(count) { i ->
            // A sine-shaped fade over the whole tone: it starts and ends at silence.
            val fade = sin(PI * i / (count - 1))
            (sin(2 * PI * HZ * i / rate) * fade * LEVEL * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
