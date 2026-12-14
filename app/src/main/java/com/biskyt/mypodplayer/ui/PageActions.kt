package com.biskyt.mypodplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.biskyt.mypodplayer.ui.theme.DIMMED_ALPHA
import com.biskyt.mypodplayer.ui.theme.Glass

/**
 * The art at the top of a page (the episode and podcast pages), with a shadow. With [onClick], a tap does it, and a
 * screen reader reads the art as a button named [label].
 */
@Composable
fun PageArt(url: String?, size: Dp, label: String? = null, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(ART_CORNER)
    val tap = if (onClick == null) {
        Modifier
    } else {
        // Clipped first, so that the press shows only on the rounded art.
        Modifier.clip(shape).clickable(onClick = onClick).semantics { label?.let { contentDescription = it } }
    }
    Surface(shape = shape, shadowElevation = 10.dp, modifier = tap) { Art(url, size, corner = ART_CORNER) }
}

private val ART_CORNER = 20.dp

/**
 * One of a page's round actions (the episode and podcast pages): an icon over a short label. A switch gives [on], so
 * that TalkBack says whether it is on.
 */
@Composable
fun RowScope.RoundAction(icon: ImageVector, label: String, enabled: Boolean = true, on: Boolean? = null, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clickable(enabled = enabled, onClick = onClick)
            .then(if (on != null) Modifier.semantics { selected = on } else Modifier).padding(vertical = 4.dp)
            .alpha(if (enabled) 1f else DIMMED_ALPHA),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(shape = CircleShape, color = Glass, modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null) }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A page's actions used less often (design 4, board 7), on a sheet. A delete is in the error colour. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreSheet(title: String, actions: List<EpisodeAction>, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        actions.forEach { a ->
            val delete = a.role == EpisodeAction.Role.DELETE
            ListItem(
                headlineContent = {
                    Text(a.label, color = if (delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable {
                    onClose()
                    a.run()
                },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
