package com.biskyt.mypodplayer.core.ads

/**
 * Says whether asking the host for no inserted ads works, from some copies of the start of an episode that ask for
 * none ("Ask the provider not to insert ads"), each on a new connection (the owner, 2026-12-13). A host that puts ads
 * into the file gives other ads in each copy. Sizes alone are not enough: Megaphone puts ads of the same length into
 * fixed slots, so two copies 522 bytes apart had 90 s of other ads (2026-12-13). So the check compares the audio
 * frames too. "Off" is the user's own choice: the check never suggests it.
 */
object AdInsertionCheck {
    enum class Verdict(val best: AdSettings.Insertion?) {
        /** Each copy was the same: asking works, or the host inserts no ads. */
        ASKING_WORKS(AdSettings.Insertion.ASK),

        /** The copies differed: the host inserts ads, also when asked not to. A compare finds them. */
        INSERTED(AdSettings.Insertion.DETECT),

        /** Fewer than two copies came. */
        UNKNOWN(null),
    }

    /**
     * One copy: the whole file's size, as the host gave it (null when it did not say), and the hashes of the audio
     * frames of its start (none for a file that is not MP3).
     */
    class Copy(val size: Long?, val frames: LongArray)

    /**
     * A copy that failed is null, and does not count. Different sizes show other ads anywhere in the file. The
     * frames show other ads of the same length in the start. With no frames and the same sizes, the check cannot tell.
     */
    fun verdict(copies: List<Copy?>): Verdict {
        val known = copies.filterNotNull()
        if (known.size < 2) return Verdict.UNKNOWN
        val sizes = known.map { it.size }
        if (sizes.all { it != null && it > 0 } && sizes.distinct().size > 1) return Verdict.INSERTED
        // The last frame of a part can be cut off at its end: it does not count.
        val frames = known.minOf { it.frames.size } - 1
        if (frames < MIN_FRAMES) return Verdict.UNKNOWN
        val start = known.first().frames.copyOf(frames)
        return if (known.all { it.frames.copyOf(frames).contentEquals(start) }) Verdict.ASKING_WORKS else Verdict.INSERTED
    }

    /** About 25 s of audio: fewer frames is not an MP3 file, or not enough of one. */
    private const val MIN_FRAMES = 1_000
}
