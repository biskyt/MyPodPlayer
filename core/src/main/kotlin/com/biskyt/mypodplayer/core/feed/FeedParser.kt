package com.biskyt.mypodplayer.core.feed

import java.io.InputStream
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** Reads an RSS 2.0 podcast feed, with the iTunes and Podcasting 2.0 tags. Items with no audio are left out. */
object FeedParser {
    private const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    private const val PODCAST = "https://podcastindex.org/namespace/1.0"

    fun parse(input: InputStream, charset: String? = null): Feed {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        val parser = factory.newPullParser()
        parser.setInput(input, charset)
        return read(parser)
    }

    fun parse(text: String): Feed = parse(text.byteInputStream(), "UTF-8")

    private fun read(parser: XmlPullParser): Feed {
        var feed = Feed(title = "")
        val episodes = mutableListOf<FeedEpisode>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when {
                    parser.name == "item" && parser.depth == 3 -> readItem(parser)?.let(episodes::add)
                    parser.depth == 3 -> feed = readChannelTag(parser, feed)
                }
            }
            event = parser.next()
        }
        return feed.copy(episodes = episodes)
    }

    private fun readChannelTag(parser: XmlPullParser, feed: Feed): Feed {
        val ns = parser.namespace
        return when {
            ns.isEmpty() && parser.name == "title" -> feed.copy(title = text(parser))
            ns.isEmpty() && parser.name == "description" -> feed.copy(description = feed.description.ifEmpty { text(parser) })
            ns == ITUNES && parser.name == "summary" -> feed.copy(description = feed.description.ifEmpty { text(parser) })
            ns == ITUNES && parser.name == "author" -> feed.copy(author = text(parser))
            ns == ITUNES && parser.name == "image" -> feed.copy(imageUrl = parser.attr("href") ?: feed.imageUrl)
            ns.isEmpty() && parser.name == "image" -> feed.copy(imageUrl = feed.imageUrl ?: childText(parser, "url"))
            ns.isEmpty() && parser.name == "link" -> feed.copy(link = text(parser).ifBlank { null })
            ns == ITUNES && parser.name == "new-feed-url" -> feed.copy(newFeedUrl = text(parser).ifBlank { null })
            ns == PODCAST && parser.name == "newFeedUrl" -> feed.copy(newFeedUrl = text(parser).ifBlank { null })
            else -> feed
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun readItem(parser: XmlPullParser): FeedEpisode? {
        val depth = parser.depth
        var guid: String? = null
        var title = ""
        var description = ""
        var summary = ""
        var audio: String? = null
        var mime: String? = null
        var size: Long? = null
        var published: Long? = null
        var duration: Long? = null
        var image: String? = null
        var season: Int? = null
        var number: Int? = null
        var chapters: String? = null
        var link: String? = null
        var type: String? = null
        val transcripts = mutableListOf<TranscriptLink>()
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.START_TAG && parser.depth == depth + 1) {
                val ns = parser.namespace
                when {
                    ns.isEmpty() && parser.name == "guid" -> guid = text(parser).ifBlank { null }
                    ns.isEmpty() && parser.name == "title" -> title = text(parser)
                    ns.isEmpty() && parser.name == "description" -> description = text(parser)
                    ns == "http://purl.org/rss/1.0/modules/content/" && parser.name == "encoded" ->
                        description = description.ifEmpty { text(parser) }
                    ns == ITUNES && parser.name == "summary" -> summary = text(parser)
                    ns == ITUNES && parser.name == "title" -> title = title.ifEmpty { text(parser) }
                    ns.isEmpty() && parser.name == "enclosure" -> {
                        val type0 = parser.attr("type")
                        val url = parser.attr("url")
                        if (url != null && (audio == null || isAudio(type0) && !isAudio(mime))) {
                            audio = url
                            mime = type0
                            size = parser.attr("length")?.toLongOrNull()?.takeIf { it > 0 }
                        }
                    }
                    ns.isEmpty() && parser.name == "pubDate" -> published = parseDate(text(parser))
                    ns == ITUNES && parser.name == "duration" -> duration = parseDuration(text(parser))
                    ns == ITUNES && parser.name == "image" -> image = parser.attr("href")
                    ns == ITUNES && parser.name == "season" -> season = text(parser).trim().toIntOrNull()
                    ns == ITUNES && parser.name == "episode" -> number = text(parser).trim().toIntOrNull()
                    ns == ITUNES && parser.name == "episodeType" -> type = text(parser).trim().lowercase().ifBlank { null }
                    ns == PODCAST && parser.name == "chapters" -> chapters = parser.attr("url")
                    ns == PODCAST && parser.name == "transcript" -> parser.attr("url")?.let { url ->
                        transcripts += TranscriptLink(url, parser.attr("type").orEmpty(), parser.attr("language"))
                    }
                    ns.isEmpty() && parser.name == "link" -> link = text(parser).ifBlank { null }
                }
            }
            event = parser.next()
        }
        val url = audio ?: return null
        if (mime != null && !isAudio(mime) && !mime.startsWith("video/")) return null
        return FeedEpisode(
            guid = guid ?: url,
            title = title.trim(),
            description = description.ifEmpty { summary }.trim(),
            audioUrl = url,
            mimeType = mime,
            sizeBytes = size,
            publishedAt = published,
            durationMs = duration,
            imageUrl = image,
            season = season,
            episode = number,
            chaptersUrl = chapters,
            transcripts = transcripts.sortedBy { transcriptRank(it.type) },
            link = link,
            type = type,
        )
    }

    private fun isAudio(type: String?) = type != null && type.startsWith("audio/")

    /** Timed transcripts first: they give the times that a skip needs. */
    private fun transcriptRank(type: String): Int = when (type.lowercase()) {
        "application/json" -> 0
        "application/srt", "application/x-subrip", "text/srt" -> 1
        "text/vtt" -> 2
        else -> 3
    }

    private fun XmlPullParser.attr(name: String): String? = getAttributeValue(null, name)?.trim()?.ifEmpty { null }

    /** The text of the current element, including the text of any child elements. Leaves the parser on its end tag. */
    private fun text(parser: XmlPullParser): String {
        val depth = parser.depth
        val out = StringBuilder()
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT) out.append(parser.text)
            event = parser.next()
        }
        return out.toString().trim()
    }

    private fun childText(parser: XmlPullParser, child: String): String? {
        val depth = parser.depth
        var found: String? = null
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.depth == depth)) {
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.START_TAG && parser.name == child) found = text(parser).ifBlank { null }
            event = parser.next()
        }
        return found
    }

    private val datePatterns = listOf(
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss z",
        "EEE, d MMM yyyy HH:mm Z",
        "d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd",
    )

    /** One set of formats for each thread: a feed has hundreds of dates, and SimpleDateFormat is not thread-safe. */
    private val dateFormats = ThreadLocal.withInitial {
        datePatterns.map { pattern ->
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }
        }
    }

    /** Reads an RFC 822 date, as RSS gives it, and a few common mistakes. Gives null when none of them fit. */
    fun parseDate(text: String): Long? {
        val clean = text.trim().replace(spaces, " ")
        if (clean.isEmpty()) return null
        for (format in dateFormats.get()) {
            try {
                return format.parse(clean)?.time
            } catch (_: ParseException) {
                // Try the next pattern.
            }
        }
        return null
    }

    private val spaces = Regex("\\s+")

    /** Reads `itunes:duration`: seconds ("3600"), "MM:SS" or "HH:MM:SS". */
    fun parseDuration(text: String): Long? {
        val parts = text.trim().split(':')
        if (parts.isEmpty() || parts.size > 3) return null
        var seconds = 0.0
        for (part in parts) {
            val value = part.trim().toDoubleOrNull() ?: return null
            seconds = seconds * 60 + value
        }
        return (seconds * 1000).toLong().takeIf { it > 0 }
    }
}
