package com.biskyt.mypodplayer.core.ads

/**
 * YAMNet's map of an episode: a mark for each [stepMs] of sound ('m' music, 'M' music with speech, 's' speech, '.'
 * neither). The light scan transcribes round the music, and the classifier counts it.
 */
class MusicMap(val marks: String, val stepMs: Long = STEP_MS) {
    fun isMusic(i: Int) = marks[i] == 'm' || marks[i] == 'M'

    /** The seconds of music from [fromMs] to [toMs]. */
    fun seconds(fromMs: Long, toMs: Long): Int {
        val a = (fromMs / stepMs).toInt().coerceIn(0, marks.length)
        val b = (toMs / stepMs).toInt().coerceIn(a, marks.length)
        return (a until b).count(::isMusic)
    }

    companion object {
        /** YAMNet takes 15,600 samples at 16 kHz: 0.975 s. */
        const val STEP_MS = 975L
    }
}
