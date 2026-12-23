package com.biskyt.mypodplayer.player

import androidx.room.withTransaction
import com.biskyt.mypodplayer.data.LiveProgress
import com.biskyt.mypodplayer.data.PodDatabase
import com.biskyt.mypodplayer.data.SavedPlace
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Where the player's place goes (the owner, 2026-12-23). While an episode plays, its place is kept each few seconds
 * where no list reads it ([keep]): a save in the episode table made every open list read again. The place is saved with
 * the episode at a pause, at a change of episode and when the player ends ([save]). After the app's process ended
 * while an episode played, the database gives the kept place to the episode when it opens (`PodDatabase.KeepPlace`).
 */
class PlaceKeeper(private val db: PodDatabase, private val live: LiveProgress) {
    /** One change at a time, in the order of the calls: a late [keep] must not undo the [save] of a pause. */
    private val lock = Mutex()

    /** While it plays: the place for the screens ([LiveProgress]), and in its own table for a start after a stop. */
    suspend fun keep(episodeId: Long, positionMs: Long, at: Long = System.currentTimeMillis()) = lock.withLock {
        live.place(episodeId, positionMs)
        db.place().put(SavedPlace(episodeId, positionMs, at))
    }

    /** Saves the place with the episode. It is then the latest one, so the kept place goes. */
    suspend fun save(episodeId: Long, positionMs: Long, at: Long = System.currentTimeMillis()) = lock.withLock {
        db.withTransaction {
            db.episodes().setPosition(episodeId, positionMs, at)
            db.place().clear()
        }
        live.place(episodeId, null)
    }

    /**
     * Before a read of an episode's place that must be the latest one (a Play command for the episode that plays, a
     * backup): the kept place is saved with its episode now. The screens keep their own copy.
     */
    suspend fun settle() = lock.withLock { db.place().settle() }

    /** The kept place is of no use now: the episode ended. */
    suspend fun forget(episodeId: Long) = lock.withLock {
        db.place().clear()
        live.place(episodeId, null)
    }
}
