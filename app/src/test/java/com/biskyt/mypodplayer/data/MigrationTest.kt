package com.biskyt.mypodplayer.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.core.queue.Priorities
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A database of version 4, made from its exported schema, opened by the app's Room set-up: the queue modes become
 * priorities (versions 5 and 6), and nothing else is lost.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** The tables of a schema version, from `app/schemas` (the tests run in the app's folder). */
    private fun createVersion(db: SQLiteDatabase, version: Int) {
        val schema = Json.parseToJsonElement(File("schemas/${PodDatabase::class.qualifiedName}/$version.json").readText())
        val entities = schema.jsonObject.getValue("database").jsonObject.getValue("entities").jsonArray
        for (entity in entities) {
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            db.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                db.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        db.version = version
    }

    @Test
    fun queueModesBecomePrioritiesAndTheEpisodesStay() = runBlocking {
        val file = context.getDatabasePath(NAME).also {
            it.parentFile?.mkdirs()
            it.delete()
        }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            createVersion(db, 4)
            fun show(id: Int, mode: String) = db.execSQL(
                "INSERT INTO show (id, feedUrl, title, author, description, subscribed, subscribedAt, checkedAt, queueMode, " +
                    "queuePosition, playOrder, autoDownload, keepDownloads, ads, clips) " +
                    "VALUES ($id, 'https://$id.example', 'S$id', '', '', 1, 0, 0, '$mode', 3, 'NEWEST_FIRST', 1, 3, '{}', '[]')",
            )
            show(1, "NEXT")
            show(2, "EARLY")
            show(3, "ROTATION")
            for (e in 1..3) {
                db.execSQL(
                    "INSERT INTO episode (id, showId, guid, title, description, audioUrl, publishedAt, positionMs, played, " +
                        "download, downloadedBytes, analysis, analysisProgress, segments, requestWithoutAds) " +
                        "VALUES ($e, $e, 'g$e', 'E$e', '', 'https://a/$e.mp3', 0, 0, 0, ${if (e == 1) "'DONE', 1234" else "'NONE', 0"}, " +
                        "'NONE', 0, '${if (e == 1) SCANNED else "[]"}', 0)",
                )
                db.execSQL("INSERT INTO queue (episodeId, position) VALUES ($e, ${3 - e})")
            }
        }
        val room = Room.databaseBuilder(context, PodDatabase::class.java, NAME).allowMainThreadQueries().build()
        try {
            assertEquals(
                listOf(Priorities.ALWAYS_NEXT, Priorities.DEFAULT, Priorities.DEFAULT),
                (1L..3L).map { room.shows().get(it)!!.priority },
            )
            assertEquals(3, (1L..3L).count { room.episodes().get(it) != null })
            // Version 8: found parts get the size of the download on the phone, which they were found in.
            assertEquals(listOf(1234L, null, null), (1L..3L).map { room.episodes().get(it)!!.scannedBytes })
            // Version 10: no show is Hybrid yet, so none has a start for its new releases.
            assertEquals(listOf(null, null, null), (1L..3L).map { room.shows().get(it)!!.newSince })
            // Version 11: the indexes of the reads that the lists repeat.
            val indexes = room.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'index'").use { c ->
                generateSequence { if (c.moveToNext()) c.getString(0) else null }.toSet()
            }
            assertEquals(
                emptySet<String>(),
                setOf("index_episode_showId_publishedAt", "index_episode_download_showId", "index_episode_analysis") - indexes,
            )
            // Version 12: no kept place yet, and no feed has a tag.
            assertEquals(null, room.place().get())
            assertEquals(listOf(null, null, null), (1L..3L).map { room.shows().get(it)!!.etag })
            // The queue keeps its order, in turn order.
            assertEquals(
                listOf(3L to 0L, 2L to Priorities.STEP, 1L to 2 * Priorities.STEP),
                room.queue().items().map { it.episodeId to it.turn },
            )
        } finally {
            room.close()
        }
    }

    private companion object {
        const val SCANNED = "[{\"startMs\":0,\"endMs\":30000,\"kind\":\"INTRO\",\"source\":\"REPEATED\"}]"
        const val NAME = "migration-test.db"
    }
}
