package com.biskyt.mypodplayer.importer

import android.content.Context
import android.net.Uri
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.backup.openOrThrow
import com.biskyt.mypodplayer.core.feed.Opml
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The outcome of an OPML import, for the screen: the podcasts added, and the titles of the feeds that failed. */
data class ImportReport(val shows: Int, val failedShows: List<String>)

/** OPML import and export: every podcast app can read and write it. */
object OpmlFiles {
    suspend fun import(context: Context, container: AppContainer, uri: Uri, onShow: (String) -> Unit): ImportReport {
        val entries = withContext(Dispatchers.IO) {
            context.openOrThrow(uri).use(Opml::parse)
        }
        val (added, failed) = subscribeAll(container, entries.mapIndexed { i, e -> i.toLong() to e }, addNewest = true, onShow)
        return ImportReport(added.size, failed)
    }

    suspend fun export(context: Context, container: AppContainer, uri: Uri) = withContext(Dispatchers.IO) {
        val text = Opml.write(container.db.shows().subscribed().map { Opml.Entry(it.title, it.feedUrl) })
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
            ?: throw IOException("Cannot write the file")
    }
}
