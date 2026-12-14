package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.BuildConfig
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SettingsAboutUiTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    /** The end of Settings says which version is installed (the owner, 2026-12-14). */
    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun settingsEndsWithTheVersion() {
        assertEquals("${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", versionText())
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.onAllNodes(hasText("Settings"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Advert scans")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(versionText()))
        compose.onNodeWithText("ABOUT").assertExists()
        compose.onNodeWithText(versionText()).assertExists()
    }
}
