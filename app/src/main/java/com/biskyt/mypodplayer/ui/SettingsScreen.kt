package com.biskyt.mypodplayer.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.WorkManager
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.BuildConfig
import com.biskyt.mypodplayer.analysis.ModelFiles
import com.biskyt.mypodplayer.analysis.TextLog
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.PAUSE_BACK_MS
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.importer.ImportReport
import com.biskyt.mypodplayer.importer.OpmlFiles
import com.biskyt.mypodplayer.importer.PodcastAddict
import com.biskyt.mypodplayer.player.logsFile
import com.biskyt.mypodplayer.ui.theme.CARD_ALPHA
import com.biskyt.mypodplayer.work.Jobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer) {
    val settings by container.settings.settings.collectAsState(initial = null)
    val s = settings ?: return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val message = LocalMessage.current
    var pickTime by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<ImportReport?>(null) }
    var defaults by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var licences by remember { mutableStateOf(false) }

    fun update(change: (Settings) -> Settings) = scope.launch { container.settings.update(change) }

    fun runImport(block: suspend ((String) -> Unit) -> ImportReport) = scope.launch {
        importing = "Starting…"
        runCatching { block { importing = it } }
            .onSuccess { report = it }
            .onFailure { message("The import did not work: ${it.message}") }
        importing = null
    }

    val addict = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runImport { progress -> PodcastAddict.importFile(context, container, uri, progress) }
    }
    val opmlIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runImport { progress -> OpmlFiles.import(context, container, uri, progress) }
    }
    val opmlOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { OpmlFiles.export(context, container, uri) }
                    .onSuccess { message("The podcasts are exported") }
                    .onFailure { message("Could not save: ${it.message}") }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") }, colors = clearBarColors())
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            ScansCard(container, s) { pickTime = true }

            Group("Skip") {
                SwitchRow("Adverts and sponsor messages", s.skips.adverts) { on -> update { it.copy(skips = it.skips.copy(adverts = on)) } }
                SwitchRow("Intros", s.skips.intros) { on -> update { it.copy(skips = it.skips.copy(intros = on)) } }
                SwitchRow("Outros", s.skips.outros) { on -> update { it.copy(skips = it.skips.copy(outros = on)) } }
                SwitchRow("Self promotion", s.skips.promos, "The show's own tours, books, merch and Patreon.") { on ->
                    update { it.copy(skips = it.skips.copy(promos = on)) }
                }
                SwitchRow(
                    "Play an audible tone when skipping",
                    s.skipBleep,
                    "One beep for an intro or outro, two for an advert, three for a sponsor message.",
                ) { on -> update { it.copy(skipBleep = on) } }
            }

            Group("Scans") {
                LinkRow("Default Podcast Settings", "Each new podcast starts with these: scans, order and downloads") { defaults = true }
                SwitchRow("Only while charging", s.analyseWhileCharging, "Scans then do not use the battery.") { on ->
                    update { it.copy(analyseWhileCharging = on) }
                }
                SwitchRow(
                    "Make transcripts on the phone",
                    s.whisper,
                    "For podcasts with no transcript. Nothing leaves the phone.",
                ) { on -> update { it.copy(whisper = on) } }
                if (s.whisper) ModelFilesRow(container, container.speechFiles.getValue(container.speechModel(s)), "Speech model")
                ModelFilesRow(container, container.scanModels, "Sound and text models")
                SwitchRow(
                    "Keep transcripts",
                    s.keepTranscripts,
                    "Each scan keeps its transcript with the episode. It goes when the download goes.",
                ) { on -> update { it.copy(keepTranscripts = on) } }
                Row {
                    LogButton("Skip log", container.skipLog, container)
                    LogButton("Scan log", container.scanLog, container)
                }
                Hint("Share sends both logs as one file: each skip and each move in an episode, and each scan.")
            }

            Group("Playback") {
                StepperRow("Skip back", s.skipBackSeconds, 5..60, label = { "$it s" }) { v -> update { it.copy(skipBackSeconds = v) } }
                StepperRow("Skip forward", s.skipForwardSeconds, 5..120, label = {
                    "$it s"
                }) { v -> update { it.copy(skipForwardSeconds = v) } }
                SwitchRow(
                    "Go back ${PAUSE_BACK_MS / 1000} seconds after a pause",
                    s.backOnPause,
                    "Also after a call or when the headphones come out.",
                ) { on -> update { it.copy(backOnPause = on) } }
            }

            Group("Downloads") {
                SwitchRow("Download on Wi-Fi only", s.wifiOnly) { on -> update { it.copy(wifiOnly = on) } }
                SwitchRow("Delete played downloads", s.deletePlayed) { on -> update { it.copy(deletePlayed = on) } }
                LinkRow("Check for new episodes now", "Each day at ${s.checkTime}") {
                    container.jobs.checkNow()
                    message("The app checks for new episodes")
                }
                BackgroundRunning()
            }

            Group("Storage") { StorageRows(container) }

            Group("Backup") { BackupRows(container, s) }

            Group("Library") {
                LinkRow(
                    "Import from Podcast Addict",
                    "Your podcasts, played episodes, places and playlist. In Podcast Addict: Settings › Backup / Restore › Backup.",
                ) { addict.launch(arrayOf("*/*")) }
                LinkRow("Import an OPML file") { opmlIn.launch(arrayOf("*/*")) }
                LinkRow("Export your podcasts (OPML)") { opmlOut.launch("MyPodPlayer.opml") }
            }
            Hint("Search and top podcasts use your phone's country: ${s.country}.")

            // The owner, 2026-12-14: to tell which build is installed.
            Group("About") {
                InfoRow("Version", versionText())
                LinkRow("Open-source licences") { licences = true }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (licences) LicencesDialog { licences = false }
    if (defaults) {
        DefaultsSheet(container, s.showDefaults, onClose = { defaults = false }, onApplyToAll = { confirmAll = true })
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Use these settings for all your podcasts?") },
            text = {
                Text("The settings of each podcast change to these. Each podcast keeps its feed address and its learnt intro and outro.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAll = false
                    defaults = false
                    scope.launch {
                        container.applyDefaultsToAll()
                        message("All your podcasts now use these settings")
                    }
                }) { Text("Use for all") }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
        )
    }
    if (pickTime) {
        val state = rememberTimePickerState(s.checkTime.hour, s.checkTime.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            title = { Text("Daily check") },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    pickTime = false
                    val time = DailyTime(state.hour, state.minute)
                    scope.launch {
                        container.settings.update { it.copy(checkTime = time) }
                        container.jobs.scheduleDailyCheck(time, changed = true)
                        message("The app checks for new episodes every day at $time")
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
        )
    }
    importing?.let { now -> Progress("Importing podcasts", now) }
    report?.let { r ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text("Done") },
            text = {
                Text(
                    buildString {
                        append("${count(r.shows, "podcast")} added.\n")
                        if (r.played > 0) append("${r.played} episodes marked as played.\n")
                        if (r.resumed > 0) append("${r.resumed} episodes keep their place.\n")
                        if (r.queued > 0) append("${r.queued} episodes in the queue.\n")
                        if (r.notFound > 0) append("${r.notFound} episodes are no longer in their feeds.\n")
                        if (r.failedShows.isNotEmpty()) append("Could not read: ${r.failedShows.joinToString()}.")
                    }.trim(),
                )
            },
            confirmButton = { TextButton(onClick = { report = null }) { Text("OK") } },
        )
    }
}

/** A model's files: on the phone, downloading on Wi-Fi (with its progress), or a button to download them now. */
@Composable
private fun ModelFilesRow(container: AppContainer, files: ModelFiles, name: String) {
    val context = LocalContext.current
    val work by remember(files.key) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(files.key)
    }.collectAsState(initial = emptyList())
    val running = work.firstOrNull { !it.state.isFinished }
    val size = Formatter.formatShortFileSize(context, files.totalBytes)
    when {
        running != null -> {
            val done = running.progress.getFloat(Jobs.PROGRESS, 0f)
            Hint("$name: downloading on Wi-Fi, ${(done * 100).toInt()}% of $size.")
            LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
        }
        files.ready() -> Hint("$name: on the phone ($size).")
        else -> {
            Hint("$name: $size, downloaded once on Wi-Fi when a scan first needs it.")
            TextButton(onClick = {
                container.jobs.download(files)
            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Download now") }
        }
    }
}

/**
 * Settings › Skip log and Scan log: the log, with Share and Clear. Share sends one file with both logs (`logsFile`),
 * so that each skip can be examined with the scan that found its parts.
 */
@Composable
private fun LogButton(title: String, log: TextLog, container: AppContainer) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(
        onClick = { scope.launch { text = withContext(Dispatchers.IO) { log.read() } } },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) { Text(title) }
    text?.let { shown ->
        AlertDialog(
            onDismissRequest = { text = null },
            title = { Text(title) },
            text = {
                // The newest lines last, as written. The dialog shows the end of a long log.
                Text(
                    shown.ifEmpty { log.empty }.takeLast(SHOWN_CHARS),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE)),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) {
                                logsFile(
                                    context,
                                    listOf(
                                        "Skip log" to container.skipLog,
                                        "Scan log" to container.scanLog
                                    )
                                )
                            }
                            shareFile(context, file, "Share the logs")
                        }
                    },
                ) { Text("Share") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch(Dispatchers.IO) { log.clear() }
                        text = null
                    }) { Text("Clear") }
                    TextButton(onClick = { text = null }) { Text("Close") }
                }
            },
        )
    }
}

/** The dialog shows this much of the log's end. Share sends all of it. */
private const val SHOWN_CHARS = 20_000

/**
 * Whether Android lets the app run in the background without limits. Samsung phones often stop background work, so
 * the button opens the app's page in Android's settings: Battery › Unrestricted.
 */
@Composable
private fun BackgroundRunning() {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    var free by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    // Read again when the user comes back from Android's settings.
    LifecycleResumeEffect(Unit) {
        free = power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose {}
    }
    if (free) {
        Hint("The app can run in the background without limits.")
    } else {
        Hint("Android can stop downloads and scans in the background. To stop that, choose Battery › Unrestricted.")
        TextButton(
            onClick = {
                context.startActivity(
                    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                )
            },
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("Let the app run in the background") }
    }
}

/** A titled group of settings on a card (design 4, board 8). */
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 6.dp),
    )
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA)) {
        Column(Modifier.padding(vertical = 4.dp)) { content() }
    }
}

/** The advert scans at a glance: how many episodes are ready, where speech runs, and the daily check's time. */
@Composable
private fun ScansCard(container: AppContainer, s: Settings, onTime: () -> Unit) {
    val episodes = container.db.episodes()
    val ready by remember { episodes.observeQueuedScans(listOf(AnalysisState.DONE)) }.collectAsState(initial = 0)
    val waiting by remember {
        episodes.observeQueuedScans(listOf(AnalysisState.WAITING, AnalysisState.RUNNING))
    }.collectAsState(initial = 0)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.GraphicEq, null, tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Advert scans", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "$ready in Up next ready" + if (waiting > 0) " · $waiting in the queue" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("Speech runs on", if (container.speechModel(s).onNpu) "The NPU" else "The CPU", Modifier.weight(1f))
                Tile("Daily check", s.checkTime.toString(), Modifier.weight(1f).clickable(onClick = onTime))
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.background, modifier = modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** What the app keeps on the phone (the owner, 2026-12-13): episodes, the speech model and the rest. */
@Composable
private fun StorageRows(container: AppContainer) {
    val context = LocalContext.current
    val use by produceState<AppContainer.StorageUse?>(null) { value = container.storageUse() }
    val u = use
    if (u == null) {
        Hint("Counting…")
        return
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    InfoRow("Episodes", size(u.episodes))
    InfoRow("Speech model", size(u.speechModel))
    InfoRow("Other (pictures, the app's data)", size(u.other))
}

/** This build's version, as its release names it, and its build number: "1.0.4 (build 5)". */
internal fun versionText() = "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"
