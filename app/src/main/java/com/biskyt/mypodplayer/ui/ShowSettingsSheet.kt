package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.layout.Column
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
import com.biskyt.mypodplayer.core.ads.AdInsertionCheck
import com.biskyt.mypodplayer.core.ads.AdSettings
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.QueueMode
import com.biskyt.mypodplayer.data.ShowDefaults
import com.biskyt.mypodplayer.data.ShowEntity
import kotlinx.coroutines.launch

/** A show's own settings: where its new episodes go in the queue, its downloads, and what to find and skip. */
@Composable
fun ShowSettingsSheet(container: AppContainer, show: ShowEntity, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    ShowOptionsSheet(
        title = "Podcast Settings",
        subtitle = show.title,
        show = show,
        onClose = onClose,
        onSave = { change -> scope.launch { container.saveShow(show.id, change) } },
        onOrder = { order -> scope.launch { container.feeds.setPlayOrder(show.id, order) } },
    ) {
        AdInsertionButton(container, show)
        FeedAddress(container, show)
        if (show.clips.isNotEmpty()) {
            TextButton(onClick = {
                scope.launch { container.saveShow(show.id) { it.copy(clips = emptyList()) } }
            }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Forget the learnt intro and outro")
            }
        }
    }
}

/** The settings that each new show starts with. [onApplyToAll] gives them to every show already subscribed. */
@Composable
fun DefaultsSheet(container: AppContainer, defaults: ShowDefaults, onClose: () -> Unit, onApplyToAll: () -> Unit) {
    val scope = rememberCoroutineScope()
    val template = defaults.applyTo(ShowEntity(feedUrl = "", title = ""))

    // Each change goes to the defaults as they are now, so that a change made a moment before stays.
    fun save(change: (ShowEntity) -> ShowEntity) = scope.launch {
        container.settings.update { s -> s.copy(showDefaults = ShowDefaults.of(change(s.showDefaults.applyTo(template)))) }
    }
    ShowOptionsSheet(
        title = "Default Podcast Settings",
        subtitle = "For new podcasts",
        show = template,
        onClose = onClose,
        onSave = ::save,
    ) {
        SectionTitle("Your podcasts")
        Hint("New podcasts and imported podcasts start with these settings.")
        TextButton(onClick = onApplyToAll, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Use these settings for all podcasts") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShowOptionsSheet(
    title: String,
    subtitle: String?,
    show: ShowEntity,
    onClose: () -> Unit,
    /** Saves a change: it is made to the settings as they are when it is saved. */
    onSave: ((ShowEntity) -> ShowEntity) -> Unit,
    onOrder: (PlayOrder) -> Unit = { order -> onSave { it.copy(playOrder = order) } },
    extra: @Composable () -> Unit,
) {
    fun save(change: (ShowEntity) -> ShowEntity) = onSave(change)

    fun ads(change: (AdSettings) -> AdSettings) = save { it.copy(ads = change(it.ads)) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }

            SectionTitle("Order")
            ChoiceRow(listOf(PlayOrder.NEWEST_FIRST to "Newest first", PlayOrder.OLDEST_FIRST to "Oldest first"), show.playOrder, onOrder)
            Hint(
                when (show.playOrder) {
                    PlayOrder.NEWEST_FIRST -> "New episodes go in the queue when they come out."
                    PlayOrder.OLDEST_FIRST ->
                        "To catch up: the oldest unplayed episode goes in the queue. When you play it, the next one follows."
                },
            )

            SectionTitle("New episodes in the queue")
            ChoiceRow(
                listOf(QueueMode.NEXT to "Next", QueueMode.EARLY to "Early", QueueMode.ROTATION to "Rotation", QueueMode.OFF to "Off"),
                show.queueMode,
            ) { mode -> save { it.copy(queueMode = mode) } }
            Hint(
                when (show.queueMode) {
                    QueueMode.NEXT ->
                        "A new episode plays next. If the queue has an episode of this podcast, the new one waits for the next rotation."
                    QueueMode.EARLY ->
                        "A new episode goes in at place ${show.queuePosition}. " +
                            "If the queue has an episode of this podcast, the new one waits for the next rotation."
                    QueueMode.ROTATION -> "A new episode waits until each other podcast in the queue plays once."
                    QueueMode.OFF -> "New episodes do not go in the queue. You add them yourself."
                },
            )
            if (show.queueMode == QueueMode.EARLY) {
                StepperRow("Place in the queue", show.queuePosition, 2..20) { p -> save { it.copy(queuePosition = p) } }
            }
            StepperRow("Most in the queue", show.maxInQueue, 0..10, label = { if (it == 0) "No limit" else "$it" }) { n ->
                save { it.copy(maxInQueue = n) }
            }
            if (show.maxInQueue > 0) {
                SwitchRow(
                    "Newest replaces oldest",
                    show.replaceOlder,
                    "For news: the oldest episode leaves the queue when a new episode comes."
                ) { on ->
                    save { it.copy(replaceOlder = on) }
                }
            }

            SectionTitle("Downloads and playback")
            SwitchRow(
                "Keep the next episodes downloaded",
                show.autoDownload,
                "Episodes in the queue download first. Then the others download in the podcast's order."
            ) { on ->
                save { it.copy(autoDownload = on) }
            }
            StepperRow("Episodes to keep", show.keepDownloads, 1..20) { n -> save { it.copy(keepDownloads = n) } }
            SwitchRow(
                "Request without ad insertion",
                show.ads.withoutInsertedAds,
                "The app asks for the file as a download tool does. Some hosts then put in no adverts. " +
                    "The podcast may then not count your download as a listen.",
            ) { on -> ads { it.copy(withoutInsertedAds = on) } }
            Hint("Playback speed")
            val speeds = listOf<Float?>(null, 1.25f, 1.5f, 1.75f, 2f)
            ChoiceRow(speeds.map { it to (it?.let { s -> "$s×" } ?: "Normal") }, show.speed) { sp -> save { it.copy(speed = sp) } }

            SectionTitle("Adverts and sponsors")
            SwitchRow("Scan for adverts", show.ads.find, "The phone scans each episode after it downloads.") { on ->
                ads { it.copy(find = on) }
            }
            if (show.ads.find) {
                Hint("Where to look")
                ChoiceRow(
                    listOf(
                        AdSettings.Area.EDGES to "Start and end",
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
                SwitchRow(
                    "Compare two downloads",
                    show.ads.compare,
                    "Finds adverts that the host put in. The app downloads the scanned parts a second time."
                ) { on ->
                    ads { it.copy(compare = on) }
                }
                SwitchRow(
                    "Read transcript",
                    show.ads.transcribe,
                    "Finds sponsor messages that the hosts read. The app uses the feed's transcript, or makes a transcript on the phone."
                ) { on ->
                    ads { it.copy(transcribe = on) }
                }
                SwitchRow(
                    "Learn the intro and outro",
                    show.ads.introOutro,
                    "The app learns them once for each podcast, from two downloads."
                ) { on ->
                    ads { it.copy(introOutro = on) }
                }

                SectionTitle("Skip automatically")
                SwitchRow("Adverts", show.ads.skipAds) { on -> ads { it.copy(skipAds = on) } }
                SwitchRow("Sponsor messages", show.ads.skipSponsors) { on -> ads { it.copy(skipSponsors = on) } }
                SwitchRow("Intro", show.ads.skipIntro) { on -> ads { it.copy(skipIntro = on) } }
                SwitchRow("Outro", show.ads.skipOutro) { on -> ads { it.copy(skipOutro = on) } }
            }
            extra()
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** The show's feed address: the user can give the private ad-free feed that they pay for. */
@Composable
private fun FeedAddress(container: AppContainer, show: ShowEntity) {
    val scope = rememberCoroutineScope()
    SectionTitle("Your ad-free feed")
    Hint("If you pay for this podcast (Patreon, Supercast, Apple or the podcast's own site), paste your private feed address here.")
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
                    .onSuccess { message("The podcast now uses this feed") }
                    .onFailure { message("That feed could not be read: ${it.message}") }
            }
        }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Use this feed") }
    }
}

/** Tests whether the host puts adverts into this podcast's files, and whether "Request without ad insertion" avoids them. */
@Composable
private fun AdInsertionButton(container: AppContainer, show: ShowEntity) {
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf<AdInsertionCheck.Verdict?>(null) }
    TextButton(
        enabled = !testing,
        onClick = {
            testing = true
            scope.launch {
                verdict = container.adCheck.run(show.id)
                testing = false
            }
        },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) { Text(if (testing) "Testing ad insertion…" else "Test ad insertion") }
    verdict?.let {
        Hint(
            when (it) {
                AdInsertionCheck.Verdict.BLOCKED ->
                    "The host puts adverts into this podcast's files. \"Request without ad insertion\" avoids them."
                AdInsertionCheck.Verdict.INSERTED_BOTH_WAYS ->
                    "The host puts adverts into this podcast's files, also without ad insertion. Scan for adverts to skip them."
                AdInsertionCheck.Verdict.NONE_FOUND -> "The host put no adverts into the files in this test."
                AdInsertionCheck.Verdict.UNKNOWN -> "The host did not give the file sizes, so the test cannot tell."
            },
        )
    }
}
