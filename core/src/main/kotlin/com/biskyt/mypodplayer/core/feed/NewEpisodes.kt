package com.biskyt.mypodplayer.core.feed

/** Which episodes that a check finds are new, and so go into the queue. The others are only listed. */
object NewEpisodes {
    /** An episode out up to a week before the subscription still counts as new. */
    const val WINDOW_MS = 7 * 24 * 3_600_000L

    /**
     * True for an episode published after the newest episode already known, and not long before the subscription.
     * An older one is back catalogue that the feed added later.
     */
    fun isNew(publishedAt: Long, newestKnown: Long, subscribedAt: Long) =
        publishedAt > newestKnown && publishedAt > subscribedAt - WINDOW_MS
}
