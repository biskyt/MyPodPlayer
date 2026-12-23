package com.biskyt.mypodplayer.ui

import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkManager
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.backup.AppBackup
import com.biskyt.mypodplayer.backup.BackupFiles
import com.biskyt.mypodplayer.data.BackupSchedule
import com.biskyt.mypodplayer.data.Settings
import com.biskyt.mypodplayer.work.Jobs
import kotlinx.coroutines.launch

/** Settings › Backup: back up now, how often by itself, and restore a backup file. */
@Composable
fun BackupRows(container: AppContainer, s: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val message = LocalMessage.current
    var asked by remember { mutableStateOf<AppBackup?>(null) }
    // Read again when a backup that the user asked for ends.
    val now by remember { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(Jobs.BACKUP_NOW) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val last by produceState<Long?>(null, now.map { it.state }) {
        value = BackupFiles.latest(context).takeIf { it.exists() }?.lastModified()
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { BackupFiles.read(context, uri) }
                    .onSuccess { asked = it }
                    .onFailure { message("That is not a MyPodPlayer backup: ${it.message}") }
            }
        }
    }
    LinkRow("Back up now", last?.let { "Last backup: ${DateUtils.getRelativeTimeSpanString(it)}" } ?: "No backup yet") {
        container.jobs.backUpNow()
        message("The app makes a backup")
    }
    Hint("Automatic backup")
    ChoiceRow(
        listOf(BackupSchedule.OFF to "Off", BackupSchedule.DAILY to "Daily", BackupSchedule.WEEKLY to "Weekly"),
        s.backupEvery,
    ) { every ->
        scope.launch {
            container.settings.update { it.copy(backupEvery = every) }
            container.jobs.scheduleBackup(every, changed = true)
        }
    }
    Hint(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Backups go to Download/MyPodPlayer, with no feed passwords. Android also keeps the latest in your Google account, and a new phone offers to restore it."
        } else {
            "Backups go to the app's own folder on the phone, which an uninstall deletes. Android also keeps the latest in your Google account."
        },
    )
    LinkRow("Restore a backup", "Your podcasts, played episodes, places, Up next and settings") {
        open.launch(arrayOf("*/*"))
    }
    asked?.let { backup ->
        RestoreQuestion(backup, onNo = { asked = null }) {
            asked = null
            container.startRestore(backup)
        }
    }
}

/** A new install that Android gave a backup to: offers to restore it, once. */
@Composable
fun RestoreOffer(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var offered by remember { mutableStateOf<AppBackup?>(null) }
    LaunchedEffect(Unit) { offered = BackupFiles.offered(context, container.db.shows().any()) }
    offered?.let { backup ->
        fun answered() {
            offered = null
            scope.launch { BackupFiles.markOffered(context, backup) }
        }
        RestoreQuestion(backup, onNo = ::answered) {
            answered()
            container.startRestore(backup)
        }
    }
}

@Composable
private fun RestoreQuestion(backup: AppBackup, onNo: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text("Restore this backup?") },
        text = {
            Text(
                "The backup of ${DateUtils.getRelativeTimeSpanString(backup.madeAt)} has ${backup.shows.size} podcasts. " +
                    "Your podcasts, played episodes, places, Up next and settings change to the backup's. " +
                    "Missing episodes download, and downloads that are not needed go.",
            )
        },
        confirmButton = { TextButton(onClick = onYes) { Text("Restore") } },
        dismissButton = { TextButton(onClick = onNo) { Text("Not now") } },
    )
}

/** The restore's progress and its outcome, wherever the user is in the app. */
@Composable
fun RestoreProgress(container: AppContainer, message: (String) -> Unit) {
    val step by container.restoring.collectAsStateWithLifecycle()
    step?.let { Progress("Restoring", it) }
    LaunchedEffect(Unit) { container.restored.collect(message) }
}
