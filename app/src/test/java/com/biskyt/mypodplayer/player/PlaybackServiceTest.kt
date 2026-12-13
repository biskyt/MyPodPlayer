package com.biskyt.mypodplayer.player

import android.content.Intent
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

    /** Samsung's Now Bar needs a tap action on the media card. */
    @Test
    fun theSessionOpensTheApp() = withService { assertNotNull(it.session!!.sessionActivity) }

    /** A headset's next and previous buttons skip forward and back (the owner, 2026-12-13), not to another episode. */
    @Test
    fun nextAndPreviousSkip() = withService { service ->
        val player = service.session!!.player
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) && player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        // A silent file of 60 s, so that the player has a length to seek in.
        val file = File.createTempFile("silence", ".wav").apply { writeBytes(silentWav(60)) }
        player.setMediaItem(MediaItem.fromUri(file.toURI().toString()))
        player.prepare()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        player.seekTo(20_000)
        player.seekToNext()
        assertEquals(50_000L, player.currentPosition)
        player.seekToPrevious()
        assertEquals(40_000L, player.currentPosition)
        assertEquals(1, player.mediaItemCount)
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
