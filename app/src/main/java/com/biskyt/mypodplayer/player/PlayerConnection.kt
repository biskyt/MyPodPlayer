package com.biskyt.mypodplayer.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the screens show of the player. */
data class PlayerState(
    val episodeId: Long? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
)

/** The screens' link to [PlaybackService], through a media controller. */
class PlayerConnection(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Main)
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private val state = MutableStateFlow(PlayerState(episodeId = LastPlayed.get(context)))
    val player: StateFlow<PlayerState> = state

    /** Only the playing episode's id: lists follow this, so that they do not draw again as the time moves. */
    val playingId: StateFlow<Long?> = state.map { it.episodeId }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, state.value.episodeId)

    /** The time that the sleep timer stops play, or null. */
    val sleepAt = MutableStateFlow<Long?>(null)
    private var sleepJob: Job? = null

    fun connect() {
        if (controller != null) return
        // While the app was away, the service can have gone on to the next episode, and then stopped (the owner,
        // 2026-12-16: the mini player showed the episode that had ended). Its saved episode is the one to show.
        state.value = PlayerState(episodeId = LastPlayed.get(context), speed = state.value.speed)
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            // An episode asked for before the connection (a voice search when the app opens).
            waiting?.let { id ->
                waiting = null
                play(id)
            }
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = update()
            })
            update()
            ticker = scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    if (controller?.isPlaying == true && state.subscriptionCount.value > 0) update()
                }
            }
        }, MoreExecutors.directExecutor())
    }

    fun release() {
        ticker?.cancel()
        controller?.release()
        controller = null
    }

    private fun update() {
        val c = controller ?: return
        // With no episode in the player (the service started again), the one that it saved last.
        val id = c.currentMediaItem?.episodeId ?: LastPlayed.get(context)
        state.value = PlayerState(
            episodeId = id,
            playing = c.isPlaying,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it > 0 } ?: 0,
            speed = c.playbackParameters.speed,
        )
    }

    /** An episode to play as soon as the connection is made. */
    private var waiting: Long? = null

    /** Plays an episode. The service takes it out of the queue. Before the connection is made, it plays once it is. */
    fun play(episodeId: Long, startMs: Long? = null) {
        val c = controller ?: run {
            waiting = episodeId
            return
        }
        val item = MediaItem.Builder().setMediaId(episodeId.toString()).build()
        // With no start, the service starts at the episode's saved place.
        if (startMs == null) c.setMediaItem(item) else c.setMediaItem(item, startMs)
        c.prepare()
        c.play()
    }

    /** Plays an episode from 0:00. If it plays now, it goes back to the start. */
    fun playFromStart(episodeId: Long) {
        val c = controller ?: return
        if (c.currentMediaItem?.episodeId == episodeId) {
            toStart()
            c.play()
        } else {
            play(episodeId, startMs = 0)
        }
    }

    fun toggle() {
        val c = controller ?: return
        if (c.currentMediaItem == null) {
            state.value.episodeId?.let(::play)
        } else if (c.isPlaying) {
            c.pause()
        } else {
            c.play()
        }
    }

    fun seekTo(ms: Long) = controller?.seekTo(ms).also { update() }

    /**
     * The player's own skip commands, with the times in the settings. The skip log then knows a button press from a
     * move on the seek bar.
     */
    fun skipBack() = controller?.seekBack().also { update() }

    fun skipForward() = controller?.seekForward().also { update() }

    /** Back to 0:00: not a move that the skip log records. */
    fun toStart() = controller?.seekToDefaultPosition().also { update() }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    /** Ends the episode now: it is marked as played and the next one starts. */
    fun finish() = controller?.let { c -> if (c.duration > 0) c.seekTo(c.duration) }

    fun sleepIn(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null) {
            sleepAt.value = null
            return
        }
        val at = System.currentTimeMillis() + minutes * 60_000L
        sleepAt.value = at
        sleepJob = scope.launch {
            delay(at - System.currentTimeMillis())
            controller?.pause()
            sleepAt.value = null
        }
    }

    private companion object {
        const val TICK_MS = 500L
    }
}
