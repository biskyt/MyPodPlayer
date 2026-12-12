package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.QueueMode
import kotlinx.serialization.Serializable

/** The settings that each new show starts with (Settings › Default show settings). */
@Serializable
data class ShowDefaults(
    val playOrder: PlayOrder = PlayOrder.NEWEST_FIRST,
    val queueMode: QueueMode = QueueMode.ROTATION,
    val queuePosition: Int = 3,
    val maxInQueue: Int = 0,
    val replaceOlder: Boolean = false,
    val autoDownload: Boolean = true,
    val keepDownloads: Int = 3,
    val speed: Float? = null,
    val ads: AdSettings = AdSettings(),
) {
    /** The show with these settings. Its feed, its learnt clips and its other data stay. */
    fun applyTo(show: ShowEntity) = show.copy(
        playOrder = playOrder,
        queueMode = queueMode,
        queuePosition = queuePosition,
        maxInQueue = maxInQueue,
        replaceOlder = replaceOlder,
        autoDownload = autoDownload,
        keepDownloads = keepDownloads,
        speed = speed,
        ads = ads,
    )

    companion object {
        fun of(show: ShowEntity) = ShowDefaults(
            playOrder = show.playOrder,
            queueMode = show.queueMode,
            queuePosition = show.queuePosition,
            maxInQueue = show.maxInQueue,
            replaceOlder = show.replaceOlder,
            autoDownload = show.autoDownload,
            keepDownloads = show.keepDownloads,
            speed = show.speed,
            ads = show.ads,
        )
    }
}
