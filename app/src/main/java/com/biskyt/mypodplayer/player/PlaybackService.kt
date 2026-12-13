package com.biskyt.mypodplayer.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.MainActivity
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.ads.SkipReport
import com.biskyt.mypodplayer.core.ads.Skips
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.data.ShowEntity
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/** A part that the player skipped, so that the screen can offer to go back. */
data class Skipped(val episodeId: Long, val segment: Segment, val fromMs: Long)

object PlaybackEvents {
    internal val skips = MutableSharedFlow<Skipped>(extraBufferCapacity = 4)
    val skipped: SharedFlow<Skipped> = skips
}

/** The episode's id, which is the media item's id. */
val MediaItem.episodeId: Long? get() = mediaId.toLongOrNull()

/**
 * Plays one episode at a time. When it ends, it is marked as played and the next episode in the queue starts. The
 * parts that the episode's show skips are skipped as they come. The place is saved every few seconds, and at a pause.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var exo: ExoPlayer

    /** The player's session. Tests read it. */
    internal var session: MediaSession? = null
        private set
    private var watch: Job? = null
    private var follow: Job? = null
    private var current: EpisodeEntity? = null
    private var currentShow: ShowEntity? = null

    /** The show's advert settings: they choose which found parts the player skips. */
    private var ads = AdSettings(find = false, insertion = AdSettings.Insertion.OFF)
    private var skips = Skips()
    private var backMs = Settings().skipBackSeconds * 1000L
    private var forwardMs = Settings().skipForwardSeconds * 1000L
    private var bleep = true

    /** A segment that the user went back into after a skip: not skipped again in this play. */
    private val allowed = mutableSetOf<Segment>()

    private val container get() = (application as PodApp).container

    /** Writes the skip log: the player's skips and the user's moves. */
    private lateinit var recorder: SkipRecorder

    override fun onCreate() {
        super.onCreate()
        val c = container
        recorder = SkipRecorder(c, scope, { current }, { currentShow })
        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(c.http))))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) scope.launch { finished() }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                watch?.cancel()
                if (isPlaying) watch = scope.launch { watchLoop() } else savePlace()
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                scope.launch { load(item?.episodeId) }
            }

            /** Another episode replaced the one that played: saves the old one's place, which the player still knows. */
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                val oldId = old.mediaItem?.episodeId ?: return
                if (oldId != new.mediaItem?.episodeId && old.positionMs > 0 && current?.id == oldId) save(oldId, old.positionMs)
            }
        })
        // The skip times follow the settings, also for the notification's and a headset's buttons.
        scope.launch {
            c.settings.settings.collect { s ->
                backMs = s.skipBackSeconds * 1000L
                forwardMs = s.skipForwardSeconds * 1000L
                bleep = s.skipBleep
                skips = s.skips
            }
        }
        session = MediaSession.Builder(this, SkipPlayer()).setCallback(Callback()).setSessionActivity(openApp()).build()
    }

    /**
     * The app's screen, for a tap on the player's notification, the lock screen or Samsung's Now Bar. Without this tap
     * action, the owner's Fold 6 showed the controls in the notification panel, but no Now Bar card. With it, the Now
     * Bar shows the player.
     */
    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE,
    )

    /** The player that the session gives to controllers: its skips use the times in the settings. */
    private inner class SkipPlayer : ForwardingPlayer(exo) {
        override fun getSeekBackIncrement() = backMs

        override fun getSeekForwardIncrement() = forwardMs

        override fun seekBack() = skip(SkipReport.Kind.SKIP_BACK, (currentPosition - backMs).coerceAtLeast(0))

        override fun seekForward() = skip(SkipReport.Kind.SKIP_FORWARD, currentPosition + forwardMs)

        /**
         * A move to a place: the seek bar, or "Go back" after a skip. Every controller's moves come through this player:
         * the app's screens, the notification, a headset and the Now Bar. Next moves to the end: it is not recorded.
         */
        override fun seekTo(positionMs: Long) {
            if (duration == C.TIME_UNSET || positionMs < duration) recorder.moved(SkipReport.Kind.SEEK, currentPosition, positionMs)
            super.seekTo(positionMs)
        }

        private fun skip(kind: SkipReport.Kind, toMs: Long) {
            recorder.moved(kind, currentPosition, toMs)
            super.seekTo(toMs)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!exo.playWhenReady || exo.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        savePlace()
        recorder.flush()
        session?.release()
        exo.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private inner class Callback : MediaSession.Callback {
        /** The screen sends only the episode's id. The service makes the item, from the file or the feed's address. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            mediaItems.mapNotNull { item -> item.episodeId?.let { itemFor(container, it)?.mediaItems?.first() } }.toMutableList()
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val items = mediaItems.firstNotNullOfOrNull { it.episodeId }?.let { itemFor(container, it) } ?: nothing()
            // A start that the screen gives (Play from the start) wins over the saved place.
            if (startPositionMs == C.TIME_UNSET) items else MediaSession.MediaItemsWithStartPosition(items.mediaItems, 0, startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val id = LastPlayed.get(this@PlaybackService) ?: container.queue.ids().firstOrNull()
            id?.let { itemFor(container, it) } ?: nothing()
        }
    }

    private suspend fun load(episodeId: Long?) {
        val c = container
        val episode = episodeId?.let { c.db.episodes().get(it) }
        // The last episode's entry is written before the episode changes.
        recorder.newEpisode()
        current = episode
        currentShow = null
        allowed.clear()
        follow?.cancel()
        if (episode == null) return
        LastPlayed.set(this, episode.id)
        c.queue.startPlaying(episode)
        val show = c.db.shows().get(episode.showId)
        currentShow = show
        ads = show?.ads ?: AdSettings(find = false, insertion = AdSettings.Insertion.OFF)
        // Read here too: the settings' first value can come after a headset's play starts the service.
        skips = c.settings.current().skips
        exo.playbackParameters = exo.playbackParameters.withSpeed(show?.speed ?: c.settings.current().speed)
        // An analysis can finish while the episode plays: its parts then count at once.
        follow = scope.launch {
            c.db.episodes().observe(episode.id).collect { e ->
                if (e != null && e.id == current?.id) current = e
            }
        }
    }

    /** While playing: skips the parts to skip, and saves the place every [SAVE_EVERY] checks. */
    private suspend fun watchLoop() {
        var ticks = 0
        while (true) {
            delay(WATCH_MS)
            val episode = current ?: continue
            if (++ticks % SAVE_EVERY == 0) savePlace()
            val position = exo.currentPosition
            val segment = Segments.skipAt(ads.skippable(episode.segments), position, skips.kinds)
            if (segment != null && allowed.add(segment)) {
                exo.seekTo(segment.endMs)
                if (bleep) SkipSound.play(segment.kind)
                PlaybackEvents.skips.tryEmit(Skipped(episode.id, segment, position))
                recorder.skipped(segment, position)
            }
        }
    }

    /**
     * Saves the place of the episode that plays now. Not at its end: [finished] marks it as played. Not while another
     * item has taken its place in the player and [load] has not run yet.
     */
    private fun savePlace() {
        val episode = current ?: return
        if (exo.playbackState == Player.STATE_ENDED || exo.currentMediaItem?.episodeId != episode.id) return
        save(episode.id, exo.currentPosition)
    }

    private fun save(episodeId: Long, position: Long) {
        if (position <= 0) return
        container.scope.launch { container.db.episodes().setPosition(episodeId, position, System.currentTimeMillis()) }
    }

    /** The episode ended: marks it played, then plays the next one in the queue. */
    private suspend fun finished() {
        val c = container
        val done = current ?: return
        // The next one is read first: the played episode then leaves the queue.
        val nextId = c.queue.nextAfter(done.id)
        c.markPlayed(done.id)
        val next = nextId?.let { itemFor(c, it) }
        if (next == null) {
            current = null
            c.queue.stoppedPlaying()
            return
        }
        exo.setMediaItems(next.mediaItems, next.startIndex, next.startPositionMs)
        exo.prepare()
        exo.play()
    }

    companion object {
        private const val WATCH_MS = 250L
        private const val SAVE_EVERY = 20

        private fun nothing() = MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)

        /** The item for an episode, from its file when downloaded, else its address, and the place to start. */
        suspend fun itemFor(c: AppContainer, episodeId: Long): MediaSession.MediaItemsWithStartPosition? {
            val episode = c.db.episodes().get(episodeId) ?: return null
            val show = c.db.shows().get(episode.showId)
            val file = episode.filePath?.let(::File)?.takeIf { episode.download == DownloadState.DONE && it.exists() }
            val uri = file?.let(Uri::fromFile) ?: episode.audioUrl.toUri()
            val metadata = MediaMetadata.Builder()
                .setTitle(episode.title)
                .setArtist(show?.title)
                .setAlbumTitle(show?.title)
                .setArtworkUri((episode.imageUrl ?: show?.imageUrl)?.toUri())
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .build()
            val item = MediaItem.Builder().setMediaId(episodeId.toString()).setUri(uri).setMediaMetadata(metadata).build()
            return MediaSession.MediaItemsWithStartPosition(listOf(item), 0, episode.positionMs)
        }
    }
}

/** The episode that played last, so that the player can start again after the app was closed. */
object LastPlayed {
    private fun prefs(context: Context) = context.getSharedPreferences("player", Context.MODE_PRIVATE)

    fun get(context: Context): Long? = prefs(context).getLong("episode", -1).takeIf { it > 0 }

    fun set(context: Context, id: Long) = prefs(context).edit { putLong("episode", id) }
}
