package com.biskyt.mypodplayer.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.WorkManager
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.data.SpeechModel
import com.biskyt.mypodplayer.importer.ImportReport
import com.biskyt.mypodplayer.importer.OpmlFiles
import com.biskyt.mypodplayer.importer.PodcastAddict
import com.biskyt.mypodplayer.work.Jobs
import com.biskyt.mypodplayer.work.SpeechTestWorker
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
        TopAppBar(title = { Text("Settings") })
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle("Podcasts")
            TextButton(onClick = { defaults = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Default Podcast Settings") }
            Hint("The settings that new podcasts start with: order, queue, downloads and adverts.")

            SectionTitle("New episodes")
            Column(Modifier.fillMaxWidth().clickable { pickTime = true }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("Check for new episodes every day at", style = MaterialTheme.typography.bodyLarge)
                Text(s.checkTime.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            }
            TextButton(onClick = {
                container.jobs.checkNow()
                message("The app checks for new episodes")
            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Check now") }
            SwitchRow("Download on Wi-Fi only", s.wifiOnly) { on -> update { it.copy(wifiOnly = on) } }
            SwitchRow("Delete played downloads", s.deletePlayed) { on -> update { it.copy(deletePlayed = on) } }

            BackgroundRunning()

            SectionTitle("Advert scans")
            SwitchRow("Only while charging", s.analyseWhileCharging, "Scans then do not use the battery.") { on ->
                update { it.copy(analyseWhileCharging = on) }
            }
            SwitchRow(
                "Make transcripts on the phone",
                s.whisper,
                "For podcasts with no transcript. Whisper runs on the phone, on its NPU if it has one. Nothing leaves the phone.",
            ) { on -> update { it.copy(whisper = on) } }
            if (s.whisper) {
                SectionTitle("Speech model")
                // Five models do not fit in one row: one line each, with what it is under it.
                SpeechModel.entries.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = s.speechModel == m, role = Role.RadioButton) { update { it.copy(speechModel = m) } }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = s.speechModel == m, onClick = null)
                        Column(Modifier.weight(1f)) {
                            Text(m.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                modelHint(m),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                SpeechModelFiles(container, s.speechModel)
                SpeechTest(container)
            }
            SwitchRow(
                "Keep transcripts",
                s.keepTranscripts,
                "Each scan keeps its transcript with the episode. It goes when the download goes.",
            ) { on -> update { it.copy(keepTranscripts = on) } }
            ScanLogButton(container)

            SectionTitle("Playback")
            SwitchRow(
                "Bleep when an advert is skipped",
                s.skipBleep,
                "A short, soft tone, so that you know that a part was skipped."
            ) { on ->
                update { it.copy(skipBleep = on) }
            }
            StepperRow("Skip back", s.skipBackSeconds, 5..60, label = { "$it s" }) { v -> update { it.copy(skipBackSeconds = v) } }
            StepperRow("Skip forward", s.skipForwardSeconds, 5..120, label = {
                "$it s"
            }) { v -> update { it.copy(skipForwardSeconds = v) } }

            SectionTitle("Import podcasts")
            TextButton(onClick = { addict.launch(arrayOf("*/*")) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("From a Podcast Addict backup")
            }
            Hint(
                "Imports your podcasts, played episodes, resume points and playlist. To make the backup in Podcast Addict: Settings › Backup / Restore › Backup."
            )
            TextButton(onClick = {
                opmlIn.launch(arrayOf("*/*"))
            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("From an OPML file") }
            TextButton(onClick = {
                opmlOut.launch("MyPodPlayer.opml")
            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Export podcasts as OPML") }

            SectionTitle("Discover")
            Hint("Search and top podcasts use your phone's country: ${s.country}.")
        }
    }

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
    importing?.let { now ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Importing podcasts") },
            text = {
                Column {
                    Text(now)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
                }
            },
            confirmButton = {},
        )
    }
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

/** What each speech model is, in one line. */
private fun modelHint(model: SpeechModel) = when (model) {
    SpeechModel.WHISPER_BASE_EN -> "OpenAI's Whisper, all on the CPU. Slower, and it uses more battery."
    SpeechModel.WHISPER_TINY_EN -> "A smaller Whisper, all on the CPU: faster, with less accurate words."
    SpeechModel.QUALCOMM_BASE -> "Qualcomm's Whisper for the Snapdragon 8 Gen 3, all on the NPU. Apache License 2.0."
    SpeechModel.QUALCOMM_TINY -> "Qualcomm's smaller Whisper, all on the NPU. Apache License 2.0."
    SpeechModel.WAV2VEC2 -> "Meta's Wav2Vec2: all the words in one pass, on the CPU. Poorer words on talk. Apache License 2.0."
}

/** A speech model's files: on the phone, downloading (with its progress), or a button to download them now. */
@Composable
private fun SpeechModelFiles(container: AppContainer, model: SpeechModel) {
    val context = LocalContext.current
    val files = container.speechFiles.getValue(model)
    val work by remember(model) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(Jobs.modelWork(model))
    }.collectAsState(initial = emptyList())
    val running = work.firstOrNull { !it.state.isFinished }
    val size = Formatter.formatShortFileSize(context, files.totalBytes)
    when {
        running != null -> {
            val done = running.progress.getFloat(Jobs.PROGRESS, 0f)
            Hint("The speech model downloads on Wi-Fi: ${(done * 100).toInt()}% of $size.")
            LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
        }
        files.ready() -> Hint("The speech model is on the phone ($size).")
        else -> {
            Hint("The speech model ($size) downloads once, on Wi-Fi, when a scan first needs it.")
            TextButton(onClick = { container.jobs.downloadModel(model) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Download the speech model now")
            }
        }
    }
}

/**
 * Settings › Test speech models: one button runs the whole test (see [SpeechTestWorker]). It shows the part that runs,
 * and when the test ends, Share sends its report file.
 */
@Composable
private fun SpeechTest(container: AppContainer) {
    val context = LocalContext.current
    val work by remember { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(Jobs.SPEECH_TEST) }
        .collectAsState(initial = emptyList())
    val info = work.firstOrNull()
    val running = info != null && !info.state.isFinished
    if (running) {
        val part = info.progress.getString(SpeechTestWorker.PART) ?: "Starting"
        val done = info.progress.getFloat(Jobs.PROGRESS, -1f)
        Hint("The speech test runs: $part.")
        if (done >= 0) {
            LinearProgressIndicator(progress = { done }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
        }
    } else {
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { container.jobs.testSpeech() }) { Text("Test speech models") }
            if (info?.state?.isFinished == true) TextButton(onClick = { shareReport(context) }) { Text("Share the test report") }
        }
        Hint("The test downloads each model and one minute of a test episode, then runs each model and writes a report.")
    }
}

/** Shares the speech test's report as a file. */
private fun shareReport(context: android.content.Context) {
    val file = SpeechTestWorker.reportFile(context)
    if (file.exists()) shareFile(context, file, "Share the test report")
}

/** Settings › Scan log: what each scan did and how long it took, with Share and Clear. */
@Composable
private fun ScanLogButton(container: AppContainer) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(
        onClick = { scope.launch { text = withContext(Dispatchers.IO) { container.scanLog.read() } } },
        modifier = Modifier.padding(horizontal = 8.dp),
    ) { Text("Scan log") }
    text?.let { log ->
        AlertDialog(
            onDismissRequest = { text = null },
            title = { Text("Scan log") },
            text = {
                // The newest lines last, as written. The dialog shows the end of a long log.
                Text(
                    log.ifEmpty { "No scans yet." }.takeLast(SHOWN_CHARS),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE)),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { shareText(context, log, "Share the scan log") },
                    enabled = log.isNotEmpty(),
                ) { Text("Share") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch(Dispatchers.IO) { container.scanLog.clear() }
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
