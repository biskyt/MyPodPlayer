package com.biskyt.mypodplayer.lab

/** An MP3 decoder inside the app (minimp3, public domain), for the decode test: no call to the phone's decoder. */
object Mp3 {
    fun interface Sink {
        fun pcm(samples: ShortArray, count: Int)
    }

    init {
        System.loadLibrary("labmp3")
    }

    /** Decodes [path] up to [toMs], as mono at [outRate]. Gives the number of samples, or -1 when the file does not open. */
    @JvmStatic
    external fun decode(path: String, toMs: Long, outRate: Int, sink: Sink): Long
}
