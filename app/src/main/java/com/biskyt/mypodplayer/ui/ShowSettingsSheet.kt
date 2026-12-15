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
import com.biskyt.mypodplayer.core.ads.SkipOverrides
import com.biskyt.mypodplayer.core.queue.PlayOrder
import com.biskyt.mypodplayer.core.queue.Priorities
import com.biskyt.mypodplayer.data.ShowDefaults
import com.biskyt.mypodplayer.data.ShowEntity
import kotlinx.coroutines.launch

/** A show's own settings: where its new episodes go in the queue, its downloads, and what to find and skip. */
@Composable
fun ShowSettingsSheet(container: AppContainer, show: ShowEntity, host: String?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    ShowOptionsSheet(
        title = "Podcast Settings",
        subtitle = show.title,
        show = show,
        onClose = onClose,
        onSave = { change -> scope.launch { container.saveShow(show.id, change) } },
        onOrder = { order -> scope.launch { container.feeds.setPlayOrder(show.id, order) } },
        insertionTest = {
            host?.let { Hint("This podcast is hosted on $it.") }
            AdInsertionButton(container, show)
        },
        ownSkips = true,
    ) {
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
    insertionTest: @Composable () -> Unit = {},
    /** A podcast's own skip choices. Default Podcast Settings has none: Settings › Skip is the default. */
    ownSkips: Boolean = false,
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
            ChoiceRow(
                listOf(PlayOrder.NEWEST_FIRST to "Newest first", PlayOrder.OLDEST_FIRST to "Oldest first", PlayOrder.HYBRID to "Hybrid"),
                show.playOrder,
                onOrder,
            )
            Hint(
                when (show.playOrder) {
                    PlayOrder.NEWEST_FIRST -> "The newest unplayed episodes download and go in the queue first."
                    PlayOrder.OLDEST_FIRST -> "To catch up: the oldest unplayed episodes download and go in the queue first."
                    PlayOrder.HYBRID -> "New episodes first, then the back catalogue from its start: you catch up and keep up to date."
                },
            )

            SectionTitle("Priority in Up next")
            Hint("A higher priority plays more often. No episode waits for ever.")
            PRIORITY_CHOICES.forEach { c ->
                RadioRow(c.title, show.priority == c.priority, c.detail) { save { it.copy(priority = c.priority) } }
            }

            SectionTitle("Downloads and playback")
            SwitchRow(
                "Sync enabled",
                show.autoDownload,
                "The app keeps this podcast's next episodes downloaded, in Up next. Off: it downloads an episode only when you choose."
            ) { on ->
                save { it.copy(autoDownload = on) }
            }
            StepperRow("Episodes to keep", show.keepDownloads, 1..20) { n -> save { it.copy(keepDownloads = n) } }
            Hint("Playback speed")
            val speeds = listOf<Float?>(null, 1.25f, 1.5f, 1.75f, 2f)
            ChoiceRow(speeds.map { it to (it?.let { s -> "$s×" } ?: "Normal") }, show.speed) { sp -> save { it.copy(speed = sp) } }

            SectionTitle("Adverts and sponsors")
            Hint("Prevent ad insertion")
            INSERTION_CHOICES.forEach { c ->
                RadioRow(c.title, show.ads.insertion == c.insertion, c.detail) { ads { it.copy(insertion = c.insertion) } }
            }
            insertionTest()
            Hint("Scan after the download")
            SCAN_CHOICES.forEach { c ->
                RadioRow(c.title, show.ads.scan == c.scan, c.detail) { ads { it.copy(scan = c.scan) } }
            }

            if (ownSkips) SkipChoices(show.ads.skips) { change -> ads { it.copy(skips = change(it.skips)) } }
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

/** One scan level, as Podcast Settings shows it. */
private class ScanChoice(val scan: AdSettings.Scan, val title: String, val detail: String)

/** The four scan levels (the owner, 2026-12-13). Settings › Skip chooses what is skipped. */
private val SCAN_CHOICES = listOf(
    ScanChoice(AdSettings.Scan.NONE, "No scan", "Only \"Detect\" looks for inserted ads."),
    ScanChoice(AdSettings.Scan.AUDIO, "Audio scan", "Chapters, and the show's own intro and outro. No transcript."),
    ScanChoice(
        AdSettings.Scan.LIGHT,
        "Light scan",
        "Also a transcript of the start, the end and the likely ad breaks, to find sponsor reads and self promotion.",
    ),
    ScanChoice(AdSettings.Scan.FULL, "Full scan", "A transcript of the whole episode: finds the most, and takes the longest."),
)

/** One ad insertion choice, as Podcast Settings shows it. */
private class InsertionChoice(val insertion: AdSettings.Insertion, val title: String, val detail: String? = null)

private class PriorityChoice(val priority: Int, val title: String, val detail: String)

/** The priorities, with how often each plays (`Priorities.share`). */
private val PRIORITY_CHOICES = listOf(
    PriorityChoice(Priorities.ALWAYS_NEXT, "Always next", "Each new episode plays next, and stays next until it plays."),
) + Priorities.RANGE.map { p ->
    val title = when (p) {
        Priorities.RANGE.first -> "$p: highest"
        Priorities.DEFAULT -> "$p: normal"
        Priorities.RANGE.last -> "$p: lowest"
        else -> "$p"
    }
    val detail = if (p ==
        Priorities.RANGE.last
    ) {
        "Plays least often."
    } else {
        "Plays about ${Priorities.share(p)} times as often as priority 5."
    }
    PriorityChoice(p, title, detail)
}

/** The three ad insertion choices (the owner, 2026-12-13): only one is on. */
private val INSERTION_CHOICES = listOf(
    InsertionChoice(
        AdSettings.Insertion.ASK,
        "Ask the provider not to insert ads",
        "Some providers then put in no ads. The podcast may then not count your download as a listen.",
    ),
    InsertionChoice(
        AdSettings.Insertion.DETECT,
        "Detect and remove ad insertion",
        "The app downloads each episode a second time and skips the ads that differ.",
    ),
    InsertionChoice(AdSettings.Insertion.OFF, "Off"),
)

/**
 * Tests whether asking the provider not to insert ads works for this podcast's newest episode. It suggests "Ask" or
 * "Detect", with a button that sets it. "Off" is the user's own choice.
 */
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
    val result = verdict ?: return
    Hint(
        when (result) {
            AdInsertionCheck.Verdict.ASKING_WORKS -> "Asked not to insert ads, the provider gave the same file each time."
            AdInsertionCheck.Verdict.INSERTED -> "The provider puts different ads into each copy, also when asked not to."
            AdInsertionCheck.Verdict.UNKNOWN ->
                "The test cannot tell: fewer than two copies came, " +
                    "or the file is not MP3 and the sizes are the same."
        },
    )
    val best = result.best ?: return
    val name = INSERTION_CHOICES.first { it.insertion == best }.title
    if (show.ads.insertion == best) {
        Hint("Best choice: \"$name\". This podcast uses it.")
    } else {
        TextButton(onClick = {
            scope.launch { container.saveShow(show.id) { it.copy(ads = it.ads.copy(insertion = best)) } }
        }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Use the best choice: \"$name\"") }
    }
}

/** The show's own skip choices, over Settings › Skip (the owner, 2026-12-14). */
@Composable
private fun SkipChoices(own: SkipOverrides, onChange: ((SkipOverrides) -> SkipOverrides) -> Unit) {
    SectionTitle("Skip")
    Hint("The player skips each found part of a kind that is on, whatever found it.")
    SkipChoice("Adverts and sponsor messages", own.adverts) { v -> onChange { it.copy(adverts = v) } }
    SkipChoice("Intros", own.intros) { v -> onChange { it.copy(intros = v) } }
    SkipChoice("Outros", own.outros) { v -> onChange { it.copy(outros = v) } }
    SkipChoice("Self promotion", own.promos) { v -> onChange { it.copy(promos = v) } }
}

/** One of a show's own skip choices: the app default in Settings › Skip (null), skip (true) or do not skip (false). */
@Composable
private fun SkipChoice(title: String, value: Boolean?, onChange: (Boolean?) -> Unit) {
    Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
    ChoiceRow(listOf(null to "App default", true to "Skip", false to "Do not skip"), value, onChange)
}
