package com.biskyt.mypodplayer.data

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.work.extension
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QueueAndFilesTest {
    private val container get() = ApplicationProvider.getApplicationContext<PodApp>().container

    @Test
    fun aMoveUsesIdsSoAChangedQueueStillMovesTheRightEpisode() = runBlocking {
        val show = container.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A"))
        val ids = container.db.episodes().insertAll(
            (1..5).map { EpisodeEntity(showId = show, guid = "$it", title = "E$it", audioUrl = "https://a.example/$it.mp3") },
        )
        container.queue.replaceAll(ids)
        // The user drags E5 to just before E2, while the first episode leaves the queue to play.
        container.queue.takeNext()
        container.queue.moveBefore(ids[4], ids[1])
        assertEquals(listOf(ids[4], ids[1], ids[2], ids[3]), container.queue.ids())
        container.queue.moveBefore(ids[4], null)
        assertEquals(listOf(ids[1], ids[2], ids[3], ids[4]), container.queue.ids())
    }

    @Test
    fun aFileNameExtensionComesFromThePathElseTheType() {
        assertEquals("mp3", extension("https://cdn.example/show/ep1.mp3?x=1", null))
        assertEquals("m4a", extension("https://cdn.example/ep.M4A", "audio/mp4"))
        // A tracking address: the last path part has no extension.
        assertEquals("mp3", extension("https://dts.podtrac.com/redirect.mp3/host.example.com/ep", "audio/mpeg"))
        assertEquals("m4a", extension("https://track.example/redirect/host.example/ep", "audio/x-m4a"))
    }

    @Test
    fun transcriptsOnThePhoneAreOnByDefault() {
        // Whisper needs no permission: it reads the downloaded episode, on the phone.
        assertEquals(true, Settings().whisper)
    }
}

class ShowDefaultsTest {
    @org.junit.Test
    fun theDefaultsCarryEverySetting() {
        // A show that differs from the defaults in each setting: the defaults made from it give it back.
        val show = ShowEntity(
            feedUrl = "https://a.example/rss",
            title = "A",
            playOrder = com.biskyt.mypodplayer.core.queue.PlayOrder.OLDEST_FIRST,
            queueMode = com.biskyt.mypodplayer.core.queue.QueueMode.EARLY,
            queuePosition = 5,
            maxInQueue = 2,
            replaceOlder = true,
            autoDownload = false,
            keepDownloads = 7,
            speed = 1.5f,
            ads = com.biskyt.mypodplayer.core.ads.AdSettings(find = true, withoutInsertedAds = false, skipSponsors = true),
        )
        // The same subscription time: each takes the clock's time, which can move between the two.
        val plain = ShowEntity(feedUrl = show.feedUrl, title = show.title, subscribedAt = show.subscribedAt)
        org.junit.Assert.assertEquals(show, ShowDefaults.of(show).applyTo(plain))
        org.junit.Assert.assertEquals(ShowDefaults(), ShowDefaults.of(plain))
    }
}
