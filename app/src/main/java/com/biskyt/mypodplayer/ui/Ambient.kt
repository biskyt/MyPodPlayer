package com.biskyt.mypodplayer.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.biskyt.mypodplayer.ui.theme.Ground

/**
 * The show's colours behind a screen (the owner, 2026-12-12: "faded cover art or blurred colours to match the current
 * show"): its art, small and blurred, fades into the ground colour. With no art, only the ground colour.
 */
@Composable
fun Ambient(art: String?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Ground)) {
        if (art != null) {
            AsyncImage(
                // A small picture is enough for a blur, and quick to decode.
                model = ImageRequest.Builder(LocalPlatformContext.current).data(art).size(ART_PX).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(ART_SHARE)
                    // Android 11 and earlier have no blur: the picture is fainter there.
                    .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(BLUR) else Modifier)
                    .alpha(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) STRENGTH else STRENGTH / 2),
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Ground.copy(alpha = 0.15f), 0.4f to Ground.copy(alpha = 0.7f), 0.68f to Ground),
            ),
        )
    }
}

/** A top bar over [Ambient]: clear, and the ground colour once the page scrolls under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun clearBarColors() = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Ground)

private const val ART_PX = 160
private const val ART_SHARE = 0.7f
private const val STRENGTH = 0.6f
private val BLUR = 70.dp
