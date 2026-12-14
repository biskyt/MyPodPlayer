package com.biskyt.mypodplayer.ui

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › About lists the open-source notices (1.0.9), and each licence file that a notice names is in the app. */
@RunWith(RobolectricTestRunner::class)
class LicencesTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()

    @Test
    fun everyLicenceFileIsInTheApp() {
        NOTICES.mapNotNull { it.licence.file }.distinct().forEach { file ->
            val text = app.assets.open(file).bufferedReader().use { it.readText() }
            assertTrue("$file is empty", text.isNotBlank())
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun aboutOpensTheNotices() {
        compose.setContent { AppRoot(app.container, PlayerConnection(app)) }
        compose.onAllNodes(hasText("Settings"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Advert scans")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText("Open-source licences"))
        compose.onAllNodes(hasText("Open-source licences"))[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("ONNX Runtime")).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText("MIT License"))[0].performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Permission is hereby granted", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
