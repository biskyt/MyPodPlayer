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
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.MainActivity
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.Segments
import com.biskyt.mypodplayer.core.ads.SkipOverrides
import com.biskyt.mypodplayer.core.ads.SkipReport
import com.biskyt.mypodplayer.core.ads.Skips
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.PAUSE_BACK_MS
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.data.ShowEntity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch

/** A part that the player skipped, so that the screen can offer to go back. */
data class Skipped(val episodeId: Long, val segment: Segment, val fromMs: Long)

object PlaybackEvents {
    internal val skips = MutableSharedFlow<Skipped>(extraBufferCapacity = 4)
    val skipped: SharedFlow<Skipped> = skips

    /** An episode in Up next that the player refused to stream, as its download is not done (its id). */
    internal val refused = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    val notDownloaded: SharedFlow<Long> = refused

    /** The user deleted the player's episode: the player goes on with [Removed.next], or stops. */
    internal val removals = MutableSharedFlow<Removed>(extraBufferCapacity = 4)
}

/** An episode that the user deleted ([id]), and the next downloaded one in Up next, if any ([next]). */
data class Removed(val id: Long, val next: Long?)

/**
 * True for a pause after which the player goes back a little (Settings › Go back 3 seconds after a pause): the user's
 * pause, a call or another app (audio focus), or headphones that come out. Not the end of an episode.
 */
fun goesBackAfter(pauseReason: Int) = when (pauseReason) {
    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
    -> true
    else -> false
}

/** The episode's id, which is the media item's id. */
val MediaItem.episodeId: Long? get() = mediaId.toLongOrNull()

/**
 * Plays one episode at a time. When it ends, it is marked as played and the next episode in the queue starts. The
 * parts that the episode's show skips are skipped as they come. The place is kept every few seconds ([keepPlace]), and
 * saved with the episode at a pause.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var exo: ExoPlayer

    /** The player's session. Tests read it. */
    internal var session: MediaLibrarySession? = null
        private set
    private var watch: Job? = null
    private var follow: Job? = null
    private var current: EpisodeEntity? = null
    private var currentShow: ShowEntity? = null

    /** Settings › Skip, the show's own skip choices, and both together: what the player skips in this episode. */
    private var appSkips = Skips()
    private var showSkips: SkipOverrides? = null
    private var skips = Skips()
    private var backMs = Settings().skipBackSeconds * 1000L
    private var forwardMs = Settings().skipForwardSeconds * 1000L
    private var bleep = true
    private var backOnPause = Settings().backOnPause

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

            // Before onIsPlayingChanged, so that the saved place is the one after the move back.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && goesBackAfter(reason)) backAfterPause()
            }

            // A call, or another app that plays for a short time: the player waits with playWhenReady still true.
            override fun onPlaybackSuppressionReasonChanged(reason: Int) {
                if (reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) backAfterPause()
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
                appSkips = s.skips
                skips = appSkips.with(showSkips)
                backOnPause = s.backOnPause
            }
        }
        scope.launch { PlaybackEvents.removals.collect { if (exo.currentMediaItem?.episodeId == it.id) switchAfterRemoval(it.next) } }
        session = MediaLibrarySession.Builder(this, SkipPlayer(), Callback()).setSessionActivity(openApp()).build()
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

        /*
         * A headset's next and previous buttons (and the notification's and Android Auto's) skip forward and back, by
         * the times in the settings: never to the next episode or to the start (the owner, 2026-12-13). Next in the app
         * ends the episode by a move to its end. The commands are always on, so that a headset's buttons reach here.
         */
        override fun seekToNext() = seekForward()

        override fun seekToNextMediaItem() = seekForward()

        override fun seekToPrevious() = seekBack()

        override fun seekToPreviousMediaItem() = seekBack()

        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().apply {
            SKIP_COMMANDS.forEach(::add)
        }.build()

        override fun isCommandAvailable(command: Int) = command in SKIP_COMMANDS || super.isCommandAvailable(command)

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

    /** The app's screens, the notification, a headset and Android Auto, which also browses the app's lists ([CarLibrary]). */
    private inner class Callback : MediaLibrarySession.Callback {
        private val library by lazy { CarLibrary(container) }

        /** The episode of an item: its id, or for a voice search (Android Auto), the episode that the search finds. */
        private suspend fun idOf(item: MediaItem): Long? = item.episodeId ?: item.requestMetadata.searchQuery?.let { library.search(it) }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            // The system asks for the recent root to resume play after a restart: it holds the episode that played last.
            Futures.immediateFuture(LibraryResult.ofItem(if (params?.isRecent == true) library.recent else library.root, params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val all = library.children(parentId)
            val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
            LibraryResult.ofItemList(all.subList(from, minOf(all.size, from + pageSize)), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            library.item(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        /** The screen sends only the episode's id. The service makes the item, from the file or the feed's address. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            mediaItems.mapNotNull { item -> idOf(item)?.let { itemFor(container, it)?.mediaItems?.first() } }.toMutableList()
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val items = mediaItems.firstNotNullOfOrNull { idOf(it) }?.let { itemFor(container, it) } ?: nothing()
            // A start that the screen gives (Play from the start) wins over the saved place.
            if (startPositionMs == C.TIME_UNSET) items else MediaSession.MediaItemsWithStartPosition(items.mediaItems, 0, startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            // The last one played, unless it cannot play now (in Up next, with its download not done): then Up next's
            // first download.
            LastPlayed.get(this@PlaybackService)?.let { itemFor(container, it) }
                ?: container.queue.readyIds().firstOrNull()?.let { itemFor(container, it) }
                ?: nothing()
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
        showSkips = show?.ads?.skips
        // Read here too: the settings' first value can come after a headset's play starts the service.
        val settings = c.settings.current()
        appSkips = settings.skips
        skips = appSkips.with(showSkips)
        backOnPause = settings.backOnPause
        exo.playbackParameters = exo.playbackParameters.withSpeed(show?.speed ?: settings.speed)
        follow = scope.launch {
            // A change of the show's own skip choices counts at once, in this episode too.
            launch {
                c.db.shows().observe(episode.showId).drop(1).collect { s ->
                    currentShow = s
                    showSkips = s?.ads?.skips
                    skips = appSkips.with(showSkips)
                }
            }
            // An analysis can finish while the episode plays: its parts then count at once.
            c.db.episodes().observe(episode.id).collect { e ->
                if (e != null && e.id == current?.id) current = e
            }
        }
    }

    /**
     * Settings › Go back 3 seconds after a pause: moves the place back [PAUSE_BACK_MS]. Not into a part that the player
     * skipped on the way (it would play), and not to 0, which is not saved as a place. The skip log does not record it.
     */
    private fun backAfterPause() {
        if (!backOnPause || exo.playbackState == Player.STATE_ENDED) return
        val at = exo.currentPosition
        val back = (at - PAUSE_BACK_MS).coerceAtLeast(1)
        val skipped = current?.segments.orEmpty()
            .firstOrNull { it.kind in skips.kinds && back in it.startMs until it.endMs && at >= it.endMs }
        exo.seekTo(skipped?.endMs ?: back)
    }

    /** While playing: skips the parts to skip, and keeps the place every [KEEP_EVERY] checks. */
    private suspend fun watchLoop() {
        var ticks = 0
        while (true) {
            delay(WATCH_MS)
            val episode = current ?: continue
            if (++ticks % KEEP_EVERY == 0) keepPlace()
            val position = exo.currentPosition
            // Every found part of a kind that is on, whatever found it (the owner, 2026-12-14).
            val segment = Segments.skipAt(episode.segments, position, skips.kinds)
            if (segment != null && allowed.add(segment)) {
                exo.seekTo(segment.endMs)
                if (bleep) SkipSound.play(segment.kind)
                PlaybackEvents.skips.tryEmit(Skipped(episode.id, segment, position))
                recorder.skipped(segment, position)
            }
        }
    }

    /**
     * The episode that plays now and its place, when the place counts. Not at its end: [finished] marks it as played.
     * Not while another item has taken its place in the player and [load] has not run yet. Not 0, which is no place.
     */
    private fun placeNow(): Pair<Long, Long>? {
        val episode = current ?: return null
        if (exo.playbackState == Player.STATE_ENDED || exo.currentMediaItem?.episodeId != episode.id) return null
        return exo.currentPosition.takeIf { it > 0 }?.let { episode.id to it }
    }

    /** Saves the place with the episode: at a pause and when the service ends. */
    private fun savePlace() = placeNow()?.let { (id, position) -> save(id, position) }

    private fun save(episodeId: Long, position: Long) {
        if (position > 0) inOrder { save(episodeId, position) }
    }

    /** While it plays: keeps the place where no list reads it ([PlaceKeeper.keep]). */
    private fun keepPlace() = placeNow()?.let { (id, position) -> inOrder { keep(id, position) } }

    /**
     * In the app's scope: a save when the service ends must still run. It starts here, so that the saves and the kept
     * places take their turns in the order of the calls ([PlaceKeeper]).
     */
    private fun inOrder(change: suspend PlaceKeeper.() -> Unit) {
        val c = container
        c.scope.launch(start = CoroutineStart.UNDISPATCHED) { c.places.change() }
    }

    /** The episode ended: marks it played, then plays the next one in the queue. */
    private suspend fun finished() {
        val c = container
        val done = current ?: return
        // Its place while it played is of no use now.
        c.places.forget(done.id)
        // The next one is read first: the played episode then leaves the queue.
        val nextId = c.queue.nextAfter(done.id)
        c.markPlayed(done.id)
        val next = nextId?.let { itemFor(c, it) }
        if (next == null) {
            current = null
            c.queue.stoppedPlaying()
            // Nothing to go on with: the episode that ended is not offered again.
            LastPlayed.clear(this)
            return
        }
        exo.setMediaItems(next.mediaItems, next.startIndex, next.startPositionMs)
        exo.prepare()
        exo.play()
    }

    /**
     * The user deleted the episode that the player has: the player goes on with [nextId] at once, playing if it played
     * (the owner, 2026-12-21). With no next episode, it stops.
     */
    private suspend fun switchAfterRemoval(nextId: Long?) {
        val playing = exo.playWhenReady
        val next = nextId?.let { itemFor(container, it) }
        if (next == null) {
            exo.stop()
            exo.clearMediaItems()
            current = null
            return
        }
        exo.setMediaItems(next.mediaItems, next.startIndex, next.startPositionMs)
        exo.prepare()
        exo.playWhenReady = playing
    }

    companion object {
        private const val WATCH_MS = 250L

        /** The commands that skip: a headset's next and previous buttons are among them. */
        private val SKIP_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )

        private const val KEEP_EVERY = 20

        private fun nothing() = MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)

        /** An episode as the player, the notification and Android Auto describe it. */
        fun episodeMetadata(episode: EpisodeEntity, show: ShowEntity?): MediaMetadata.Builder = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(show?.title)
            .setAlbumTitle(show?.title)
            .setArtworkUri((episode.imageUrl ?: show?.imageUrl)?.toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)

        /**
         * The item for an episode, from its file when downloaded, else its address (a preview from its podcast's page),
         * and the place to start. Nothing in Up next streams (the owner, 2026-12-14): an episode there whose download
         * is not done gives no item, from any screen, the car, a headset or a resume.
         */
        suspend fun itemFor(c: AppContainer, episodeId: Long): MediaSession.MediaItemsWithStartPosition? {
            if (c.queue.waitsForDownload(episodeId)) {
                PlaybackEvents.refused.tryEmit(episodeId)
                return null
            }
            // The episode that plays has its latest place only as a kept one: without this, Play on it went back to its
            // last pause.
            c.places.settle()
            val episode = c.db.episodes().get(episodeId) ?: return null
            val show = c.db.shows().get(episode.showId)
            val file = episode.filePath?.let(::File)?.takeIf { episode.download == DownloadState.DONE && it.exists() }
            val uri = file?.let(Uri::fromFile) ?: episode.audioUrl.toUri()
            val metadata = episodeMetadata(episode, show).build()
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

    fun clear(context: Context) = prefs(context).edit { remove("episode") }
}
