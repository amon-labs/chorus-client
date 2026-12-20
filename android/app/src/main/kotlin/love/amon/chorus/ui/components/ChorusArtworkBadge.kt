package love.amon.chorus.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import love.amon.chorus.ui.theme.provisionalRecordingAtmosphere

/**
 * Provisional rounded-rectangle recording badge scoped to local fixture metadata.
 *
 * Keeps visual weight and silhouette parity with Apple's artwork slots without introducing
 * Coil prematurely before real remote/local image consumers exist.
 */
@Composable
fun ChorusArtworkBadge(
    mediaId: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    darkTheme: Boolean = isSystemInDarkTheme()
) {
    val atmosphere = provisionalRecordingAtmosphere(mediaId)
    val containerColor = atmosphere.container(darkTheme)
    val contentColor = atmosphere.content(darkTheme)

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        if (size >= 96.dp) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(size * 0.34f)
                )
                Text(
                    text = atmosphere.monogram,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
            }
        } else {
            Text(
                text = atmosphere.monogram,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor
            )
        }
    }
}

fun formatDurationMs(positionMs: Long): String {
    val clampedSeconds = (positionMs.coerceAtLeast(0L) / 1_000L)
    val minutes = clampedSeconds / 60L
    val seconds = clampedSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
