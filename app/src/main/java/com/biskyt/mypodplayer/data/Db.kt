package com.biskyt.mypodplayer.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Repeated
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.queue.QueueItem
import com.biskyt.mypodplayer.core.queue.QueueMode
import com.biskyt.mypodplayer.core.queue.ShowRule
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

@Entity(tableName = "show", indices = [Index(value = ["feedUrl"], unique = true)])
data class ShowEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val imageUrl: String? = null,
    val link: String? = null,
    val subscribed: Boolean = true,
    val subscribedAt: Long = System.currentTimeMillis(),
    val checkedAt: Long = 0,
    val checkError: String? = null,
    val queueMode: QueueMode = QueueMode.ROTATION,
    val queuePosition: Int = 3,
    val maxInQueue: Int = 0,
    val replaceOlder: Boolean = false,
    val autoDownload: Boolean = true,
    /** Downloaded episodes to keep for this show. 0 means no limit. */
    val keepDownloads: Int = 3,
    val ads: AdSettings = AdSettings(),
    /** The intro and outro clips learnt for this show. */
    val clips: List<Repeated.Clip> = emptyList(),
    /** Playback speed for this show; null uses the app's speed. */
    val speed: Float? = null,
) {
    val rule get() = ShowRule(queueMode, queuePosition, maxInQueue, replaceOlder)
}

enum class DownloadState { NONE, QUEUED, RUNNING, DONE, FAILED }

enum class AnalysisState { NONE, WAITING, RUNNING, DONE, FAILED }

@Entity(
    tableName = "episode",
    indices = [Index(value = ["showId", "guid"], unique = true), Index("publishedAt")],
    foreignKeys = [
        ForeignKey(
            entity = ShowEntity::class,
            parentColumns = ["id"],
            childColumns = ["showId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val showId: Long,
    val guid: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val publishedAt: Long = 0,
    val durationMs: Long? = null,
    val imageUrl: String? = null,
    val chaptersUrl: String? = null,
    val transcriptUrl: String? = null,
    val transcriptType: String? = null,
    val played: Boolean = false,
    val positionMs: Long = 0,
    val playedAt: Long? = null,
    val download: DownloadState = DownloadState.NONE,
    val filePath: String? = null,
    val downloadedBytes: Long = 0,
    val analysis: AnalysisState = AnalysisState.NONE,
    val analysisNote: String? = null,
    val segments: List<Segment> = emptyList(),
)

@Entity(tableName = "queue")
data class QueueEntry(@PrimaryKey val episodeId: Long, val position: Int)

/** An episode with its show's title and art, for lists. */
data class EpisodeRow(
    val id: Long,
    val showId: Long,
    val title: String,
    val showTitle: String,
    val imageUrl: String?,
    val showImageUrl: String?,
    val publishedAt: Long,
    val durationMs: Long?,
    val positionMs: Long,
    val played: Boolean,
    val download: DownloadState,
    val downloadedBytes: Long,
    val analysis: AnalysisState,
    val segments: List<Segment>,
) {
    val art get() = imageUrl ?: showImageUrl
}

class Converters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter fun adsToText(value: AdSettings): String = json.encodeToString(AdSettings.serializer(), value)

    @TypeConverter fun textToAds(value: String): AdSettings = runCatching { json.decodeFromString(AdSettings.serializer(), value) }
        .getOrDefault(AdSettings())

    @TypeConverter fun segmentsToText(value: List<Segment>): String = json.encodeToString(value)

    @TypeConverter fun textToSegments(value: String): List<Segment> = runCatching { json.decodeFromString<List<Segment>>(value) }
        .getOrDefault(emptyList())

    @TypeConverter fun clipsToText(value: List<Repeated.Clip>): String = json.encodeToString(value)

    @TypeConverter fun textToClips(value: String): List<Repeated.Clip> = runCatching { json.decodeFromString<List<Repeated.Clip>>(value) }
        .getOrDefault(emptyList())
}

private const val ROW = """
    SELECT e.id, e.showId, e.title, s.title AS showTitle, e.imageUrl, s.imageUrl AS showImageUrl, e.publishedAt,
    e.durationMs, e.positionMs, e.played, e.download, e.downloadedBytes, e.analysis, e.segments
    FROM episode e JOIN show s ON s.id = e.showId
"""

@Dao
interface ShowDao {
    @Query("SELECT * FROM show WHERE subscribed = 1 ORDER BY title COLLATE NOCASE")
    fun observeSubscribed(): Flow<List<ShowEntity>>

    @Query("SELECT * FROM show WHERE subscribed = 1")
    suspend fun subscribed(): List<ShowEntity>

    @Query("SELECT * FROM show WHERE id = :id")
    fun observe(id: Long): Flow<ShowEntity?>

    @Query("SELECT * FROM show WHERE id = :id")
    suspend fun get(id: Long): ShowEntity?

    @Query("SELECT * FROM show WHERE feedUrl = :url")
    suspend fun byUrl(url: String): ShowEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(show: ShowEntity): Long

    @Update
    suspend fun update(show: ShowEntity)

    @Query("UPDATE show SET checkError = :error WHERE id = :id")
    suspend fun setCheckError(id: Long, error: String?)

    @Query("DELETE FROM show WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episode WHERE id = :id")
    suspend fun get(id: Long): EpisodeEntity?

    @Query("SELECT * FROM episode WHERE id = :id")
    fun observe(id: Long): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episode WHERE showId = :showId")
    suspend fun forShow(showId: Long): List<EpisodeEntity>

    @Query("$ROW WHERE e.showId = :showId ORDER BY e.publishedAt DESC")
    fun observeRows(showId: Long): Flow<List<EpisodeRow>>

    @Query("$ROW WHERE e.download != 'NONE' ORDER BY e.publishedAt DESC")
    fun observeDownloads(): Flow<List<EpisodeRow>>

    @Query("$ROW JOIN queue q ON q.episodeId = e.id ORDER BY q.position")
    fun observeQueue(): Flow<List<EpisodeRow>>

    @Query("$ROW WHERE e.id = :id")
    fun observeRow(id: Long): Flow<EpisodeRow?>

    @Query("SELECT * FROM episode WHERE download = 'DONE' AND showId = :showId ORDER BY publishedAt DESC")
    suspend fun downloadedFor(showId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episode WHERE download = 'DONE' AND played = 1")
    suspend fun downloadedAndPlayed(): List<EpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(episodes: List<EpisodeEntity>): List<Long>

    @Update
    suspend fun update(episode: EpisodeEntity)

    @Query("UPDATE episode SET positionMs = :positionMs, playedAt = :at WHERE id = :id")
    suspend fun setPosition(id: Long, positionMs: Long, at: Long)

    @Query("UPDATE episode SET played = :played, positionMs = 0, playedAt = :at WHERE id = :id")
    suspend fun setPlayed(id: Long, played: Boolean, at: Long)

    @Query("UPDATE episode SET download = :state, downloadedBytes = :bytes, filePath = :path WHERE id = :id")
    suspend fun setDownload(id: Long, state: DownloadState, bytes: Long, path: String?)

    @Query("UPDATE episode SET analysis = :state, analysisNote = :note WHERE id = :id")
    suspend fun setAnalysis(id: Long, state: AnalysisState, note: String?)

    @Query("UPDATE episode SET segments = :segments, analysis = 'DONE', analysisNote = :note WHERE id = :id")
    suspend fun setSegments(id: Long, segments: List<Segment>, note: String?)

    @Query("UPDATE episode SET durationMs = :durationMs WHERE id = :id AND (durationMs IS NULL OR durationMs != :durationMs)")
    suspend fun setDuration(id: Long, durationMs: Long)
}

@Dao
interface QueueDao {
    @Query("SELECT q.episodeId, e.showId FROM queue q JOIN episode e ON e.id = q.episodeId ORDER BY q.position")
    suspend fun items(): List<QueueItem>

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Insert
    suspend fun insertAll(entries: List<QueueEntry>)

    @Transaction
    suspend fun replace(episodeIds: List<Long>) {
        clear()
        insertAll(episodeIds.mapIndexed { i, id -> QueueEntry(id, i) })
    }
}

@Database(entities = [ShowEntity::class, EpisodeEntity::class, QueueEntry::class], version = 1, exportSchema = true)
@TypeConverters(Converters::class)
abstract class PodDatabase : RoomDatabase() {
    abstract fun shows(): ShowDao

    abstract fun episodes(): EpisodeDao

    abstract fun queue(): QueueDao

    companion object {
        fun open(context: Context, inMemory: Boolean = false): PodDatabase = if (inMemory) {
            Room.inMemoryDatabaseBuilder(context, PodDatabase::class.java).allowMainThreadQueries().build()
        } else {
            Room.databaseBuilder(context, PodDatabase::class.java, "pods.db").build()
        }
    }
}
