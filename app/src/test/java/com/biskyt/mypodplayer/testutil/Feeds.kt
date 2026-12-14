package com.biskyt.mypodplayer.testutil

/** An RSS feed with [count] episodes, one a day, newest first, ending at [newest] (ms). Audio is under [audioBase]. */
fun rss(title: String, count: Int, newest: Long, prefix: String = title, audioBase: String = "https://cdn.example/$prefix"): String {
    val format = java.text.SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
    val items = (0 until count).joinToString("\n") { i ->
        val n = count - i
        """
        <item><title>$prefix $n</title><guid>$prefix-$n</guid>
          <pubDate>${format.format(java.util.Date(newest - i * DAY))}</pubDate>
          <enclosure url="$audioBase/$n.mp3" type="audio/mpeg" length="1000"/>
          <itunes:duration>1800</itunes:duration></item>
        """.trimIndent()
    }
    return """<?xml version="1.0"?><rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
        <title>$title</title>$items</channel></rss>"""
}

const val DAY = 86_400_000L
