package com.biskyt.mypodplayer.player

import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerConnectionTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    /**
     * The owner (2026-12-16): the next episode started while the app was away, then the player stopped. Back in the
     * app, the mini player showed the episode that had ended. The connection shows the player's saved episode.
     */
    @Test
    fun aConnectionShowsTheEpisodeThatThePlayerSavedLast() {
        LastPlayed.set(app, 1)
        val connection = PlayerConnection(app)
        assertEquals(1L, connection.player.value.episodeId)
        // While the app was away, the player went on to episode 2.
        LastPlayed.set(app, 2)
        connection.connect()
        try {
            assertEquals(2L, connection.player.value.episodeId)
        } finally {
            connection.release()
        }
        // The last episode in Up next ended, with nothing after it: none is offered.
        LastPlayed.clear(app)
        assertEquals(null, PlayerConnection(app).player.value.episodeId)
    }
}
