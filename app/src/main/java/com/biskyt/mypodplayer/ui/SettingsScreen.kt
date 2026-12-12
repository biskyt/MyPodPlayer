package com.biskyt.mypodplayer.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.schedule.DailyTime
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.importer.ImportReport
import com.biskyt.mypodplayer.importer.OpmlFiles
import com.biskyt.mypodplayer.importer.PodcastAddict
import kotlinx.coroutines.launch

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
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        update { it.copy(speechOnDevice = granted) }
        if (!granted) message("The speech engine needs this permission to make transcripts")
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
                message("Checking for new episodes")
            }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Check now") }
            SwitchRow("Download on Wi-Fi only", s.wifiOnly) { on -> update { it.copy(wifiOnly = on) } }
            SwitchRow("Delete played downloads", s.deletePlayed) { on -> update { it.copy(deletePlayed = on) } }

            SectionTitle("Advert scans")
            SwitchRow("Only while charging", s.analyseWhileCharging, "Scans then do not use the battery.") { on ->
                update { it.copy(analyseWhileCharging = on) }
            }
            SwitchRow(
                "Use the phone's speech engine",
                s.speechOnDevice,
                "For podcasts with no transcript. The speech engine runs on the phone, on its NPU if it has one. Android asks for the microphone permission. The app records nothing.",
            ) { on ->
                if (on) microphone.launch(Manifest.permission.RECORD_AUDIO) else update { it.copy(speechOnDevice = false) }
            }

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
