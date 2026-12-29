package com.biskyt.mypodplayer.player

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CarLibraryTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val c get() = app.container

    /** Android Auto shows Up next first, in the queue's order, then the podcasts, each with its unplayed episodes. */
    @Test
    fun theCarListsUpNextAndThePodcasts() = runBlocking {
        val b = c.db.shows().insert(ShowEntity(feedUrl = "https://b.example/rss", title = "Bread Talk"))
        val a = c.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "Apple Hour"))
        fun episode(show: Long, guid: String, at: Long, played: Boolean = false) = EpisodeEntity(
            showId = show,
            guid = guid,
            title = guid,
            audioUrl = "https://x.example/$guid.mp3",
            publishedAt = at,
            played = played
        )
        val (b1, b2, a1) = c.db.episodes().insertAll(listOf(episode(b, "b1", 1), episode(b, "b2", 2), episode(a, "a1", 3)))
        c.db.episodes().insertAll(listOf(episode(a, "a0", 0, played = true)))
        // b2 is in Up next and still downloads: the car leaves it out, as nothing in Up next streams.
        listOf(a1, b1).forEach { c.db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        c.db.queue().replaceIds(listOf(b2, a1, b1))
        val library = CarLibrary(c)

        assertEquals(
            listOf("Up next", "Podcasts", "Downloaded"),
            library.children(CarLibrary.ROOT).map {
                it.mediaMetadata.title.toString()
            }
        )
        val upNext = library.children(CarLibrary.UP_NEXT)
        assertEquals(listOf(a1.toString(), b1.toString()), upNext.map { it.mediaId })
        assertTrue(upNext.all { it.mediaMetadata.isPlayable == true })
        assertEquals("Apple Hour", upNext.first().mediaMetadata.artist.toString())
        val podcasts = library.children(CarLibrary.PODCASTS)
        assertEquals(listOf("Apple Hour", "Bread Talk"), podcasts.map { it.mediaMetadata.title.toString() })
        // A podcast's episodes: unplayed, newest first.
        assertEquals(listOf("a1"), library.children(podcasts.first().mediaId).map { it.mediaMetadata.title.toString() })
        // b2 is in Up next and still downloads, so it cannot play yet: the podcast's list leaves it out.
        assertEquals(listOf(b1.toString()), library.children("${CarLibrary.SHOW}$b").map { it.mediaId })
        assertEquals("b2", library.item(b2.toString())!!.mediaMetadata.title.toString())

        // Voice search: no words plays Up next; a podcast's name its episode in Up next, else its newest unplayed.
        assertEquals(a1, library.search(""))
        assertEquals(b1, library.search("bread talk"))
        c.db.queue().replaceIds(listOf(a1))
        assertEquals(b2, library.search("Play Bread Talk"))
        assertEquals(null, library.search("nothing like this"))
        // The longest name in the words wins: "Bread" must not win over "Bread Talk".
        val other = c.db.shows().insert(ShowEntity(feedUrl = "https://c.example/rss", title = "Bread"))
        c.db.episodes().insertAll(listOf(episode(other, "c1", 9)))
        assertEquals(b2, library.search("play bread talk"))
        // An episode's title, when no podcast's name is in the words.
        assertEquals(a1, library.search("A1"))
        // The system's recent list, to resume play: the top of Up next when nothing played yet.
        assertEquals(listOf(a1.toString()), library.children(CarLibrary.RECENT).map { it.mediaId })
    }

    /** Downloaded is the phone's filter: only podcasts with unplayed downloads, each with only those, in the podcast's order. */
    @Test
    fun theCarFiltersTheDownloadsAndFollowsEachPodcastsOrder() = runBlocking {
        val old = c.db.shows().insert(
            ShowEntity(feedUrl = "https://b.example/rss", title = "Bread Talk", playOrder = PlayOrder.OLDEST_FIRST),
        )
        val new = c.db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "Apple Hour"))
        val none = c.db.shows().insert(ShowEntity(feedUrl = "https://c.example/rss", title = "Cake"))
        suspend fun add(show: Long, vararg guids: String) = c.db.episodes().insertAll(
            guids.mapIndexed { i, g ->
                EpisodeEntity(showId = show, guid = g, title = g, audioUrl = "https://x.example/$g.mp3", publishedAt = i + 1L)
            },
        )
        val b = add(old, "b1", "b2", "b3")
        val a = add(new, "a1", "a2", "a3")
        val played = add(none, "c1")
        (b.take(2) + a.take(2) + played).forEach { c.db.episodes().setDownloaded(it, 1, "/x/$it.mp3") }
        c.db.episodes().setPlayedAll(played, true, 1)
        val library = CarLibrary(c)
        suspend fun titles(id: String) = library.children(id).map { it.mediaMetadata.title.toString() }

        val filtered = library.children(CarLibrary.DOWNLOADED)
        assertEquals(listOf("Apple Hour", "Bread Talk"), filtered.map { it.mediaMetadata.title.toString() })
        assertEquals(listOf("a2", "a1"), titles(filtered[0].mediaId))
        assertEquals(listOf("b1", "b2"), titles(filtered[1].mediaId))
        assertEquals(filtered[1].mediaId, library.item(filtered[1].mediaId)!!.mediaId)
        // With no filter: every unplayed episode, in the same order as on the phone.
        assertEquals(listOf("a3", "a2", "a1"), titles("${CarLibrary.SHOW}$new"))
        assertEquals(listOf("b1", "b2", "b3"), titles("${CarLibrary.SHOW}$old"))
    }
}
