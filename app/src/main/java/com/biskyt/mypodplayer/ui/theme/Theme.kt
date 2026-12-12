package com.biskyt.mypodplayer.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.core.ads.SegmentKind

private val dark = darkColorScheme(
    primary = Color(0xFFC9B8FF),
    onPrimary = Color(0xFF2E1A72),
    primaryContainer = Color(0xFF45318F),
    onPrimaryContainer = Color(0xFFE7DEFF),
    secondary = Color(0xFFFFC857),
    onSecondary = Color(0xFF3F2E00),
    tertiary = Color(0xFF7FD8C4),
    background = Color(0xFF11131A),
    surface = Color(0xFF11131A),
    surfaceContainer = Color(0xFF1C1E27),
    surfaceContainerHigh = Color(0xFF262833),
)

private val light = lightColorScheme(
    primary = Color(0xFF5B3CC4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7DEFF),
    onPrimaryContainer = Color(0xFF1B0063),
    secondary = Color(0xFF7A5900),
    tertiary = Color(0xFF006B5B),
)

/** Material You: the colours come from the wallpaper on Android 12 and later. */
@Composable
fun PodTheme(content: @Composable () -> Unit) {
    val darkTheme = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (darkTheme) {
            dynamicDarkColorScheme(
                context
            )
        } else {
            dynamicLightColorScheme(context)
        }
        darkTheme -> dark
        else -> light
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

/** The colour of each kind of marked part, on the seek bar and in lists. */
fun segmentColour(kind: SegmentKind): Color = when (kind) {
    SegmentKind.AD -> Color(0xFFFF6B6B)
    SegmentKind.SPONSOR -> Color(0xFFFFC857)
    SegmentKind.INTRO -> Color(0xFF7FD8C4)
    SegmentKind.OUTRO -> Color(0xFF8AB4F8)
}
