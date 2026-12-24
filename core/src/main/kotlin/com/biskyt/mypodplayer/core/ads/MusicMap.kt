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

    /**
     * Makes a map, window by window. The model runs on one window of each [EVERY], and each other window keeps the
     * mark of the window before it (1.1.8). A test on 72 episodes chose this: the light scan's areas kept their
     * adverts, and the classifier, which counts the music too, changed 2% of its finds, as many new as lost.
     */
    class Builder {
        private val marks = StringBuilder()
        val size get() = marks.length

        /** Adds the next window's mark, from [model] when the model runs on it. */
        fun add(model: () -> Char) {
            marks.append(if (marks.length % EVERY == 0) model() else marks.last())
        }

        fun build() = MusicMap(marks.toString())
    }

    companion object {
        /** YAMNet takes 15,600 samples at 16 kHz: 0.975 s. */
        const val STEP_MS = 975L

        /**
         * Every third window lost too many finds in the test. The light scan's music limit was chosen with this
         * value ([LightScan]): change the two together.
         */
        private const val EVERY = 2
    }
}
