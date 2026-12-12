package com.biskyt.mypodplayer.core.ads

/**
 * Finds sponsor messages and adverts in a transcript, from the words that they use. A message starts with words such
 * as "brought to you by" or "support for this show comes from". It goes on while the words of an offer follow
 * ("promo code", "dot com slash", "free trial") and ends at words such as "back to the show", or when no offer word
 * comes for a while.
 *
 * Words alone cannot tell an advert that the server put in from one the hosts read. So all of these are marked as
 * [SegmentKind.SPONSOR], and the comparing finder marks the inserted ones as [SegmentKind.AD].
 */
object SponsorFinder {
    private val starts = listOf(
        "brought to you by", "sponsored by", "support for this podcast comes from",
        "support for this show comes from", "support for the show comes from", "support comes from", "this episode is supported by",
        "this podcast is supported by", "a word from our sponsor", "today's sponsor", "our sponsor", "this message is brought",
        "we'll be right back", "after the break", "after this break",
        "quick break", "short break", "take a break",
    )
    private val offers = listOf(
        "promo code", "use code", "use the code", "offer code", "discount code", "with code", "percent off", "% off",
        "free trial", "dot com slash", ".com/", "dot com forward slash", "terms apply", "terms and conditions",
        "sign up", "visit", "go to", "head to", "download the app", "limited time", "special offer",
        "first month", "money back", "risk free", "listeners", "exclusive offer", "subscription", "for free",
        "learn more at", "find out more at", "available at", "shipping",
    )
    private val ends = listOf(
        "back to the show",
        "back to the episode",
        "let's get back",
        "now back to",
        "we're back",
        "welcome back",
        "anyway",
        "where were we",
    )

    /** How long a message can go on with no offer word before it ends. */
    private const val QUIET_MS = 25_000L
    private const val MIN_MS = 15_000L
    private const val MAX_MS = 5 * 60_000L

    fun find(cues: List<Cue>): List<Segment> {
        val out = mutableListOf<Segment>()
        var i = 0
        while (i < cues.size) {
            val text = cues[i].text.lowercase()
            if (starts.any { it in text }) {
                val message = extent(cues, i)
                message.segment?.let(out::add)
                i = maxOf(i + 1, message.next)
            } else {
                i++
            }
        }
        return out
    }

    private class Message(val segment: Segment?, val next: Int)

    /** How far a message that starts at cue [first] goes. */
    private fun extent(cues: List<Cue>, first: Int): Message {
        val begin = cues[first].startMs
        var lastOffer = cues[first].endMs
        var offerCount = offers.count { it in cues[first].text.lowercase() }
        var end = cues[first].endMs
        var j = first + 1
        var open = true
        while (open && j < cues.size) {
            val cue = cues[j]
            val t = cue.text.lowercase()
            when {
                cue.startMs - lastOffer > QUIET_MS || cue.startMs - begin > MAX_MS -> open = false
                ends.any { it in t } -> {
                    end = cue.startMs
                    open = false
                    j++
                }
                else -> {
                    val hits = offers.count { it in t }
                    if (hits > 0) {
                        offerCount += hits
                        lastOffer = cue.endMs
                        end = cue.endMs
                    }
                    j++
                }
            }
        }
        val length = end - begin
        val segment = if (offerCount >= 2 && length in MIN_MS..MAX_MS) {
            Segment(begin, end, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT, (0.5f + 0.1f * offerCount).coerceAtMost(0.9f))
        } else {
            null
        }
        return Message(segment, j)
    }
}
