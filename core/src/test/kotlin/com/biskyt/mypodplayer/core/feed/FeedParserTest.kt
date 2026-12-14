package com.biskyt.mypodplayer.core.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedParserTest {
    private val rss = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
             xmlns:podcast="https://podcastindex.org/namespace/1.0"
             xmlns:content="http://purl.org/rss/1.0/modules/content/">
          <channel>
            <title>Test Show</title>
            <link>https://example.org</link>
            <itunes:author>Sam Host</itunes:author>
            <description><![CDATA[A <b>good</b> show]]></description>
            <itunes:image href="https://example.org/art.jpg"/>
            <itunes:new-feed-url>https://example.org/new.xml</itunes:new-feed-url>
            <item>
              <title>Episode 2</title>
              <guid isPermaLink="false">ep-2</guid>
              <pubDate>Tue, 08 Dec 2026 06:00:00 +0000</pubDate>
              <enclosure url="https://cdn.example.org/2.mp3" length="123456" type="audio/mpeg"/>
              <itunes:duration>1:02:03</itunes:duration>
              <itunes:episode>2</itunes:episode>
              <itunes:season>1</itunes:season>
              <content:encoded><![CDATA[<p>Notes</p>]]></content:encoded>
              <podcast:chapters url="https://example.org/2.json" type="application/json+chapters"/>
              <podcast:transcript url="https://example.org/2.txt" type="text/plain"/>
              <podcast:transcript url="https://example.org/2.srt" type="application/srt"/>
            </item>
            <item>
              <title>No audio</title>
              <guid>blog</guid>
            </item>
            <item>
              <title>Episode 1</title>
              <pubDate>Mon, 7 Dec 2026 06:00 GMT</pubDate>
              <enclosure url="https://cdn.example.org/1.mp3" type="audio/mpeg"/>
              <itunes:duration>754</itunes:duration>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    @Test
    fun readsTheShowAndItsEpisodes() {
        val feed = FeedParser.parse(rss)
        assertEquals("Test Show", feed.title)
        assertEquals("Sam Host", feed.author)
        assertEquals("https://example.org/art.jpg", feed.imageUrl)
        assertEquals("https://example.org/new.xml", feed.newFeedUrl)
        assertEquals("A <b>good</b> show", feed.description)
        assertEquals(listOf("Episode 2", "Episode 1"), feed.episodes.map { it.title })

        val two = feed.episodes[0]
        assertEquals("ep-2", two.guid)
        assertEquals(123456L, two.sizeBytes)
        assertEquals(3_723_000L, two.durationMs)
        assertEquals(1, two.season)
        assertEquals(2, two.episode)
        assertEquals("https://example.org/2.json", two.chaptersUrl)
        assertEquals("https://example.org/2.srt", two.transcripts.first().url)
        assertEquals(1_796_709_600_000L, two.publishedAt)
        assertEquals("<p>Notes</p>", two.description)

        val one = feed.episodes[1]
        assertEquals("https://cdn.example.org/1.mp3", one.guid)
        assertEquals(754_000L, one.durationMs)
        assertEquals(1_796_623_200_000L, one.publishedAt)
    }

    @Test
    fun badDatesAndDurationsGiveNull() {
        assertNull(FeedParser.parseDate("someday"))
        assertNull(FeedParser.parseDuration("soon"))
        assertEquals(90_000L, FeedParser.parseDuration("1:30"))
    }

    @Test
    fun opmlRoundTrip() {
        val text = Opml.write(listOf(Opml.Entry("A & B", "https://a.example/feed?x=1&y=2")))
        val back = Opml.parse(text.byteInputStream())
        assertEquals(listOf(Opml.Entry("A & B", "https://a.example/feed?x=1&y=2")), back)
    }
}

class NewEpisodesTest {
    @Test
    fun onlyNewerThanTheNewestKnownAndNotLongBeforeTheSubscription() {
        val day = 86_400_000L
        val subscribed = 100 * day
        assertEquals(true, NewEpisodes.isNew(101 * day, 100 * day, subscribed))
        // The feed added an old episode later: back catalogue.
        assertEquals(false, NewEpisodes.isNew(99 * day, 100 * day, subscribed))
        // A show with no known episodes: its last week counts as new.
        assertEquals(true, NewEpisodes.isNew(95 * day, 0, subscribed))
        assertEquals(false, NewEpisodes.isNew(90 * day, 0, subscribed))
    }
}
