package com.biskyt.mypodplayer.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.R
import com.biskyt.mypodplayer.core.ads.SegmentKind

/** The ground colour, under the show's colours. */
val Ground = Color(0xFF101413)

/** A round button or pill over the show's colours: a faint light glass. */
val Glass = Color.White.copy(alpha = 0.1f)

/** How strong a card is over the show's colours: nearly solid, so that its text stays easy to read. */
const val CARD_ALPHA = 0.92f

/** The opacity of an item that is off or cannot be used now. */
const val DIMMED_ALPHA = 0.38f

/**
 * The app's one look (design 4, the owner, 2026-12-12): a dark green-grey ground, light text and a mint accent. The
 * show's own colours come from its art, behind the screens ([com.biskyt.mypodplayer.ui.Ambient]).
 */
private val scheme = darkColorScheme(
    primary = Color(0xFFB8F2D0),
    onPrimary = Color(0xFF101413),
    primaryContainer = Color(0xFF1F2725),
    onPrimaryContainer = Color(0xFFB8F2D0),
    secondary = Color(0xFFF5C26B),
    onSecondary = Color(0xFF101413),
    secondaryContainer = Color(0xFF2A3431),
    onSecondaryContainer = Color(0xFFEEF3F0),
    tertiary = Color(0xFF8EC5FF),
    onTertiary = Color(0xFF101413),
    background = Ground,
    onBackground = Color(0xFFEEF3F0),
    surface = Ground,
    onSurface = Color(0xFFEEF3F0),
    surfaceVariant = Color(0xFF1F2725),
    onSurfaceVariant = Color(0xFF93A39C),
    surfaceContainerLowest = Color(0xFF0B0E0D),
    surfaceContainerLow = Color(0xFF151A19),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF1F2725),
    surfaceContainerHighest = Color(0xFF26302D),
    outline = Color(0xFF3A4744),
    outlineVariant = Color(0xFF26302D),
    error = Color(0xFFFFB4A0),
    onError = Color(0xFF101413),
)

/** Bricolage Grotesque (SIL Open Font License, `assets/licences`): the headings' typeface. */
@OptIn(ExperimentalTextApi::class)
private val headings = FontFamily(
    Font(R.font.bricolage_grotesque, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))),
    Font(R.font.bricolage_grotesque, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

private val typography = Typography().let { t ->
    fun TextStyle.heading(weight: FontWeight = FontWeight.ExtraBold) = copy(fontFamily = headings, fontWeight = weight)
    t.copy(
        displaySmall = t.displaySmall.heading(),
        headlineLarge = t.headlineLarge.heading(),
        headlineMedium = t.headlineMedium.heading(),
        headlineSmall = t.headlineSmall.heading(),
        titleLarge = t.titleLarge.heading(),
        titleMedium = t.titleMedium.heading(FontWeight.SemiBold),
    )
}

@Composable
fun PodTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        typography = typography,
        shapes = Shapes(
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ),
    ) {
        // Screens draw on the show's colours, not on a Surface: their text needs the light colour too.
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
    }
}

/** The colour of each kind of marked part, on the seek bar and in lists. */
fun segmentColour(kind: SegmentKind): Color = when (kind) {
    SegmentKind.AD -> Color(0xFFF5C26B)
    SegmentKind.SPONSOR -> Color(0xFFFF9E7A)
    SegmentKind.INTRO -> Color(0xFF8EC5FF)
    SegmentKind.OUTRO -> Color(0xFFC9B8FF)
    SegmentKind.PROMO -> Color(0xFFF2A7D8)
}
