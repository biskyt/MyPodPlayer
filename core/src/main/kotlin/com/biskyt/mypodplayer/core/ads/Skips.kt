package com.biskyt.mypodplayer.core.ads

/**
 * What the player skips, for every show (the owner, 2026-12-12). Each kind is skipped automatically or not at all:
 * there is no skip by hand. Sponsor messages are adverts too, so one switch covers both. The show's own promotions
 * have their own switch, on by default (the owner, 2026-12-13).
 */
data class Skips(val adverts: Boolean = true, val intros: Boolean = false, val outros: Boolean = false, val promos: Boolean = true) {
    /** Made once: the player reads it at each check while it plays. */
    val kinds: Set<SegmentKind> = buildSet {
        if (adverts) addAll(listOf(SegmentKind.AD, SegmentKind.SPONSOR))
        if (intros) add(SegmentKind.INTRO)
        if (outros) add(SegmentKind.OUTRO)
        if (promos) add(SegmentKind.PROMO)
    }
}
