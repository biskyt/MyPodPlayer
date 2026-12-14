package com.biskyt.mypodplayer.backup

import android.app.backup.BackupManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where backups go (the owner, 2026-12-13):
 * - the latest one in the app's files, which Android's own backup copies to the user's Google account (see
 *   `res/xml/data_extraction_rules.xml`), and which a new install offers to restore;
 * - a dated copy in Download/MyPodPlayer, the newest [KEEP] of them (Android 10 and later; before it, the app's own
 *   folder on the phone's storage).
 */
object BackupFiles {
    private const val KEEP = 5
    private const val FOLDER = "MyPodPlayer"
    private const val PREFIX = "MyPodPlayer-backup-"

    fun latest(context: Context) = File(context.filesDir, "backup/latest.json.gz")

    /**
     * Saves [backup]: whole in the app's files (and so in Android's backup), and with no feed passwords in the
     * shared Download folder, which other apps can read.
     */
    suspend fun save(context: Context, backup: AppBackup) = withContext(Dispatchers.IO) {
        val bytes = AppBackup.encode(backup)
        val latest = AtomicFile(latest(context).apply { parentFile?.mkdirs() })
        val out = latest.startWrite()
        try {
            out.write(bytes)
            latest.finishWrite(out)
        } catch (e: IOException) {
            latest.failWrite(out)
            throw e
        }
        runCatching { saveCopy(context, AppBackup.encode(withoutPasswords(backup))) }
        BackupManager(context).dataChanged()
    }

    private fun saveCopy(context: Context, bytes: ByteArray) {
        val name = "$PREFIX${LocalDate.now()}.json.gz"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val where = "${MediaStore.Downloads.RELATIVE_PATH} = ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
            val args = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/", "$PREFIX%")
            // Today's copy is replaced; the app sees only the copies that it made itself.
            resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "$where AND ${MediaStore.Downloads.DISPLAY_NAME} = ?", args + name)
            val uri = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/gzip")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/")
                },
            ) ?: return
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            val old = buildList {
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    where,
                    args,
                    "${MediaStore.Downloads.DISPLAY_NAME} DESC",
                )?.use { c -> while (c.moveToNext()) add(c.getLong(0)) }
            }.drop(KEEP)
            old.forEach { resolver.delete(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.toString()), null, null) }
        } else {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
            dir.listFiles { f -> f.name.startsWith(PREFIX) }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        }
    }

    suspend fun read(context: Context, uri: Uri): AppBackup = withContext(Dispatchers.IO) {
        context.openOrThrow(uri).use(AppBackup::decode)
    }

    /** The backup that Android brought back to a new install, if the app has no podcasts and did not offer it yet. */
    suspend fun offered(context: Context, hasShows: Boolean): AppBackup? = withContext(Dispatchers.IO) {
        if (hasShows) return@withContext null
        val backup = latest(context).takeIf { it.exists() }?.let { f -> runCatching { f.inputStream().use(AppBackup::decode) }.getOrNull() }
        backup?.takeIf { offerFile(context).takeIf { it.exists() }?.readText() != it.madeAt.toString() }
    }

    /** Notes that [backup] was offered, so that the question does not come again at each start. */
    suspend fun markOffered(context: Context, backup: AppBackup) = withContext(Dispatchers.IO) {
        offerFile(context).writeText(backup.madeAt.toString())
    }

    /** Outside backup/, so that Android's backup does not copy it. */
    private fun offerFile(context: Context) = File(context.filesDir, "restore-offered.txt")

    /** A feed address can hold a user name and password (a paid ad-free feed): they are left out. */
    internal fun withoutPasswords(backup: AppBackup): AppBackup {
        fun clean(url: String) = USER_INFO.replace(url, "://")
        return backup.copy(
            shows = backup.shows.map { it.copy(feedUrl = clean(it.feedUrl)) },
            queue = backup.queue.map { it.copy(feedUrl = clean(it.feedUrl)) },
        )
    }

    private val USER_INFO = Regex("://[^/@]+@")
}

/** Opens a file that the user chose, or says that it cannot. */
fun Context.openOrThrow(uri: Uri): java.io.InputStream = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
