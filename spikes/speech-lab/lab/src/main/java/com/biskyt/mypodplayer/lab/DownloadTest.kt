package com.biskyt.mypodplayer.lab

import android.content.Context
import com.biskyt.mypodplayer.core.ads.Segment
import java.io.File
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The second-download test (2026-12-13): which way of making the second download gives other adverts. For each
 * episode of advert test 2, the first copy uses the lab's user agent. Then six second copies, one after another:
 * the same connection with the same agent, a new connection at once with each agent, and a new connection with
 * another agent after a wait of 10, 30 and 60 s. For each, it says whether the copy is the same byte for byte, and
 * else which parts of the audio differ.
 */
class DownloadTest(
    private val context: Context,
    private val http: OkHttpClient,
    private val advertTest: AdvertTest,
    private val line: (String) -> Unit,
    private val summary: MutableList<String>,
) {
    private class Way(val name: String, val newConnection: Boolean, val waitMs: Long, val agent: String)

    /** The connection that each download read its file from (the last one, after redirects). */
    private var connection: String = "?"
    private val connections = HashMap<Connection, Int>()

    private val listener = object : EventListener() {
        override fun connectionAcquired(call: Call, connection: Connection) {
            val n = synchronized(connections) { connections.getOrPut(connection) { connections.size + 1 } }
            this@DownloadTest.connection = "#$n ${call.request().url.host}" + if (connection.route().proxy != Proxy.NO_PROXY) " via proxy" else ""
        }
    }

    fun run() {
        val shared = http.newBuilder().connectionPool(ConnectionPool()).eventListener(listener).build()
        for (show in AdvertTest.SHOWS) {
            line("")
            val episode = runCatching { advertTest.episode(show) }.getOrElse {
                line("== ${show.name}: the feed failed: ${it.message}")
                null
            } ?: continue
            line("== ${show.name} (${show.host}) · ${episode.first}")
            val a = File(context.cacheDir, "copy-a.mp3")
            val b = File(context.cacheDir, "copy-b.mp3")
            try {
                download(shared, episode.second, a, LAB)
                line("First copy: ${a.length()} bytes, $LAB, connection $connection")
                val results = WAYS.map { way ->
                    if (way.waitMs > 0) Thread.sleep(way.waitMs)
                    val client = if (way.newConnection) http.newBuilder().connectionPool(ConnectionPool()).eventListener(listener).build() else shared
                    val result = runCatching {
                        download(client, episode.second, b, way.agent)
                        describe(a, b)
                    }.getOrElse { "failed: ${it.message}" }
                    line("  ${way.name}: $result (connection $connection)")
                    "${way.name.substringBefore(':')}: ${result.substringBefore(';')}"
                }
                summary += "${show.name}: " + results.joinToString(" | ")
            } finally {
                a.delete()
                b.delete()
            }
        }
    }

    private fun describe(a: File, b: File): String {
        val parts: List<Segment> = advertTest.reference(a, b) ?: return "SAME bytes"
        val seconds = parts.sumOf { it.endMs - it.startMs } / 1000
        val sizes = "${b.length() - a.length()} bytes longer"
        return if (parts.isEmpty()) "DIFFERENT bytes, no different audio; $sizes" else
            "DIFFERENT: ${parts.size} parts, $seconds s (" + parts.joinToString { "${it.startMs / 1000}–${it.endMs / 1000} s" } + "); $sizes"
    }

    private fun download(client: OkHttpClient, url: String, file: File, agent: String) {
        client.newCall(Request.Builder().url(url).header("User-Agent", agent).build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            file.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
    }

    private companion object {
        const val LAB = "SpeechLab/0.1 (MyPodPlayer test app)"
        val WAYS = listOf(
            Way("1: same connection, at once, same agent", false, 0, LAB),
            Way("2: new connection, at once, same agent", true, 0, LAB),
            Way("3: new connection, at once, AntennaPod agent (advert test 2's way)", true, 0, AdvertTest.OTHER_APP),
            Way("4: new connection, after 10 s, AntennaPod agent", true, 10_000, AdvertTest.OTHER_APP),
            Way("5: new connection, after 30 s, AntennaPod agent", true, 30_000, AdvertTest.OTHER_APP),
            Way("6: new connection, after 60 s, AntennaPod agent", true, 60_000, AdvertTest.OTHER_APP),
        )
    }
}
