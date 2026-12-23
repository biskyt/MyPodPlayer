package com.biskyt.mypodplayer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.data.EpisodeRow
import com.biskyt.mypodplayer.data.LiveProgress
import com.biskyt.mypodplayer.data.with
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/** Shows a short message at the bottom of the screen. */
val LocalMessage = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Opens Android's share screen for [file] (one that `res/xml/shared_files.xml` lists), with [title] over it. */
fun shareFile(context: android.content.Context, file: java.io.File, title: String) {
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = android.content.Intent(
        android.content.Intent.ACTION_SEND
    ).setType("text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(android.content.Intent.createChooser(send, title))
}

/** The player's place and the progress of downloads and scans, as they are now. Null: only the saved values show. */
val LocalLive = staticCompositionLocalOf<LiveProgress?> { null }

/**
 * The row with what is known of its episode now ([LiveProgress]): the player's place, a download's bytes and a scan's
 * step are not saved each second.
 */
@Composable
fun EpisodeRow.live(): EpisodeRow {
    val live = LocalLive.current ?: return this
    val now by remember(live, id) { live.of(id) }.collectAsStateWithLifecycle(initialValue = null)
    return with(now)
}

/** Opens an episode's details page. */
val LocalOpenEpisode = staticCompositionLocalOf<(Long) -> Unit> { {} }

@Composable
fun Art(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    val shape = RoundedCornerShape(corner)
    SubcomposeAsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(shape),
        loading = { ArtPlaceholder(size) },
        error = { ArtPlaceholder(size) },
    )
}

@Composable
private fun ArtPlaceholder(size: Dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Podcasts, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(size / 2))
    }
}

/** "1:02:03" or "12:34". */
fun clock(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)

/** "1 h 5 min" or "42 min". */
fun length(ms: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms).coerceAtLeast(1)
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

fun day(ms: Long): String = if (ms <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

fun kindName(kind: SegmentKind) = when (kind) {
    SegmentKind.AD -> "Advert"
    SegmentKind.SPONSOR -> "Sponsor"
    SegmentKind.INTRO -> "Intro"
    SegmentKind.OUTRO -> "Outro"
    SegmentKind.PROMO -> "Self promotion"
}

/** "1 episode" or "3 episodes". */
fun count(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

/** The message for a play from Up next of an episode that still downloads: nothing in Up next streams. */
const val NOT_DOWNLOADED_YET = "This episode plays when its download is done"
