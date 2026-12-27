package com.biskyt.mypodplayer.player

import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PlaybackServiceTest {
    private fun <T> withService(block: (PlaybackService) -> T): T {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            return block(service.get())
        } finally {
            service.destroy()
        }
    }

    /** The player's steps also run on other threads: runs the main thread until [done], for up to 5 s. */
    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            Thread.sleep(20)
        }
    }

    /** The service's player with a silent file of 60 s, so that it has a length to seek in. */
    private fun playerWithSilence(service: PlaybackService): Player = service.session!!.player.also { player ->
        val file = File.createTempFile("silence", ".wav").apply { writeBytes(silentWav(60)) }
        player.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        player.prepare()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
    }

    /** Samsung's Now Bar needs a tap action on the media card. */
    @Test
    fun theSessionOpensTheApp() = withService { assertNotNull(it.session!!.sessionActivity) }

    /** A headset's next and previous buttons skip forward and back (the owner, 2026-12-13), not to another episode. */
    @Test
    fun nextAndPreviousSkip() = withService { service ->
        val player = playerWithSilence(service)
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) && player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        player.seekTo(20_000)
        player.seekToNext()
        assertEquals(50_000L, player.currentPosition)
        player.seekToPrevious()
        assertEquals(40_000L, player.currentPosition)
        assertEquals(1, player.mediaItemCount)
    }

    /** With "Go back 3 seconds after a pause" on (the owner, 2026-12-14), a pause moves the place 3 s back. */
    @Test
    fun aPauseGoesBackThreeSecondsWhenAsked() {
        val app = ApplicationProvider.getApplicationContext<PodApp>()
        fun pausedAt(on: Boolean) = withService { service ->
            kotlinx.coroutines.runBlocking { app.container.settings.update { it.copy(backOnPause = on) } }
            val player = playerWithSilence(service)
            player.seekTo(20_000)
            player.play()
            player.pause()
            player.currentPosition
        }
        assertEquals(17_000L, pausedAt(on = true))
        assertEquals(20_000L, pausedAt(on = false))
    }

    /**
     * The owner (2026-12-27): a navigation instruction, a notification or a call takes the sound for a short time. The
     * player waits, then plays on from the same place. Only a pause goes back.
     */
    @Test
    fun aShortInterruptionDoesNotGoBack() {
        val app = ApplicationProvider.getApplicationContext<PodApp>()
        withService { service ->
            val player = playerWithSilence(service)
            player.seekTo(20_000)
            player.play()
            val audio = shadowOf(app.getSystemService(AudioManager::class.java))
            until { audio.lastAudioFocusRequest != null }
            // Android has this getter, but not in its public API.
            val focus = AudioFocusRequest::class.java.getMethod("getOnAudioFocusChangeListener")
                .invoke(audio.lastAudioFocusRequest.audioFocusRequest) as AudioManager.OnAudioFocusChangeListener
            listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK).forEach { loss ->
                focus.onAudioFocusChange(loss)
                until { player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE }
                assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS, player.playbackSuppressionReason)
                assertTrue("${player.currentPosition}", player.currentPosition >= 20_000)
                focus.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
                until { player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE }
                assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason)
            }
        }
    }

    /**
     * The owner (2026-12-21): Delete on the episode that plays takes it out of Up next and stops it at once, and the
     * player goes on with the next episode in Up next. The last one deleted stops the player.
     */
    @Test
    fun deletingThePlayersEpisodeGoesOnWithTheNext() {
        val app = ApplicationProvider.getApplicationContext<PodApp>()
        val c = app.container
        withService { service ->
            val player = service.session!!.player
            val ids = kotlinx.coroutines.runBlocking {
                val show = c.db.shows().insert(com.biskyt.mypodplayer.data.ShowEntity(feedUrl = "https://d.example/rss", title = "D"))
                val ids = c.db.episodes().insertAll(
                    (1..2).map {
                        com.biskyt.mypodplayer.data.EpisodeEntity(
                            showId = show,
                            guid = "$it",
                            title = "E$it",
                            audioUrl = "https://d.example/$it.mp3",
                            publishedAt = it * 1000L,
                        )
                    },
                )
                ids.forEach { id ->
                    val file = File.createTempFile("episode", ".wav").apply { writeBytes(silentWav(60)) }
                    c.db.episodes().setDownload(id, com.biskyt.mypodplayer.data.DownloadState.DONE, file.length(), file.path)
                }
                c.queue.replaceAll(ids)
                val first = PlaybackService.itemFor(c, ids[0])!!
                player.setMediaItems(first.mediaItems, 0, 0)
                ids
            }
            player.prepare()
            player.play()
            until { c.queue.isPlaying(ids[0]) }
            assertEquals(ids[0].toString(), player.currentMediaItem?.mediaId)

            kotlinx.coroutines.runBlocking { c.removeFromQueue(ids[0]) }
            until { player.currentMediaItem?.mediaId == ids[1].toString() && c.queue.isPlaying(ids[1]) }
            assertEquals(ids[1].toString(), player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
            assertEquals(listOf(ids[1]), kotlinx.coroutines.runBlocking { c.queue.ids() })
            assertEquals(
                com.biskyt.mypodplayer.data.DownloadState.REMOVED,
                kotlinx.coroutines.runBlocking { c.db.episodes().get(ids[0])!!.download },
            )

            // The last one: the player stops, and offers nothing.
            kotlinx.coroutines.runBlocking { c.removeFromQueue(ids[1]) }
            until { player.mediaItemCount == 0 }
            assertEquals(0, player.mediaItemCount)
            assertEquals(null, LastPlayed.get(app))
        }
    }

    /** The pauses that go back: the user's, a lost audio focus and headphones that come out. Not the end of an episode. */
    @Test
    fun theReasonsToGoBack() {
        assertTrue(goesBackAfter(Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST))
        assertTrue(goesBackAfter(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS))
        assertTrue(goesBackAfter(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY))
        assertTrue(!goesBackAfter(Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM))
    }

    /** The headset's play button after a long break starts the player through Media3's receiver. */
    @Test
    fun aMediaButtonCanStartThePlayer() {
        val app = ApplicationProvider.getApplicationContext<PodApp>()
        val receivers = app.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(app.packageName), 0)
        assertTrue(receivers.any { it.activityInfo.name == "androidx.media3.session.MediaButtonReceiver" })
    }

    /** A WAV file of [seconds] of silence: 8 kHz, 8 bit, one channel. */
    private fun silentWav(seconds: Int): ByteArray {
        val rate = 8_000
        val data = rate * seconds
        val b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate).putShort(1).putShort(8).put("data".toByteArray()).putInt(data)
        repeat(data) { b.put(128.toByte()) }
        return b.array()
    }
}
