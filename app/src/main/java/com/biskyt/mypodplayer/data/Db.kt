package com.biskyt.mypodplayer.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.MapColumn
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Repeated
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.queue.CatchUpEpisode
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.core.queue.QueueItem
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
    /** How often the show's episodes play ([Priorities]): [Priorities.ALWAYS_NEXT], or 1 (most often) to 5. */
    @ColumnInfo(defaultValue = "3") val priority: Int = Priorities.DEFAULT,
    @ColumnInfo(defaultValue = "NEWEST_FIRST") val playOrder: PlayOrder = PlayOrder.NEWEST_FIRST,
    val autoDownload: Boolean = true,
    /** The unplayed episodes to keep downloaded (`CatchUp.ready`), from 1. */
    val keepDownloads: Int = DEFAULT_KEEP,
    val ads: AdSettings = AdSettings(),
    /** The intro and outro clips learnt for this show. */
    val clips: List<Repeated.Clip> = emptyList(),
    /** Playback speed for this show; null uses the app's speed. */
    val speed: Float? = null,
    /** The turn of the show's episode that played last (database version 9): it counts as the show's turn. */
    val lastTurn: Long? = null,
    /**
     * A Hybrid show's first new release ([PlayOrder.HYBRID], database version 10): its episodes from this date on
     * are new, and the older ones are its back catalogue. Set when the show changes to Hybrid, to its newest episode's.
     */
    val newSince: Long? = null,
    /**
     * What the feed's host said of the feed's file at the last whole read (database version 12): the next check asks
     * only for a file that changed since ([FeedRepository.refreshAll]). Null: the host gave none.
     */
    val etag: String? = null,
    val lastModified: String? = null,
    /** When the feed's whole file was last read: after [FULL_CHECK_MS], a check reads it whole again. */
    @ColumnInfo(defaultValue = "0") val fetchedAt: Long = 0,
) {
    val rule get() = ShowRule(priority, lastTurn)
}

/** A check asks a host only for a changed feed for this long after the last whole read: then it reads it whole again. */
const val FULL_CHECK_MS = 7 * 86_400_000L

/** A download that failed all its tries is tried again by the next top-up after this time: 6 hours. */
const val RETRY_FAILED_MS = 6 * 3_600_000L

/** The episodes that a podcast keeps downloaded unless the user chooses another number. */
const val DEFAULT_KEEP = 3

/** REMOVED: the user deleted the download. The automatic downloads leave it, until the user downloads it again. */
enum class DownloadState { NONE, QUEUED, RUNNING, DONE, FAILED, REMOVED }

enum class AnalysisState { NONE, WAITING, RUNNING, DONE, FAILED }

@Entity(
    tableName = "episode",
    indices = [
        Index(value = ["showId", "guid"], unique = true),
        Index("publishedAt"),
        // Database version 11. The lists read again after each saved place and each progress report.
        // A show's page comes in its order, with no sort of the show's episodes.
        Index("showId", "publishedAt"),
        // The downloads (a few of thousands of episodes): each poster's count, the stored bytes, what to scan. Without
        // it, each of these reads went through every episode's row, with its description.
        Index("download", "showId"),
        // The scans that wait or run.
        Index("analysis"),
    ],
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
    /** The download used "Request without ad insertion" (the host took that request). */
    @ColumnInfo(defaultValue = "0") val requestWithoutAds: Boolean = false,
    /** Why the last download failed, and when: the top-up tries a failed download again after [RETRY_FAILED_MS]. */
    val downloadError: String? = null,
    val failedAt: Long? = null,
    val analysis: AnalysisState = AnalysisState.NONE,
    /** While a check runs: its step. After it: the time of each step, and why a step failed. */
    val analysisNote: String? = null,
    /** While a check runs: how far it is, from 0 to 1. */
    @ColumnInfo(defaultValue = "0") val analysisProgress: Float = 0f,
    val segments: List<Segment> = emptyList(),
    /**
     * The scan level that the user chose in the episode's menu (a light or full scan), in place of the podcast's. The
     * scan of this episode uses it ([AdSettings.forEpisode]). Null: the podcast's level.
     */
    val scanLevel: AdSettings.Scan? = null,
    /**
     * The size of the file in which [segments] were found. A new download of the same size is the same file, so its
     * parts stay with no new scan (the owner, 2026-12-14). Null: not known (found before 1.0.7, or none).
     */
    val scannedBytes: Long? = null,
    /** The download is a new copy with other inserted adverts: the next scan only compares, and moves the parts ([ShowTime]). */
    @ColumnInfo(defaultValue = "0") val moveMarkers: Boolean = false,
)

/**
 * The player's place while it plays (database version 12), saved each few seconds. No list reads this table, so a save
 * here makes no list read again, as a save in the episode table does. The episode's own place is saved at a pause, at
 * a change of episode and when the player ends. After the app's process ended while it played, this row has the later
 * place (`PodDatabase.KeepPlace`).
 */
@Entity(tableName = "place")
data class SavedPlace(@PrimaryKey val episodeId: Long, val positionMs: Long, val at: Long)

@Entity(tableName = "queue")
data class QueueEntry(
    @PrimaryKey val episodeId: Long,
    val position: Int,
    /** The episode's turn in the rotation ([QueuePlanner]): the queue is in turn order, apart from the user's moves. */
    @ColumnInfo(defaultValue = "0") val turn: Long = 0,
    /** The user put the episode here (database version 9): the rules' changes do not move it ([QueueItem.pinned]). */
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
)

/** What a backup keeps of an episode (no description: the feed gives it again). */
data class EpisodeState(
    val id: Long,
    val showId: Long,
    val guid: String,
    val title: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val played: Boolean,
    val positionMs: Long,
    val playedAt: Long?,
    val download: DownloadState,
    val segments: List<Segment>,
    val scanLevel: AdSettings.Scan?,
    val scannedBytes: Long?,
)

/**
 * The reads that the lists repeat, and the reads when the app opens: `IndexTest` checks that each one uses an index.
 */
internal object Reads {
    private const val HAS_DOWNLOAD = "download IN ('QUEUED', 'RUNNING', 'DONE')"

    const val DOWNLOADED_COUNTS = "SELECT showId, COUNT(*) AS n FROM episode WHERE download = 'DONE' GROUP BY showId"
    const val SHOWS_WITH_DOWNLOADS = "SELECT DISTINCT showId FROM episode WHERE download = 'DONE' AND played = 0"
    const val STORED_BYTES = "SELECT COALESCE(SUM(downloadedBytes), 0) FROM episode WHERE download = 'DONE'"
    const val DOWNLOADS_NOT_QUEUED = "SELECT id FROM episode WHERE $HAS_DOWNLOAD AND id NOT IN (SELECT episodeId FROM queue)"
    const val SHOWS_TO_QUEUE =
        "SELECT DISTINCT showId FROM episode WHERE $HAS_DOWNLOAD AND played = 0 AND id NOT IN (SELECT episodeId FROM queue)"
    const val WITH_FILES = "SELECT id FROM episode WHERE download IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')"
    const val UNSCANNED = "SELECT id FROM episode WHERE download = 'DONE' AND analysis NOT IN ('DONE', 'RUNNING')"
    const val SCANNING = "SELECT id FROM episode WHERE analysis = 'RUNNING'"
    const val NEXT_SCAN = "SELECT e.id FROM episode e LEFT JOIN queue q ON q.episodeId = e.id " +
        "WHERE e.analysis = 'WAITING' AND e.download = 'DONE' ORDER BY q.position IS NULL, q.position, e.id LIMIT 1"
    const val UNFINISHED = "SELECT * FROM episode WHERE analysis IN ('RUNNING', 'WAITING') OR download IN ('RUNNING', 'QUEUED')"

    /** An episode with its show's title and art ([EpisodeRow]). */
    const val ROW = """
        SELECT e.id, e.showId, e.title, s.title AS showTitle, e.imageUrl, s.imageUrl AS showImageUrl, e.publishedAt,
        e.durationMs, e.positionMs, e.played, e.download, e.downloadedBytes, e.sizeBytes, e.downloadError, e.analysis,
        e.analysisNote, e.analysisProgress, e.segments
        FROM episode e JOIN show s ON s.id = e.showId
    """
    const val SHOW_ROWS = "$ROW WHERE e.showId = :showId ORDER BY e.publishedAt DESC"
}

/** The columns of an [EpisodeBrief], of the episode table as `e`. */
private const val BRIEF = "SELECT e.id, e.showId, e.publishedAt, e.played, e.download, e.failedAt FROM episode e"

private const val READINESS =
    "SELECT q.episodeId AS id, e.download = 'DONE' AS ready FROM queue q JOIN episode e ON e.id = q.episodeId ORDER BY q.position"

/** An episode in Up next, and whether it can play: its download is done. */
data class QueuedEpisode(val id: Long, val ready: Boolean)

/** What the queue and the downloads need of an episode. */
data class EpisodeBrief(
    val id: Long,
    val showId: Long,
    val publishedAt: Long,
    val played: Boolean,
    val download: DownloadState,
    val failedAt: Long?,
) {
    fun forCatchUp() = CatchUpEpisode(id, publishedAt, played)
}

/** What a check of a feed compares with the feed's episodes: no descriptions and no found parts. */
data class KnownEpisode(
    val id: Long,
    val guid: String,
    val title: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val chaptersUrl: String?,
    val transcriptUrl: String?,
    val transcriptType: String?,
)

/** The most values in one SQL statement: below SQLite's limit of 999 before Android 11. */
const val SQL_CHUNK = 900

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
    val sizeBytes: Long?,
    val downloadError: String?,
    val analysis: AnalysisState,
    val analysisNote: String?,
    val analysisProgress: Float,
    val segments: List<Segment>,
) {
    val art get() = imageUrl ?: showImageUrl

    /** Why the last download failed, while it stays failed. */
    val failureReason get() = downloadError?.takeIf { download == DownloadState.FAILED }
}

class Converters {
    private val json = Json { ignoreUnknownKeys = true }

    @TypeConverter fun adsToText(value: AdSettings): String = json.encodeToString(AdSettings.serializer(), value)

    @TypeConverter fun textToAds(value: String): AdSettings = runCatching { json.decodeFromString(AdSettings.serializer(), value) }
        .getOrDefault(AdSettings())

    @TypeConverter fun segmentsToText(value: List<Segment>): String = json.encodeToString(value)

    @TypeConverter fun textToSegments(value: String): List<Segment> = list(value)

    @TypeConverter fun clipsToText(value: List<Repeated.Clip>): String = json.encodeToString(value)

    @TypeConverter fun textToClips(value: String): List<Repeated.Clip> = list(value)

    /** An empty list has no JSON to read: a list reads thousands of episodes, and most have no found parts. */
    private inline fun <reified T> list(value: String): List<T> =
        if (value == "[]") emptyList() else runCatching { json.decodeFromString<List<T>>(value) }.getOrDefault(emptyList())
}

@Dao
interface ShowDao {
    /** Notes the turn of the show's episode that played, when it is later than the one noted. */
    @Query("UPDATE show SET lastTurn = :turn WHERE id = :showId AND (lastTurn IS NULL OR lastTurn < :turn)")
    suspend fun notePlayedTurn(showId: Long, turn: Long)

    @Query("SELECT * FROM show WHERE subscribed = 1 ORDER BY title COLLATE NOCASE")
    fun observeSubscribed(): Flow<List<ShowEntity>>

    @Query("SELECT * FROM show WHERE subscribed = 1")
    suspend fun subscribed(): List<ShowEntity>

    @Query("SELECT * FROM show WHERE id = :id")
    fun observe(id: Long): Flow<ShowEntity?>

    @Query("SELECT * FROM show WHERE id = :id")
    suspend fun get(id: Long): ShowEntity?

    @Query("SELECT * FROM show WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<ShowEntity>

    @Query("SELECT * FROM show WHERE feedUrl = :url")
    suspend fun byUrl(url: String): ShowEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(show: ShowEntity): Long

    @Update
    suspend fun update(show: ShowEntity)

    /** A check found the feed's file not changed: only the check's time and result are saved. */
    @Query("UPDATE show SET checkedAt = :at, checkError = NULL WHERE id = :id")
    suspend fun setChecked(id: Long, at: Long)

    @Query("UPDATE show SET checkError = :error WHERE id = :id")
    suspend fun setCheckError(id: Long, error: String?)

    @Query("DELETE FROM show WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM show WHERE subscribed = 1)")
    suspend fun any(): Boolean
}

@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episode WHERE id = :id")
    suspend fun get(id: Long): EpisodeEntity?

    @Query("SELECT * FROM episode WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<EpisodeEntity>

    /** The newest unplayed episode whose title has [words], for a voice search. */
    @Query("SELECT * FROM episode WHERE played = 0 AND title LIKE '%' || :words || '%' ORDER BY publishedAt DESC LIMIT 1")
    suspend fun newestUnplayedTitled(words: String): EpisodeEntity?

    /** A show's newest unplayed episodes, for Android Auto's lists. */
    @Query("SELECT * FROM episode WHERE showId = :showId AND played = 0 ORDER BY publishedAt DESC LIMIT :limit")
    suspend fun newestUnplayed(showId: Long, limit: Int): List<EpisodeEntity>

    /** The same for a show that plays its oldest episodes first. */
    @Query("SELECT * FROM episode WHERE showId = :showId AND played = 0 ORDER BY publishedAt LIMIT :limit")
    suspend fun oldestUnplayed(showId: Long, limit: Int): List<EpisodeEntity>

    /** The shows with an unplayed download, for Android Auto's Downloaded tab. */
    @Query(Reads.SHOWS_WITH_DOWNLOADS)
    suspend fun showsWithDownloads(): List<Long>

    @Query("SELECT * FROM episode WHERE id = :id")
    fun observe(id: Long): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episode WHERE showId = :showId")
    suspend fun forShow(showId: Long): List<EpisodeEntity>

    /** Only what the queue and the downloads need of each episode: no descriptions and no found parts. */
    @Query("$BRIEF WHERE e.showId IN (:showIds)")
    suspend fun briefs(showIds: List<Long>): List<EpisodeBrief>

    @Query("$BRIEF WHERE e.id IN (:ids)")
    suspend fun briefsOf(ids: List<Long>): List<EpisodeBrief>

    /** A show's episodes as a check of its feed needs them ([KnownEpisode]). */
    @Query(
        "SELECT id, guid, title, audioUrl, publishedAt, durationMs, chaptersUrl, transcriptUrl, transcriptType " +
            "FROM episode WHERE showId = :showId",
    )
    suspend fun known(showId: Long): List<KnownEpisode>

    /** Saves what a feed changed of an episode: only [KnownEpisode]'s columns are written. */
    @Update(entity = EpisodeEntity::class)
    suspend fun update(episode: KnownEpisode)

    /** How many episodes of each show are downloaded, for the poster on Podcasts. Shows with none are left out. */
    @Query(Reads.DOWNLOADED_COUNTS)
    fun observeDownloadedCounts(): Flow<
        Map<
            @MapColumn(columnName = "showId")
            Long,
            @MapColumn(columnName = "n")
            Int
            >
        >

    @Query(Reads.SHOW_ROWS)
    fun observeRows(showId: Long): Flow<List<EpisodeRow>>

    @Query("${Reads.ROW} JOIN queue q ON q.episodeId = e.id ORDER BY q.position")
    fun observeQueue(): Flow<List<EpisodeRow>>

    @Query("${Reads.ROW} WHERE e.id = :id")
    fun observeRow(id: Long): Flow<EpisodeRow?>

    @Query("SELECT * FROM episode WHERE download = 'DONE' AND showId = :showId ORDER BY publishedAt DESC")
    suspend fun downloadedFor(showId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episode WHERE download = 'DONE' AND played = 1")
    suspend fun downloadedAndPlayed(): List<EpisodeEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(episodes: List<EpisodeEntity>): List<Long>

    @Query("UPDATE episode SET positionMs = :positionMs, playedAt = :at WHERE id = :id")
    suspend fun setPosition(id: Long, positionMs: Long, at: Long)

    @Query("UPDATE episode SET played = :played, positionMs = 0, playedAt = :at WHERE id IN (:ids)")
    suspend fun setPlayedAll(ids: List<Long>, played: Boolean, at: Long)

    @Query("UPDATE episode SET download = :state, downloadedBytes = :bytes, filePath = :path WHERE id = :id")
    suspend fun setDownload(id: Long, state: DownloadState, bytes: Long, path: String?)

    /** A stopped download waits for its next try, only while it runs: a delete by the user must stay. */
    @Query("UPDATE episode SET download = 'QUEUED', downloadedBytes = :bytes WHERE id = :id AND download = 'RUNNING'")
    suspend fun requeue(id: Long, bytes: Long)

    @Query(
        "UPDATE episode SET download = 'DONE', downloadedBytes = :bytes, filePath = :path, downloadError = NULL, failedAt = NULL WHERE id = :id"
    )
    suspend fun setDownloaded(id: Long, bytes: Long, path: String)

    @Query("UPDATE episode SET download = 'FAILED', downloadedBytes = 0, downloadError = :error, failedAt = :at WHERE id = :id")
    suspend fun setDownloadFailed(id: Long, error: String, at: Long)

    @Query("UPDATE episode SET requestWithoutAds = :value WHERE id = :id")
    suspend fun setRequestWithoutAds(id: Long, value: Boolean)

    @Query("UPDATE episode SET analysis = :state, analysisNote = :note, analysisProgress = 0 WHERE id = :id")
    suspend fun setAnalysis(id: Long, state: AnalysisState, note: String?)

    /** Many scans wait, in one write: each write makes the lists read again. */
    @Query("UPDATE episode SET analysis = 'WAITING', analysisNote = NULL, analysisProgress = 0 WHERE id IN (:ids)")
    suspend fun setScansWaiting(ids: List<Long>)

    @Query("UPDATE episode SET scanLevel = :level WHERE id = :id")
    suspend fun setScanLevel(id: Long, level: AdSettings.Scan?)

    /** The podcast's scan level changed: its episodes follow it again, also those that the user scanned from the menu. */
    @Query("UPDATE episode SET scanLevel = NULL WHERE showId IN (:showIds) AND scanLevel IS NOT NULL")
    suspend fun clearScanLevels(showIds: List<Long>)

    /** Many downloads wait, in one write. Gives nothing: read [showIdsOf] for their shows. */
    @Query("UPDATE episode SET download = 'QUEUED', downloadedBytes = 0, filePath = NULL WHERE id IN (:ids)")
    suspend fun setDownloadsWaiting(ids: List<Long>)

    /** How many episodes in Up next are in [states] of their scan. */
    @Query("SELECT COUNT(*) FROM episode e JOIN queue q ON q.episodeId = e.id WHERE e.analysis IN (:states)")
    fun observeQueuedScans(states: List<AnalysisState>): Flow<Int>

    /** The episodes that a backup keeps: with a state of their own (played, a place, deleted, found parts) or in Up next. */
    @Query(
        "SELECT id, showId, guid, title, audioUrl, publishedAt, durationMs, played, positionMs, playedAt, download, segments, " +
            "scanLevel, scannedBytes " +
            "FROM episode WHERE played = 1 OR positionMs > 0 OR download = 'REMOVED' OR segments != '[]' " +
            "OR id IN (SELECT episodeId FROM queue)",
    )
    suspend fun withState(): List<EpisodeState>

    @Query(Reads.DOWNLOADS_NOT_QUEUED)
    suspend fun downloadsNotQueued(): List<Long>

    /** The shows with an unplayed download that is not in Up next: a repair when the app opens, most times none. */
    @Query(Reads.SHOWS_TO_QUEUE)
    suspend fun showsToQueue(): List<Long>

    /** The episodes that can have files: downloaded, downloading, waiting to, or failed (a part to go on from). */
    @Query(Reads.WITH_FILES)
    suspend fun idsWithFiles(): List<Long>

    @Query(Reads.SCANNING)
    suspend fun scanning(): List<Long>

    @Update
    suspend fun updateAll(episodes: List<EpisodeEntity>)

    @Query("SELECT DISTINCT showId FROM episode WHERE id IN (:ids)")
    suspend fun showIdsOf(ids: List<Long>): List<Long>

    /** Downloads with no finished scan, and none that runs now: never scanned, waiting or failed. */
    @Query(Reads.UNSCANNED)
    suspend fun unscanned(): List<Long>

    @Query(Reads.STORED_BYTES)
    fun observeStoredBytes(): Flow<Long>

    /** The next scan: a waiting download, in the queue's order first, then the others. */
    @Query(Reads.NEXT_SCAN)
    suspend fun nextScan(): Long?

    /** Scans that a stopped worker left as running wait again. Only one scan worker runs, so they are not running. */
    @Query("UPDATE episode SET analysis = 'WAITING', analysisProgress = 0 WHERE analysis = 'RUNNING'")
    suspend fun restartRunningScans()

    /** A scan that Android stopped waits again. Only while it runs: a stop of all scans by the user must stay. */
    @Query("UPDATE episode SET analysis = 'WAITING', analysisProgress = 0 WHERE id = :id AND analysis = 'RUNNING'")
    suspend fun scanWaitsAgain(id: Long)

    /** Every scan that waits or runs goes back to "not scanned". Finished scans keep their results. */
    @Query("UPDATE episode SET analysis = 'NONE', analysisNote = NULL, analysisProgress = 0 WHERE analysis IN ('WAITING', 'RUNNING')")
    suspend fun stopAllScans()

    /** A download that goes takes its waiting scan with it. */
    @Query(
        "UPDATE episode SET analysis = 'NONE', analysisNote = NULL, analysisProgress = 0 WHERE id = :id AND analysis IN ('WAITING', 'RUNNING')"
    )
    suspend fun cancelScan(id: Long)

    /** Episodes whose scan or download Android can have stopped: the app starts them again when they have no work. */
    @Query(Reads.UNFINISHED)
    suspend fun unfinished(): List<EpisodeEntity>

    @Query("SELECT audioUrl FROM episode WHERE showId = :showId ORDER BY publishedAt DESC LIMIT 1")
    suspend fun newestAudio(showId: Long): String?

    @Query(
        "UPDATE episode SET segments = :segments, analysis = 'DONE', analysisNote = :note, scannedBytes = :bytes, " +
            "moveMarkers = 0 WHERE id = :id",
    )
    suspend fun setSegments(id: Long, segments: List<Segment>, note: String?, bytes: Long?)

    @Query("UPDATE episode SET moveMarkers = 1 WHERE id = :id")
    suspend fun setMoveMarkers(id: Long)

    @Query("UPDATE episode SET durationMs = :durationMs WHERE id = :id AND (durationMs IS NULL OR durationMs != :durationMs)")
    suspend fun setDuration(id: Long, durationMs: Long)
}

@Dao
interface QueueDao {
    @Query("SELECT q.episodeId, e.showId, q.turn, q.pinned FROM queue q JOIN episode e ON e.id = q.episodeId ORDER BY q.position")
    suspend fun items(): List<QueueItem>

    /** Up next in its order, each episode with whether its download is done: only a download plays from Up next. */
    @Query(READINESS)
    suspend fun readiness(): List<QueuedEpisode>

    @Query(READINESS)
    fun observeReadiness(): Flow<List<QueuedEpisode>>

    /** Whether [episodeId]'s download is done, or null when it is not in Up next. */
    @Query("SELECT e.download = 'DONE' FROM queue q JOIN episode e ON e.id = q.episodeId WHERE q.episodeId = :episodeId")
    suspend fun isReady(episodeId: Long): Boolean?

    /** The episodes in Up next that have no download, and do not download now: a repair for older data. */
    @Query(
        "$BRIEF JOIN queue q ON q.episodeId = e.id WHERE e.download NOT IN ('QUEUED', 'RUNNING', 'DONE')",
    )
    suspend fun withoutDownload(): List<EpisodeBrief>

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Insert
    suspend fun insertAll(entries: List<QueueEntry>)

    @Transaction
    suspend fun replaceIds(episodeIds: List<Long>) {
        clear()
        insertAll(episodeIds.mapIndexed { i, id -> QueueEntry(id, i, i * Priorities.STEP) })
    }

    @Transaction
    suspend fun replace(items: List<QueueItem>) {
        clear()
        insertAll(items.mapIndexed { i, item -> QueueEntry(item.episodeId, i, item.turn, item.pinned) })
    }
}

@Dao
interface PlaceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(place: SavedPlace)

    @Query("SELECT * FROM place ORDER BY at DESC LIMIT 1")
    suspend fun get(): SavedPlace?

    @Query("DELETE FROM place")
    suspend fun clear()

    @Query(PLACE_TO_EPISODE)
    suspend fun toEpisode()

    /** The kept place becomes its episode's place ([PLACE_TO_EPISODE]), and goes. */
    @Transaction
    suspend fun settle() {
        toEpisode()
        clear()
    }
}

/**
 * Gives a kept place ([SavedPlace]) to its episode. Not when the episode's place was set later (a mark as played or
 * not played). A played episode that plays again gets its place too.
 */
private const val PLACE_TO_EPISODE =
    "UPDATE episode SET positionMs = (SELECT positionMs FROM place WHERE episodeId = episode.id), " +
        "playedAt = (SELECT at FROM place WHERE episodeId = episode.id) " +
        "WHERE id IN (SELECT episodeId FROM place WHERE at > COALESCE(episode.playedAt, 0))"

@Database(
    entities = [ShowEntity::class, EpisodeEntity::class, QueueEntry::class, SavedPlace::class],
    version = 12,
    exportSchema = true,
    autoMigrations = [
        // 2: each show's play order (newest or oldest unplayed first), from the column's default.
        AutoMigration(from = 1, to = 2, spec = PodDatabase.To2::class),
        // 3: why a download failed, and when.
        AutoMigration(from = 2, to = 3),
        // 4: no "most in the queue" limit and no "Off" (the owner, 2026-12-12: every download is in the queue).
        AutoMigration(from = 3, to = 4, spec = PodDatabase.To4::class),
        // 5: each show's priority, and each queued episode's turn (the owner, 2026-12-13).
        AutoMigration(from = 4, to = 5, spec = PodDatabase.To5::class),
        // 6: the queue modes go: the priority has taken their place.
        AutoMigration(from = 5, to = 6, spec = PodDatabase.To6::class),
        // 7: the scan level that the user chose for one episode (the owner, 2026-12-14).
        AutoMigration(from = 6, to = 7),
        // 8: the size of the file that the parts were found in, and parts to move to a new download (the owner, 2026-12-14).
        AutoMigration(from = 7, to = 8, spec = PodDatabase.To8::class),
        // The user's own places in Up next (the owner, 2026-12-15).
        AutoMigration(from = 8, to = 9),
        // 10: where a Hybrid show's new releases start (the owner, 2026-12-15).
        AutoMigration(from = 9, to = 10),
        // 11: indexes for the reads that the lists repeat (a show's page in its order, the downloads, the scans).
        AutoMigration(from = 10, to = 11),
        // 12: the player's place in its own table, and what a feed's host said of its file (the owner, 2026-12-23).
        AutoMigration(from = 11, to = 12),
    ],
)
@TypeConverters(Converters::class)
abstract class PodDatabase : RoomDatabase() {
    /** The first build's "Downloads to keep: All" (0) becomes the default: "All" would download a whole back catalogue. */
    class To2 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE show SET keepDownloads = $DEFAULT_KEEP WHERE keepDownloads <= 0")
        }
    }

    @DeleteColumn(tableName = "show", columnName = "maxInQueue")
    @DeleteColumn(tableName = "show", columnName = "replaceOlder")
    class To4 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE show SET queueMode = 'ROTATION' WHERE queueMode = 'OFF'")
        }
    }

    /** "Next" becomes "Always next", and the rest the default priority. The queue keeps its order. */
    class To5 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE show SET priority = ${Priorities.ALWAYS_NEXT} WHERE queueMode = 'NEXT'")
            db.execSQL("UPDATE queue SET turn = position * ${Priorities.STEP}")
        }
    }

    /**
     * Found parts from before 1.0.7 get the size of the file that they were found in: the download on the phone. So a
     * backup keeps it, and a new download of the same file keeps its parts.
     */
    class To8 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "UPDATE episode SET scannedBytes = downloadedBytes WHERE segments != '[]' AND download = 'DONE' AND downloadedBytes > 0",
            )
        }
    }

    @DeleteColumn(tableName = "show", columnName = "queueMode")
    @DeleteColumn(tableName = "show", columnName = "queuePosition")
    class To6 : AutoMigrationSpec

    abstract fun shows(): ShowDao

    abstract fun episodes(): EpisodeDao

    abstract fun queue(): QueueDao

    abstract fun place(): PlaceDao

    /**
     * When the database opens, before any read: a place that the player kept while it played ([SavedPlace]) becomes
     * its episode's place. The app's process ended before a pause saved it. A later mark as played or not played wins.
     */
    private object KeepPlace : Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            db.execSQL(PLACE_TO_EPISODE)
            db.execSQL("DELETE FROM place")
        }
    }

    companion object {
        fun open(context: Context, inMemory: Boolean = false, name: String = "pods.db"): PodDatabase = if (inMemory) {
            Room.inMemoryDatabaseBuilder(context, PodDatabase::class.java).allowMainThreadQueries()
        } else {
            Room.databaseBuilder(context, PodDatabase::class.java, name)
        }.addCallback(KeepPlace).build()
    }
}
