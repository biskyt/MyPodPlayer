package com.biskyt.mypodplayer.data

import com.biskyt.mypodplayer.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

object Http {
    /** Every request says which app it is, as hosts ask. */
    val userAgent = "MyPodPlayer/${BuildConfig.VERSION_NAME} (+https://github.com/biskyt/MyPodPlayer)"

    /**
     * A plain user agent, for shows where the user turns on "Fewer adverts". Some ad servers put fewer adverts into a
     * file for a request that does not name a podcast app. It also gives the second download that the compare needs.
     */
    const val PLAIN_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    /** The user agent of a show's downloads: [PLAIN_AGENT] when the show asks for fewer adverts. */
    fun agentFor(plain: Boolean) = if (plain) PLAIN_AGENT else userAgent

    /**
     * The user agent of the compare's second download: always the other one. An ad server can choose adverts by the
     * user agent, so the other one makes different adverts more likely.
     */
    fun otherAgent(plain: Boolean) = agentFor(!plain)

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

/** The body of a reply as text. */
fun OkHttpClient.text(url: String): String = get(url).use { it.body?.string() ?: throw HttpException(it.code, "Empty reply") }
