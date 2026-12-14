package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.Serializable

/**
 * What the player skips: the app's choices in Settings › Skip (the owner, 2026-12-12). Each kind is skipped automatically or not at all:
 * there is no skip by hand. Sponsor messages are adverts too, so one switch covers both. The show's own promotions
 * have their own switch, on by default (the owner, 2026-12-13). A show can change each one for itself ([with],
 * [SkipOverrides]).
 */
data class Skips(val adverts: Boolean = true, val intros: Boolean = false, val outros: Boolean = false, val promos: Boolean = true) {
    /** Made once: the player reads it at each check while it plays. */
    val kinds: Set<SegmentKind> = buildSet {
        if (adverts) addAll(listOf(SegmentKind.AD, SegmentKind.SPONSOR))
        if (intros) add(SegmentKind.INTRO)
        if (outros) add(SegmentKind.OUTRO)
        if (promos) add(SegmentKind.PROMO)
    }

    /** These choices with a show's own ([SkipOverrides]; null: none): the player skips by them for that show's episodes. */
    fun with(own: SkipOverrides?) = if (own == null) {
        this
    } else {
        Skips(
            adverts = own.adverts ?: adverts,
            intros = own.intros ?: intros,
            outros = own.outros ?: outros,
            promos = own.promos ?: promos,
        )
    }
}

/**
 * A show's own skip choices (the owner, 2026-12-14: "as overrides to the defaults on a per pod basis"): each one skips
 * (true), does not skip (false), or does as Settings › Skip says (null).
 */
@Serializable
data class SkipOverrides(
    val adverts: Boolean? = null,
    val intros: Boolean? = null,
    val outros: Boolean? = null,
    val promos: Boolean? = null,
)
