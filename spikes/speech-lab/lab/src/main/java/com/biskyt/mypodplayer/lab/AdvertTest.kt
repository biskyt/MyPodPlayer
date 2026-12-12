package com.biskyt.mypodplayer.lab

import android.content.Context
import com.biskyt.mypodplayer.core.ads.Compare
import com.biskyt.mypodplayer.core.ads.Cue
import com.biskyt.mypodplayer.core.ads.Mp3Frames
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.ShortList
import com.biskyt.mypodplayer.core.whisper.LogMel
import com.biskyt.mypodplayer.core.whisper.QnnWhisperModel
import com.biskyt.mypodplayer.core.whisper.Whisper
import com.biskyt.mypodplayer.core.whisper.WhisperText
import java.io.File
import java.security.MessageDigest

/**
 * The advert test: whole episodes of eight shows on six hosts (two of each of the owner's five shows), as a podcast app downloads them (with the adverts that
 * the host puts in). For each: the reference adverts from a second download, YAMNet on each second, Qualcomm's
 * Whisper-Base on the NPU, and MiniLM on each 30 s part. The report has each part's text, so that the adverts can also
 * be marked by hand where the two downloads are the same.
 */
class AdvertTest(
    private val context: Context,
    private val downloads: Downloads,
    private val measure: Measure,
    private val line: (String) -> Unit,
    private val summary: MutableList<String>,
    private val prepareNpu: () -> Unit,
) {
    class Show(val name: String, val feed: String, val host: String, val episodes: Int = 2)

    private class Count(var hit: Int = 0, var falseAd: Int = 0, var missed: Int = 0, var show: Int = 0) {
        fun add(o: Count) {
            hit += o.hit
            falseAd += o.falseAd
            missed += o.missed
            show += o.show
        }

        override fun toString() = "adverts found $hit, missed $missed; show parts marked as adverts $falseAd, left as show $show"
    }

    fun run(dir: File, yamnetFile: File, text: TextAdverts) {
        val vocab = File(dir, "vocab.json").readText()
        prepareNpu()
        val total = Count()
        QnnWhisperModel(File(dir, "encoder.onnx"), File(dir, "decoder.onnx")).use { model ->
            val whisper = Whisper(model, WhisperText.parse(vocab, model.tokens))
            val yamnet = Yamnet(yamnetFile)
            for (show in SHOWS) {
                val episodes = runCatching { episodes(show) }.getOrElse {
                    line("")
                    line("== ${show.name}: the feed failed: ${it.message}")
                    emptyList()
                }
                for ((title, url) in episodes) {
                    try {
                        episode(show, title, url, whisper, yamnet, text)?.let(total::add)
                    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                        line("Failed: ${e.javaClass.simpleName}: ${e.message}")
                        summary += "${show.name} · $title: failed (${e.message?.take(REASON)})"
                    }
                }
            }
        }
        summary += "All episodes with a reference: $total"
    }

    /** The two newest episodes of 20 minutes or more (by their file's size). */
    private fun episodes(show: Show): List<Pair<String, String>> {
        val feed = File(context.cacheDir, "feed.xml")
        downloads.download(show.feed, feed)
        return ITEM.findAll(feed.readText()).mapNotNull { m ->
            val item = m.groupValues[1]
            val title = TITLE.find(item)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val enclosure = ENCLOSURE.find(item) ?: return@mapNotNull null
            val url = URL.find(enclosure.value)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val bytes = LENGTH.find(enclosure.value)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            (title to url).takeIf { bytes == 0L || bytes > MIN_BYTES }
        }.take(show.episodes).toList()
    }

    private fun episode(show: Show, title: String, url: String, whisper: Whisper, yamnet: Yamnet, text: TextAdverts): Count? {
        line("")
        line("== ${show.name} (${show.host}) · $title")
        line("Audio: $url")
        val a = File(context.cacheDir, "episode-a.mp3")
        val b = File(context.cacheDir, "episode-b.mp3")
        try {
            val (_, getCost) = measure.run {
                downloads.download(url, a)
                downloads.download(url, b, agent = OTHER_APP)
            }
            line("Downloaded ${a.length() shr 20} MB twice in: $getCost")
            var truth = reference(a, b)
            if (truth == null) {
                line("The second download is the same file. Downloading a third copy with OkHttp's own user agent.")
                downloads.download(url, b, agent = "okhttp/4.12.0")
                truth = reference(a, b)
            }
            if (truth == null) line("No reference: all three downloads are the same. Mark the adverts by hand from the text.")
            truth?.forEach { line("Reference advert ${time(it.startMs)} to ${time(it.endMs)}") }
            b.delete()

            val lengthMs = AudioDecoder.durationMs(a) ?: error("No length")
            val cues = mutableListOf<Cue>()
            val music = mutableListOf<Segment>()
            val (_, cost) = measure.run {
                var from = 0L
                while (from < lengthMs) {
                    val to = minOf(lengthMs, from + PIECE_MS)
                    val shorts = ShortList()
                    AudioDecoder.decode(a, from, to, LogMel.RATE, shorts::add)
                    val pcm = shorts.toArray().let { s -> FloatArray(s.size) { s[it] / 32768f } }
                    yamnet.run(pcm).parts.mapTo(music) { it.copy(startMs = it.startMs + from, endMs = it.endMs + from) }
                    cues += whisper.transcribe(pcm, from)
                    from = to
                }
            }
            val (parts, textCost) = measure.run { text.parts(cues) }
            line("${lengthMs / 60_000} min. Decode, YAMNet and Whisper-Base (NPU): $cost (${"%.1f".format(lengthMs.toDouble() / cost.wallMs)}x real time). MiniLM: $textCost")
            line("Each part: time, MiniLM's score, music seconds (YAMNet), reference advert seconds, the mark, the text")
            val count = Count()
            for (p in parts) {
                val musicS = overlap(music, p) / 1000
                val truthS = truth?.let { overlap(it, p) / 1000 }
                val advert = p.margin >= TextAdverts.AD_MARGIN || (musicS * 1000 >= TextAdverts.MUSIC_MS && p.margin >= TextAdverts.AD_MARGIN_WITH_MUSIC)
                if (truthS != null) {
                    val isAd = truthS >= TRUTH_S
                    when {
                        advert && isAd -> count.hit++
                        advert -> count.falseAd++
                        isAd -> count.missed++
                        else -> count.show++
                    }
                }
                line("%s %+.3f %2ds %s %s · %s".format(time(p.startMs), p.margin, musicS, truthS?.let { "%2ds".format(it) } ?: " - ", if (advert) "ADVERT" else "show  ", p.text.take(TEXT)))
            }
            val found = parts.filter { it.margin >= TextAdverts.AD_MARGIN }.size
            summary += "${show.name} · $title: ${lengthMs / 60_000} min, ${parts.size} parts, " +
                (if (truth != null) "$count" else "no reference") + " · ${"%.1f".format(lengthMs.toDouble() / cost.wallMs)}x real time, $cost"
            line("Parts marked by the text alone: $found")
            return count.takeIf { truth != null }
        } finally {
            a.delete()
            b.delete()
        }
    }

    /** The parts that differ between two downloads, or null when the files are the same. */
    private fun reference(a: File, b: File): List<Segment>? {
        if (a.length() == b.length() && hash(a).contentEquals(hash(b))) return null
        return Compare.mp3(Mp3Frames.read(a.readBytes()), Mp3Frames.read(b.readBytes()), secondFromStart = true, secondToEnd = true)
    }

    private fun hash(f: File) = MessageDigest.getInstance("SHA-256").let { md ->
        f.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        md.digest()
    }

    private fun overlap(segments: List<Segment>, p: TextAdverts.Part) =
        segments.sumOf { (minOf(it.endMs, p.endMs) - maxOf(it.startMs, p.startMs)).coerceAtLeast(0) }

    private fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    companion object {
        val SHOWS = listOf(
            Show("Off Menu", "https://feeds.acast.com/public/shows/b19ac1f5-6adf-4c8b-aa1a-2af2160f99e4", "Acast"),
            Show("Wolf & Owl", "https://feeds.megaphone.fm/GLT9487939818", "Megaphone"),
            Show("No Such Thing As A Fish", "https://audioboom.com/channels/2399216.rss", "Audioboom"),
            Show("The Romesh Ranganathan Show", "https://feeds.megaphone.fm/romesh", "Megaphone"),
            Show("David Tennant Does a Podcast With…", "https://rss.pdrl.fm/b405b3/feeds.megaphone.fm/davidtennant", "Megaphone"),
            // One episode each from other hosts, so that the test is not mostly Megaphone.
            Show("SmartLess", "https://feeds.simplecast.com/hNaFxXpO", "Simplecast", episodes = 1),
            Show("The News Agents", "https://feeds.captivate.fm/the-news-agents/", "Captivate", episodes = 1),
            Show("Stuff You Should Know", "https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/a91018a4-ea4f-4130-bf55-ae270180c327/44710ecc-10bb-48d1-93c7-ae270180c33e/podcast.rss", "Omny", episodes = 1),
        )
        const val MIN_BYTES = 20L shl 20
        const val PIECE_MS = 10 * 60_000L
        const val TRUTH_S = 15
        const val TEXT = 400
        const val REASON = 120
        const val OTHER_APP = "AntennaPod/3.6.0"
        val ITEM = Regex("<item[ >](.*?)</item>", RegexOption.DOT_MATCHES_ALL)
        val TITLE = Regex("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", RegexOption.DOT_MATCHES_ALL)
        val ENCLOSURE = Regex("<enclosure[^>]*>")
        val URL = Regex("url=\"([^\"]+)\"")
        val LENGTH = Regex("length=\"(\\d+)\"")
    }
}
