package com.biskyt.mypodplayer.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * What changes each second while the app works: the player's place, a download's bytes and a scan's step. They are
 * kept here, in memory, not in the database (the owner, 2026-12-23): each save in the episode table makes every open
 * list read again. The database gets the place at a pause, and a download's or a scan's state when it changes.
 */
class LiveProgress {
    data class Scan(val step: String, val done: Float)

    /** An episode's values that are known now; null for the ones that are not. */
    data class Now(val placeMs: Long? = null, val bytes: Long? = null, val scan: Scan? = null)

    private val all = MutableStateFlow<Map<Long, Now>>(emptyMap())

    /** What is known now of one episode: a card follows only its own episode. */
    fun of(episodeId: Long): Flow<Now?> = all.map { it[episodeId] }.distinctUntilChanged()

    fun place(episodeId: Long, ms: Long?) = change(episodeId) { it.copy(placeMs = ms) }

    fun download(episodeId: Long, bytes: Long?) = change(episodeId) { it.copy(bytes = bytes) }

    fun scan(episodeId: Long, scan: Scan?) = change(episodeId) { it.copy(scan = scan) }

    private fun change(episodeId: Long, change: (Now) -> Now) = all.update { map ->
        val now = change(map[episodeId] ?: NOTHING)
        if (now == NOTHING) map - episodeId else map + (episodeId to now)
    }

    private companion object {
        val NOTHING = Now()
    }
}

/** The row with the values that are known [now] in place of the saved ones, while its download or its scan runs. */
fun EpisodeRow.with(now: LiveProgress.Now?): EpisodeRow {
    if (now == null) return this
    val scan = now.scan?.takeIf { analysis == AnalysisState.RUNNING }
    return copy(
        positionMs = now.placeMs ?: positionMs,
        downloadedBytes = now.bytes?.takeIf { download == DownloadState.RUNNING } ?: downloadedBytes,
        analysisNote = scan?.step ?: analysisNote,
        analysisProgress = scan?.done ?: analysisProgress,
    )
}
