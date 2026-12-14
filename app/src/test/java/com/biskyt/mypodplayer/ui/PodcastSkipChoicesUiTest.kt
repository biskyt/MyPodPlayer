package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class PodcastSkipChoicesUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    /** Podcast Settings › Skip: each kind has "App default" (the owner, 2026-12-14), "Skip" and "Do not skip". */
    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun eachSkipChoiceHasTheAppDefault() {
        val show = ShowEntity(id = 1, feedUrl = "https://a.example/rss", title = "History Hour")
        compose.setContent { ShowSettingsSheet(app.container, show, host = null) {} }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Intros")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(4, compose.onAllNodes(hasText("App default")).fetchSemanticsNodes().size)
        compose.onNodeWithText("As in Settings").assertDoesNotExist()
    }
}
