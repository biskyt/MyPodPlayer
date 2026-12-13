package com.biskyt.mypodplayer.core.ads

/**
 * Says whether asking the host for no inserted ads works, from the file sizes of some requests that ask for none
 * ("Ask the provider not to insert ads"), each on a new connection (the owner, 2026-12-13). A host that puts ads into
 * the file gives a different file, and so a different size, for each request. On the same connection, hosts gave the
 * same copy again (2026-12-13). "Off" is the user's own choice: the test never suggests it.
 */
object AdInsertionCheck {
    enum class Verdict(val best: AdSettings.Insertion?) {
        /** Each request gave the same file: asking works, or the host inserts no ads. */
        ASKING_WORKS(AdSettings.Insertion.ASK),

        /** The requests gave different files: the host inserts ads, also when asked not to. A compare finds them. */
        INSERTED(AdSettings.Insertion.DETECT),

        /** Fewer than two requests gave a size. */
        UNKNOWN(null),
    }

    /** A size of 0 is a request that failed: the verdict comes from the others. */
    fun verdict(sizes: List<Long>): Verdict {
        val known = sizes.filter { it > 0 }
        return when {
            known.size < 2 -> Verdict.UNKNOWN
            known.distinct().size == 1 -> Verdict.ASKING_WORKS
            else -> Verdict.INSERTED
        }
    }
}
