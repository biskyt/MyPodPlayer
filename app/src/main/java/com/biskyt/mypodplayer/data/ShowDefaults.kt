package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
import kotlinx.serialization.Serializable

/** The settings that each new show starts with (Settings › Default show settings). */
@Serializable
data class ShowDefaults(
    val playOrder: PlayOrder = PlayOrder.NEWEST_FIRST,
    val priority: Int = Priorities.DEFAULT,
    val autoDownload: Boolean = true,
    val keepDownloads: Int = 3,
    val speed: Float? = null,
    val ads: AdSettings = AdSettings(),
) {
    /** The show with these settings. Its feed, its learnt clips and its other data stay. */
    fun applyTo(show: ShowEntity) = show.copy(
        playOrder = playOrder,
        priority = Priorities.valid(priority),
        autoDownload = autoDownload,
        keepDownloads = keepDownloads,
        speed = speed,
        // Each podcast keeps its own skip choices (Podcast Settings › Skip): Settings › Skip is the default for them.
        ads = ads.copy(skips = show.ads.skips),
    )

    companion object {
        fun of(show: ShowEntity) = ShowDefaults(
            playOrder = show.playOrder,
            priority = show.priority,
            autoDownload = show.autoDownload,
            keepDownloads = show.keepDownloads,
            speed = show.speed,
            ads = show.ads,
        )
    }
}
