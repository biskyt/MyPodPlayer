package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.ui.theme.segmentColour

/** A progress line's height, and how much taller than it each found part is on each side, in pixels. */
internal data class BarSize(val line: Float, val raise: Float = 0f)

/** The test tag of a progress line with the found parts on it ([PartsProgress]). */
const val PARTS_PROGRESS = "parts-progress"

/**
 * Draws a progress line with the found parts in their colours on it, across the whole width: the track, the part
 * played, then each part (adverts, intros and so on). [BarSize.raise] makes the parts that much taller than the line on each
 * side. The seek bar, the cards in Up next and the mini player share it (the owner, 2026-12-16).
 */
internal fun DrawScope.drawParts(fraction: Float, durationMs: Long, segments: List<Segment>, colours: Pair<Color, Color>, bar: BarSize) {
    val (track, played) = colours
    val (line, raise) = bar
    val y = size.height / 2 - line / 2
    drawRoundRect(track, Offset(0f, y), Size(size.width, line), CornerRadius(line / 2))
    drawRoundRect(played, Offset(0f, y), Size(size.width * fraction, line), CornerRadius(line / 2))
    if (durationMs <= 0) return
    for (s in segments) {
        val x0 = size.width * s.startMs / durationMs
        val x1 = size.width * s.endMs / durationMs
        drawRoundRect(
            segmentColour(s.kind),
            Offset(x0, y - raise),
            Size((x1 - x0).coerceAtLeast(3f), line + 2 * raise),
            CornerRadius(minOf(3f, line / 2 + raise)),
        )
    }
}

/** A thin progress line, as on the cards in Up next and the mini player, with the episode's found parts on it. */
@Composable
fun PartsProgress(positionMs: Long, durationMs: Long, segments: List<Segment>, modifier: Modifier = Modifier, line: Dp = 3.dp) {
    val colours = MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.primary
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Canvas(modifier.height(line).testTag(PARTS_PROGRESS)) {
        drawParts(fraction, durationMs, segments, colours, BarSize(line.toPx()))
    }
}
