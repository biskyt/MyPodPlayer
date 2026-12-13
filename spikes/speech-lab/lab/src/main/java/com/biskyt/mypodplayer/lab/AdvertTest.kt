package com.biskyt.mypodplayer.lab

import android.content.Context
import android.os.Process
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
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The second advert test (2026-12-13): episodes that the first test did not have, from the owner's five shows and from
 * five other shows. For each episode it writes the raw data, so that the methods are tried afterwards on a computer:
 * the reference adverts from a second download, Qualcomm's Whisper-Tiny transcript on the NPU (each line with
 * its times), YAMNet's mark and the loudness for each second, and what each step cost.
 */
class AdvertTest(
    private val context: Context,
    private val downloads: Downloads,
    private val measure: Measure,
    private val line: (String) -> Unit,
    private val summary: MutableList<String>,
    private val prepareNpu: () -> Unit,
) {
    /** [skip]: the newest episodes to leave out (the first test had them). */
    class Show(val name: String, val feed: String, val host: String, val skip: Int = 0)

    private class Model(val name: String, val whisper: Whisper) {
        var wallMs = 0L
        var cpuMs = 0L
    }

    fun run(tiny: File, yamnetFile: File) {
        prepareNpu()
        run {
            QnnWhisperModel(File(tiny, "encoder.onnx"), File(tiny, "decoder.onnx")).use { t ->
                val vocab = File(tiny, "vocab.json").readText()
                val yamnet = Yamnet(yamnetFile)
                for (show in SHOWS) {
                    val episode = runCatching { episode(show) }.getOrElse {
                        line("")
                        line("== ${show.name}: the feed failed: ${it.message}")
                        null
                    } ?: continue
                    val models = listOf(
                        Model("T", Whisper(t, WhisperText.parse(vocab, t.tokens))),
                    )
                    try {
                        test(show, episode.first, episode.second, models, yamnet)
                    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                        line("Failed: ${e.javaClass.simpleName}: ${e.message}")
                        summary += "${show.name} · ${episode.first}: failed (${e.message?.take(REASON)})"
                    }
                }
            }
        }
    }

    /** The episode after the [Show.skip] newest of 20 minutes or more. */
    fun episode(show: Show): Pair<String, String>? {
        val feed = File(context.cacheDir, "feed.xml")
        downloads.download(show.feed, feed)
        return ITEM.findAll(feed.readText()).mapNotNull { m ->
            val item = m.groupValues[1]
            val title = TITLE.find(item)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val enclosure = ENCLOSURE.find(item) ?: return@mapNotNull null
            val url = URL.find(enclosure.value)?.groupValues?.get(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val bytes = LENGTH.find(enclosure.value)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            (title to url).takeIf { bytes == 0L || bytes > MIN_BYTES }
        }.drop(show.skip).firstOrNull()
    }

    private fun test(show: Show, title: String, url: String, models: List<Model>, yamnet: Yamnet) {
        line("")
        line("== ${show.name} (${show.host}) · $title")
        line("Audio: $url")
        val a = File(context.cacheDir, "episode-a.mp3")
        val b = File(context.cacheDir, "episode-b.mp3")
        try {
            downloads.download(url, a)
            // Each second copy on a new connection: on the same one, Acast and Megaphone gave the same copy again.
            downloads.download(url, b, agent = OTHER_APP, newConnection = true)
            var truth = reference(a, b)
            if (truth == null) {
                Thread.sleep(RETRY_WAIT_MS)
                downloads.download(url, b, agent = "okhttp/4.12.0", newConnection = true)
                truth = reference(a, b)
            }
            if (truth == null) line("No reference: the downloads are the same.")
            truth?.forEach { line("Reference ${it.startMs} ${it.endMs}") }
            b.delete()

            val lengthMs = AudioDecoder.durationMs(a) ?: error("No length")
            line("Length ${lengthMs / 1000} s")
            val marks = StringBuilder()
            val loud = mutableListOf<Int>()
            val cues = models.associateWith { mutableListOf<Cue>() }
            var other = 0L
            val (_, cost) = measure.run {
                var from = 0L
                while (from < lengthMs) {
                    val to = minOf(lengthMs, from + PIECE_MS)
                    val t0 = System.currentTimeMillis()
                    val shorts = ShortList()
                    AudioDecoder.decode(a, from, to, LogMel.RATE, shorts::add)
                    val pcm = shorts.toArray().let { s -> FloatArray(s.size) { s[it] / 32768f } }
                    marks.append(yamnet.run(pcm).marks)
                    loud += seconds(pcm)
                    other += System.currentTimeMillis() - t0
                    for (m in models) {
                        val w0 = System.currentTimeMillis()
                        val c0 = Process.getElapsedCpuTime()
                        cues.getValue(m) += m.whisper.transcribe(pcm, from)
                        m.wallMs += System.currentTimeMillis() - w0
                        m.cpuMs += Process.getElapsedCpuTime() - c0
                    }
                    from = to
                }
            }
            val times = models.joinToString("; ") { m -> "${m.name} ${m.wallMs / 1000} s, CPU ${m.cpuMs / 1000} s" }
            line("Cost: $times; decode and YAMNet ${other / 1000} s. All: $cost")
            line("Marks $marks")
            line("Loud ${loud.joinToString(",")}")
            for (m in models) cues.getValue(m).forEach { c -> line("${m.name} ${c.startMs} ${c.endMs} ${c.text.trim()}") }
            summary += "${show.name} · $title: ${lengthMs / 60_000} min, " +
                (truth?.let { "${it.size} reference adverts" } ?: "no reference") + " · $times · $cost"
        } finally {
            a.delete()
            b.delete()
        }
    }

    /** The loudness of each second, in dB below full scale. */
    private fun seconds(pcm: FloatArray) = pcm.toList().chunked(LogMel.RATE).map { s ->
        val rms = sqrt(s.sumOf { (it * it).toDouble() } / s.size)
        (20 * log10(rms.coerceAtLeast(1e-6))).toInt()
    }

    /** The parts that differ between two downloads, or null when the files are the same. */
    fun reference(a: File, b: File): List<Segment>? {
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

    companion object {
        val SHOWS = listOf(
            // The owner's shows: an episode that the first test did not have.
            Show("Off Menu", "https://feeds.acast.com/public/shows/b19ac1f5-6adf-4c8b-aa1a-2af2160f99e4", "Acast", skip = 2),
            Show("Wolf & Owl", "https://feeds.megaphone.fm/GLT9487939818", "Megaphone", skip = 2),
            Show("No Such Thing As A Fish", "https://audioboom.com/channels/2399216.rss", "Audioboom", skip = 2),
            Show("The Romesh Ranganathan Show", "https://feeds.megaphone.fm/romesh", "Megaphone", skip = 2),
            Show("David Tennant Does a Podcast With…", "https://rss.pdrl.fm/b405b3/feeds.megaphone.fm/davidtennant", "Megaphone", skip = 2),
            // Shows that the first test did not have.
            Show("Elis James and John Robins", "https://feeds.acast.com/public/shows/698b89c05e0cb52f15bcde20", "Acast"),
            Show("Conan O'Brien Needs A Friend", "https://feeds.simplecast.com/dHoohVNH", "Simplecast"),
            Show("Lateral with Tom Scott", "https://feeds.megaphone.fm/lateralcast", "Megaphone"),
            Show(
                "Stuff You Missed in History Class",
                "https://www.omnycontent.com/d/playlist/e73c998e-6e60-432f-8610-ae210140c5b1/cfb428ef-eafc-44d0-9d09-ae2701747e6f/fb626e1f-112c-4246-a40d-ae2701747e7d/podcast.rss",
                "Omny",
            ),
            // A control: BBC podcasts have no adverts in the UK.
            Show("Desert Island Discs", "https://podcasts.files.bbci.co.uk/b006qnmr.rss", "BBC"),
        )
        const val MIN_BYTES = 15L shl 20
        const val PIECE_MS = 10 * 60_000L
        const val REASON = 120
        const val RETRY_WAIT_MS = 60_000L
        const val OTHER_APP = "AntennaPod/3.6.0"
        val ITEM = Regex("<item[ >](.*?)</item>", RegexOption.DOT_MATCHES_ALL)
        val TITLE = Regex("<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", RegexOption.DOT_MATCHES_ALL)
        val ENCLOSURE = Regex("<enclosure[^>]*>")
        val URL = Regex("url=\"([^\"]+)\"")
        val LENGTH = Regex("length=\"(\\d+)\"")
    }
}
