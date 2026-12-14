package com.biskyt.mypodplayer.core.feed

import java.io.InputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** OPML import and export of subscriptions, the format that every podcast app uses. */
object Opml {
    data class Entry(val title: String, val feedUrl: String)

    fun parse(input: InputStream): List<Entry> {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(input, null)
        val entries = mutableListOf<Entry>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name.equals("outline", ignoreCase = true)) {
                val url = parser.getAttributeValue(null, "xmlUrl")?.trim()
                if (!url.isNullOrEmpty()) {
                    val title = parser.getAttributeValue(null, "text") ?: parser.getAttributeValue(null, "title") ?: url
                    entries += Entry(title.trim(), url)
                }
            }
            event = parser.next()
        }
        return entries.distinctBy { it.feedUrl }
    }

    fun write(entries: List<Entry>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<opml version=\"2.0\">\n  <head><title>MyPodPlayer subscriptions</title></head>\n  <body>\n")
        for (entry in entries) {
            val title = escape(entry.title)
            append("    <outline type=\"rss\" text=\"$title\" title=\"$title\" xmlUrl=\"${escape(entry.feedUrl)}\" />\n")
        }
        append("  </body>\n</opml>\n")
    }

    private fun escape(text: String) = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
