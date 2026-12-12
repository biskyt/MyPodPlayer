package com.biskyt.mypodplayer.player

import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackServiceTest {
    /** Samsung's Now Bar needs a tap action on the media card. */
    @Test
    fun theSessionOpensTheApp() {
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            assertNotNull(service.get().session!!.sessionActivity)
        } finally {
            service.destroy()
        }
    }
}
