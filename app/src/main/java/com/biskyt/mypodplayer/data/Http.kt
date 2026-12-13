package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

object Http {
    /** Every request says which app it is, as hosts ask. */
    val userAgent = "MyPodPlayer/${BuildConfig.VERSION_NAME} (+https://github.com/biskyt/MyPodPlayer)"

    /**
     * The HTTP library's own user agent, as a download tool sends it. Some ad servers put no adverts into a file for
     * a request that does not come from a listener's app. Such a download may then not count as a listen for the show.
     */
    val libraryAgent = "okhttp/${OkHttp.VERSION}"

    /** The user agent of a show's downloads: [libraryAgent] when the show asks for no inserted adverts. */
    fun agentFor(askWithoutAds: Boolean) = if (askWithoutAds) libraryAgent else userAgent

    /**
     * The user agent of the compare's second download: always the other one. An ad server chooses adverts by the
     * user agent, so the other one makes a difference more likely.
     */
    fun otherAgent(askWithoutAds: Boolean) = agentFor(!askWithoutAds)

    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val agent = request.header("User-Agent") ?: userAgent
            val builder = request.newBuilder().header("User-Agent", agent)
            // A private feed's address can hold a user name and password (https://user:pass@host/feed).
            val url = request.url
            if (url.username.isNotEmpty() && request.header("Authorization") == null) {
                builder.header("Authorization", Credentials.basic(url.username, url.password))
            }
            chain.proceed(builder.build())
        }
        .build()
}

class HttpException(val code: Int, message: String) : IOException(message)

fun OkHttpClient.get(url: String, agent: String? = null, range: String? = null): Response {
    val builder = Request.Builder().url(url)
    agent?.let { builder.header("User-Agent", it) }
    range?.let { builder.header("Range", it) }
    val response = newCall(builder.build()).execute()
    if (!response.isSuccessful) {
        response.close()
        throw HttpException(response.code, "HTTP ${response.code} from ${response.request.url.host}")
    }
    return response
}

/**
 * A client with its own connections. A host that puts adverts into files gave the same copy again on the same
 * connection, and another copy on a new one (2026-12-13). So the compare's second download and each request of the
 * ad insertion test use one. It keeps no idle connection: each one closes when its reply does.
 */
fun OkHttpClient.newConnections(): OkHttpClient = newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()

/** The body of a reply as text. */
fun OkHttpClient.text(url: String): String = get(url).use { it.body?.string() ?: throw HttpException(it.code, "Empty reply") }

/**
 * Asks for an episode's audio. Without inserted adverts, the request is a download tool's. A host that refuses that
 * request (4xx) gets the app's own request, so the download still works.
 */
fun OkHttpClient.getAudio(url: String, askWithoutAds: Boolean, range: String? = null): Response = try {
    get(url, agent = Http.agentFor(askWithoutAds), range = range)
} catch (e: HttpException) {
    if (!askWithoutAds || e.code !in 400..499) throw e
    get(url, agent = Http.userAgent, range = range)
}

/**
 * The whole file's size, from a request for its first byte: Content-Range, or Content-Length from a host that sends
 * the whole file (it is not read). 0 when the host does not say, or refuses the request.
 */
fun OkHttpClient.fileSize(url: String, agent: String): Long = runCatching {
    get(url, agent = agent, range = "bytes=0-0").use { r ->
        r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
            ?: r.header("Content-Length")?.toLongOrNull()?.takeIf { r.code == 200 }
            ?: 0L
    }
}.getOrDefault(0L)
