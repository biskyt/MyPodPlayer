package com.biskyt.mypodplayer.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.edit
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The podcasts' and episodes' pictures for Android Auto and the player's notification (the owner, 2026-12-29: the car
 * showed them slowly). They got the feeds' web addresses, so each one downloaded every full-size picture itself. Here
 * they get a small copy, made from the picture that the app's screens keep on the phone.
 *
 * Other apps can open it, as Android Auto must. An address has a code made from the picture's web address and a secret
 * of this install, so no app can find out which podcasts the user has. A new picture also gets a new address.
 */
class ArtProvider : ContentProvider() {
    /** One clean-up of the copies at a time. */
    private val cleaning = Mutex()

    override fun onCreate() = true

    override fun getType(uri: Uri) = "image/jpeg"

    /**
     * The copy, when there is one, also when the feed has a new picture since: the car can still ask for the old one.
     * Else a pipe that a job in the background fills. This thread is one of the few that also bring the car's play and
     * pause, so it must not wait for a download.
     */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = context?.applicationContext as? PodApp
        val code = uri.lastPathSegment.orEmpty()
        if (app == null || mode != "r" || !CODE.matches(code)) throw FileNotFoundException(uri.toString())
        // Android can ask for a picture before the app's onCreate, when it starts the app only for that.
        val container = runBlocking { app.ready.await() }
        val file = File(File(app.cacheDir, "art").apply { mkdirs() }, "$code.jpg")
        if (file.exists()) {
            if (System.currentTimeMillis() - file.lastModified() > RENEW_MS) {
                // The next look is in a week, also when this one fails. The old copy stays until there is a new one.
                file.setLastModified(System.currentTimeMillis())
                container.scope.launch(Dispatchers.IO) { orNothing { webAddress(app, uri)?.let { save(app, it, file, fresh = true) } } }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val url = runBlocking { webAddress(app, uri) } ?: throw FileNotFoundException(uri.toString())
        val (read, write) = ParcelFileDescriptor.createPipe()
        container.scope.launch(Dispatchers.IO) {
            orNothing {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    if (save(app, url, file)) file.inputStream().use { it.copyTo(out) }
                }
            }
        }
        return read
    }

    /** Runs [work]. It can fail when the reader went away or the phone has no room: the car then shows no new picture. */
    private inline fun orNothing(work: () -> Unit) = try {
        work()
    } catch (_: IOException) {
        Unit
    }

    /** The web address of the picture of [uri]'s podcast or episode. Null when [uri] is not for its picture as it is now. */
    private suspend fun webAddress(app: PodApp, uri: Uri): String? {
        val (kind, id, code) = uri.pathSegments.takeIf { it.size == 3 } ?: return null
        val number = id.toLongOrNull() ?: return null
        val url = when (kind) {
            SHOW -> app.container.db.shows().get(number)?.imageUrl
            EPISODE -> app.container.db.episodes().get(number)?.imageUrl
            else -> null
        }
        return url?.takeIf { codeOf(app, it) == code }
    }

    /**
     * Makes the small copy of the picture at [url], from the phone's kept pictures when it is there. [fresh]: from the
     * web, as a podcast can put a new picture at the same address.
     */
    private suspend fun save(context: Context, url: String, file: File, fresh: Boolean = false): Boolean {
        val policy = if (fresh) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED
        val request = ImageRequest.Builder(context).data(url).size(SIZE_PX).precision(Precision.INEXACT).allowHardware(false)
            .memoryCachePolicy(policy).diskCachePolicy(policy).build()
        val picture = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return false
        val decoded = picture.image.toBitmap()
        // A JPEG has no transparency: without a background, the clear parts of a logo become black.
        val opaque = createBitmap(decoded.width, decoded.height).applyCanvas {
            drawColor(Color.WHITE)
            drawBitmap(decoded, 0f, 0f, null)
        }
        // A file of its own first: two readers can ask for the same picture at the same time.
        val part = File.createTempFile("art", ".part", file.parentFile)
        val saved = part.outputStream().use { opaque.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) } && part.renameTo(file)
        if (!saved) part.delete()
        cleaning.withLock {
            // Each time is read once: another job can change the folder during the sort.
            file.parentFile?.listFiles().orEmpty().map { it to it.lastModified() }
                .sortedByDescending { it.second }.drop(MOST_FILES).forEach { it.first.delete() }
        }
        return saved
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? =
        null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        private const val SHOW = "show"
        private const val EPISODE = "episode"

        /** Large enough for the car's player screen. */
        private const val SIZE_PX = 512
        private const val QUALITY = 88
        private const val MOST_FILES = 500
        private const val RENEW_MS = 7 * 24 * 3_600_000L
        private val CODE = Regex("[0-9a-f]{32}")

        fun uriOf(context: Context, show: ShowEntity): Uri? = show.imageUrl?.let { uri(context, SHOW, show.id, it) }

        /** The episode's own picture, else its show's. */
        fun uriOf(context: Context, episode: EpisodeEntity, show: ShowEntity?): Uri? =
            episode.imageUrl?.let { uri(context, EPISODE, episode.id, it) } ?: show?.let { uriOf(context, it) }

        private fun uri(context: Context, kind: String, id: Long, url: String): Uri = Uri.Builder()
            .scheme("content").authority("${context.packageName}.art")
            .appendPath(kind).appendPath("$id").appendPath(codeOf(context, url)).build()

        private fun codeOf(context: Context, url: String): String {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret(context).toByteArray(), "HmacSHA256")) }
            return mac.doFinal(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        }

        /** This install's secret, made once. */
        @Synchronized
        private fun secret(context: Context): String {
            val prefs = context.getSharedPreferences("art", Context.MODE_PRIVATE)
            return prefs.getString("secret", null) ?: UUID.randomUUID().toString().also { prefs.edit { putString("secret", it) } }
        }
    }
}
