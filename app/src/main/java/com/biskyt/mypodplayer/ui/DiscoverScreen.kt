package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.search.FoundShow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Search the Apple Podcasts directory, see the top shows, or add a feed by its address. */
@Composable
fun DiscoverScreen(container: AppContainer) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FoundShow>?>(null) }
    var chart by remember { mutableStateOf<List<FoundShow>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val adding = remember { mutableStateListOf<String>() }
    val subscribed by remember { container.db.shows().observeSubscribed() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val subscribedUrls = subscribed.map { it.feedUrl }.toSet()
    val settings by container.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val message = LocalMessage.current
    val looksLikeUrl = query.trim().startsWith("http")

    LaunchedEffect(settings?.country) {
        val country = settings?.country ?: return@LaunchedEffect
        chart = runCatching { container.directory.top(country) }.getOrDefault(emptyList())
    }
    LaunchedEffect(query, settings?.country) {
        val term = query.trim()
        // A new search, or a feed address: an earlier search's error no longer applies.
        error = null
        if (term.length < 2 || looksLikeUrl) {
            results = null
            loading = false
            return@LaunchedEffect
        }
        delay(400)
        loading = true
        try {
            results = failureOf { container.directory.search(term, settings?.country ?: "GB") }
                .onFailure { error = "The search did not work: ${it.message}" }.getOrNull()
        } finally {
            loading = false
        }
    }

    fun subscribe(url: String, title: String) {
        // The keyboard covered the "Subscribed" message (the owner's Play videos, 2026-12-18).
        keyboard?.hide()
        adding += url
        scope.launch {
            runCatching { container.feeds.subscribe(url) }
                .onSuccess { message("Subscribed to $title") }
                .onFailure { message("Could not read the feed of $title: ${it.message}") }
            adding -= url
        }
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "Discover",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp)
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search podcasts, or paste a feed address") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { if (looksLikeUrl) subscribe(query.trim(), query.trim()) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (looksLikeUrl) {
            FilledTonalButton(onClick = { subscribe(query.trim(), query.trim()) }, modifier = Modifier.padding(16.dp)) {
                Text("Subscribe to this feed")
            }
        }
        if (loading) CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        val shown = results ?: chart
        // One column on a phone, two or more on a wide screen.
        LazyVerticalGrid(columns = GridCells.Adaptive(340.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (results == null && chart.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Top podcasts") }
            }
            items(shown, key = { it.feedUrl }) { show ->
                FoundRow(show, show.feedUrl in subscribedUrls, show.feedUrl in adding) { subscribe(show.feedUrl, show.title) }
            }
        }
    }
}

@Composable
private fun FoundRow(show: FoundShow, subscribed: Boolean, adding: Boolean, onSubscribe: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(show.imageUrl, 60.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(show.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    show.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                show.genre?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
            }
            when {
                subscribed -> Icon(
                    Icons.Rounded.Check,
                    "Subscribed",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(12.dp)
                )
                adding -> CircularProgressIndicator(Modifier.padding(12.dp))
                else -> OutlinedButton(onClick = onSubscribe) { Text("Subscribe") }
            }
        }
    }
}

/**
 * Runs [block] and gives its result or its failure. A cancellation is not a failure: the search stops when the user
 * types on, and before 1.1.3 that showed "The search did not work: The coroutine scope left the composition".
 */
internal suspend fun <T> failureOf(block: suspend () -> T): Result<T> =
    runCatching { block() }.onFailure { if (it is CancellationException) throw it }
