package com.biskyt.mypodplayer.core.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastHostTest {
    @Test
    fun namesTheHostAlsoBehindATracker() {
        assertEquals("Megaphone", PodcastHost.name("https://dts.podtrac.com/redirect.mp3/traffic.megaphone.fm/ABC123.mp3"))
        assertEquals("Megaphone", PodcastHost.name(null, "https://rss.pdrl.fm/b405b3/feeds.megaphone.fm/davidtennant"))
        assertEquals("Acast", PodcastHost.name("https://sphinx.acast.com/p/open/s/1/e/2/media.mp3"))
        assertEquals("Audioboom", PodcastHost.name("https://audioboom.com/posts/1.mp3"))
        assertEquals("Omny Studio", PodcastHost.name("https://www.omnycontent.com/d/clip/1/2/3/audio.mp3"))
    }

    /** The audio's address wins: it is where the ads are put in. */
    @Test
    fun theAudioComesFirst() {
        assertEquals("Megaphone", PodcastHost.name("https://traffic.megaphone.fm/X.mp3", "https://feeds.simplecast.com/x"))
        assertNull(PodcastHost.name("https://example.com/a.mp3", "https://example.com/feed"))
    }
}
