package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.queue.QueueMode
import com.biskyt.mypodplayer.data.ShowEntity
import kotlinx.coroutines.launch

/** A show's own settings: where its new episodes go in the queue, its downloads, and what to find and skip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowSettingsSheet(container: AppContainer, show: ShowEntity, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    fun save(change: (ShowEntity) -> ShowEntity) {
        scope.launch { container.db.shows().update(change(show)) }
    }

    fun ads(change: (AdSettings) -> AdSettings) = save { it.copy(ads = change(it.ads)) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(show.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))

            SectionTitle("New episodes in the queue")
            ChoiceRow(
                listOf(QueueMode.NEXT to "Next", QueueMode.EARLY to "Early", QueueMode.ROTATION to "In turn", QueueMode.OFF to "Off"),
                show.queueMode,
            ) { mode -> save { it.copy(queueMode = mode) } }
            Hint(
                when (show.queueMode) {
                    QueueMode.NEXT -> "A new episode plays next, unless this show already has one waiting."
                    QueueMode.EARLY -> "A new episode goes in at place ${show.queuePosition}, unless this show already has one waiting."
                    QueueMode.ROTATION -> "A new episode waits until every other show in the queue has had a turn."
                    QueueMode.OFF -> "New episodes are not added. Add them yourself from the list."
                },
            )
            if (show.queueMode == QueueMode.EARLY) {
                StepperRow("Place in the queue", show.queuePosition, 2..20) { p -> save { it.copy(queuePosition = p) } }
            }
            StepperRow("Most in the queue", show.maxInQueue, 0..10, label = { if (it == 0) "No limit" else "$it" }) { n ->
                save { it.copy(maxInQueue = n) }
            }
            if (show.maxInQueue > 0) {
                SwitchRow("Newest replaces oldest", show.replaceOlder, "For news: an old episode leaves when a new one comes.") { on ->
                    save { it.copy(replaceOlder = on) }
                }
            }

            SectionTitle("Downloads and playback")
            SwitchRow("Download new episodes", show.autoDownload) { on -> save { it.copy(autoDownload = on) } }
            StepperRow("Downloads to keep", show.keepDownloads, 0..20, label = { if (it == 0) "All" else "$it" }) { n ->
                save { it.copy(keepDownloads = n) }
            }
            val speeds = listOf<Float?>(null, 1f, 1.25f, 1.5f, 1.75f, 2f)
            ChoiceRow(speeds.map { it to (it?.let { s -> "$s×" } ?: "App") }, show.speed) { sp -> save { it.copy(speed = sp) } }

            SectionTitle("Your ad-free feed")
            Hint("If you pay for this show (Patreon, Supercast, Apple, or the show's own site), paste your private feed address here.")
            var feed by remember(show.feedUrl) { mutableStateOf(show.feedUrl) }
            val message = LocalMessage.current
            OutlinedTextField(
                value = feed,
                onValueChange = { feed = it },
                label = { Text("Feed address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )
            if (feed.trim() != show.feedUrl) {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { container.feeds.changeFeed(show.id, feed.trim()) }
                            .onSuccess { message("The show now uses this feed") }
                            .onFailure { message("That feed could not be read: ${it.message}") }
                    }
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Use this feed") }
            }

            SectionTitle("Adverts and sponsors")
            SwitchRow("Find parts to skip", show.ads.find, "Checks each download on the phone after it downloads.") { on ->
                ads { it.copy(find = on) }
            }
            if (show.ads.find) {
                Hint("Where to look")
                ChoiceRow(
                    listOf(
                        AdSettings.Area.EDGES to "Start + end",
                        AdSettings.Area.START to "Start",
                        AdSettings.Area.END to "End",
                        AdSettings.Area.WHOLE to "All",
                    ),
                    show.ads.area,
                ) { area -> ads { it.copy(area = area) } }
                if (show.ads.area == AdSettings.Area.EDGES || show.ads.area == AdSettings.Area.START) {
                    StepperRow("Minutes at the start", show.ads.firstMinutes, 1..60) { m -> ads { it.copy(firstMinutes = m) } }
                }
                if (show.ads.area == AdSettings.Area.EDGES || show.ads.area == AdSettings.Area.END) {
                    StepperRow("Minutes at the end", show.ads.lastMinutes, 1..60) { m -> ads { it.copy(lastMinutes = m) } }
                }
                SwitchRow("Compare two downloads", show.ads.compare, "Finds inserted adverts. Downloads the searched parts again.") { on ->
                    ads { it.copy(compare = on) }
                }
                SwitchRow(
                    "Read the words",
                    show.ads.transcribe,
                    "Finds sponsor messages that the hosts read. Uses the feed's transcript, or the phone's speech engine."
                ) { on ->
                    ads { it.copy(transcribe = on) }
                }
                SwitchRow("Learn the intro and outro", show.ads.introOutro, "Learnt once for the show, from two downloads.") { on ->
                    ads { it.copy(introOutro = on) }
                }
                if (show.clips.isNotEmpty()) {
                    TextButton(onClick = { save { it.copy(clips = emptyList()) } }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text("Forget the learnt intro and outro")
                    }
                }

                SectionTitle("Skip automatically")
                SwitchRow("Adverts", show.ads.skipAds) { on -> ads { it.copy(skipAds = on) } }
                SwitchRow("Sponsor messages", show.ads.skipSponsors) { on -> ads { it.copy(skipSponsors = on) } }
                SwitchRow("Intro", show.ads.skipIntro) { on -> ads { it.copy(skipIntro = on) } }
                SwitchRow("Outro", show.ads.skipOutro) { on -> ads { it.copy(skipOutro = on) } }

                SectionTitle("Fewer adverts")
                SwitchRow(
                    "Download as a web browser",
                    show.ads.plainRequests,
                    "Some ad servers put fewer adverts in a file for a browser. This can be against a host's terms of use.",
                ) { on -> ads { it.copy(plainRequests = on) } }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
