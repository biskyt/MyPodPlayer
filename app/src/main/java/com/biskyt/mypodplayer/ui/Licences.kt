package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * An open-source part of the app, or a model that the app downloads, with its copyright and licence. Each licence
 * asks that its notice goes with the app: the owner, 2026-12-14, made the app proprietary in 1.0.9.
 */
data class Notice(val name: String, val copyright: String, val licence: Licence)

/** A licence's name, and its full text in the app's assets (null: the licence is only online). */
data class Licence(val name: String, val file: String?)

private val APACHE = Licence("Apache License 2.0", "licences/Apache-2.0.txt")
private val MIT = Licence("MIT License", "licences/MIT.txt")

/** Every notice, in the order that the dialog shows them. Add one for each new library or model. */
val NOTICES = listOf(
    Notice(
        "AndroidX, Jetpack Compose, Media3, Room, WorkManager and DataStore",
        "Copyright The Android Open Source Project",
        APACHE,
    ),
    Notice("Kotlin, kotlinx.coroutines and kotlinx.serialization", "Copyright JetBrains s.r.o. and contributors", APACHE),
    Notice("Guava and JSpecify", "Copyright The Guava Authors and the JSpecify Authors", APACHE),
    Notice("OkHttp and Okio", "Copyright Square, Inc.", APACHE),
    Notice("Coil", "Copyright Coil Contributors", APACHE),
    Notice("TensorFlow Lite", "Copyright The TensorFlow Authors", APACHE),
    Notice("ONNX Runtime", "Copyright (c) Microsoft Corporation", MIT),
    Notice(
        "Qualcomm AI Engine Direct (QNN) runtime",
        "Copyright Qualcomm Technologies, Inc.",
        Licence("Qualcomm AI Hub Model License: softwarecenter.qualcomm.com", null),
    ),
    Notice(
        "Bricolage Grotesque font",
        "Copyright 2022 The Bricolage Grotesque Project Authors",
        Licence("SIL Open Font License 1.1", "licences/BricolageGrotesque-OFL.txt"),
    ),
    Notice("Whisper speech models and word list (downloaded)", "Copyright (c) 2022 OpenAI", MIT),
    Notice("Whisper-Tiny for Snapdragon (downloaded)", "Qualcomm Technologies, Inc., from OpenAI's Whisper", APACHE),
    Notice("YAMNet sound model (downloaded)", "Copyright The TensorFlow Authors", APACHE),
    Notice("all-MiniLM-L6-v2 text model (downloaded)", "Copyright Nils Reimers and the sentence-transformers authors", APACHE),
    Notice(
        "SponsorBlock's segments (part of the advert finder's training data)",
        "SponsorBlock's contributors (sponsor.ajay.app), from the Xenova/sponsorblock-768 dataset",
        Licence("Creative Commons BY-NC-SA 4.0: creativecommons.org/licenses/by-nc-sa/4.0", null),
    ),
)

/** Settings › About › Open-source licences: every notice, and a licence's full text when its name is tapped. */
@Composable
fun LicencesDialog(onClose: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Open-source licences") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                NOTICES.forEach { n ->
                    Column {
                        Text(n.name, style = MaterialTheme.typography.titleSmall)
                        Text(n.copyright, style = MaterialTheme.typography.bodySmall)
                        val file = n.licence.file
                        if (file != null) {
                            TextButton(onClick = { open = file }) { Text(n.licence.name) }
                        } else {
                            Text(n.licence.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
    open?.let { file -> LicenceText(file) { open = null } }
}

@Composable
private fun LicenceText(file: String, onClose: () -> Unit) {
    val context = LocalContext.current
    // Read off the main thread: a slow disk would hold up the dialog's first frame.
    val text by produceState("", file) {
        value = withContext(Dispatchers.IO) { context.assets.open(file).bufferedReader().use { it.readText() } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
