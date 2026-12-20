package love.amon.chorus.ui.destinations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import love.amon.chorus.media.PlayableMediaItem
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.ui.components.ChorusArtworkBadge
import love.amon.chorus.ui.components.formatDurationMs
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    activeAccountLabel: String?,
    fixtures: List<PlayableMediaItem>,
    playbackState: PlaybackSnapshot,
    offlineRetainedKeys: Set<String>,
    bottomContentPadding: Dp,
    onActivateLocalAccount: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenMusicSources: () -> Unit,
    onInspectTrack: (PlayableMediaItem) -> Unit,
    onPlayTrack: (PlayableMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    val metrics = LocalChorusLayoutMetrics.current
    val haptics = LocalHapticFeedback.current
    val isSignedIn = activeAccountLabel != null

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("home_screen"),
        contentPadding = PaddingValues(
            start = metrics.contentHorizontalPadding,
            end = metrics.contentHorizontalPadding,
            top = 12.dp,
            bottom = bottomContentPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing)
    ) {
        if (!isSignedIn) {
            item(key = "account_gate") {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Start a Local Rehearsal Session",
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text =
                                "Activate a local AccountSession to authorize bundled rehearsal fixtures " +
                                    "and enable Media3 playback.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onActivateLocalAccount()
                            },
                            modifier = Modifier.testTag("home_activate_account")
                        ) {
                            Text("Activate Local Account")
                        }
                    }
                }
            }
        }

        item(key = "section_rehearsal_fixtures") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Ready to Rehearse",
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = "Select a track to inspect sections without interrupting playback, or tap Play to start.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(fixtures, key = { it.mediaId }) { item ->
            val isCurrentlyPlaying = playbackState.currentItem?.mediaId == item.mediaId
            val isRetained = item.identity.cacheKey in offlineRetainedKeys
            TrackSummaryCard(
                item = item,
                isCurrentPlayback = isCurrentlyPlaying,
                isPlaying = isCurrentlyPlaying && playbackState.isPlaying,
                isOfflineRetained = isRetained,
                canPlay = isSignedIn,
                onInspect = { onInspectTrack(item) },
                onPlay = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPlayTrack(item)
                }
            )
        }

        item(key = "secondary_shortcuts") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Session & Sources",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = activeAccountLabel?.let {
                            "Signed in as $it · Local legal fixtures active."
                        } ?: "Signed out · Account and local source status remain inspectable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onOpenAccount,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_open_account")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text("Account", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            onClick = onOpenMusicSources,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("home_open_sources")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudOff,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text("Sources", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun TrackSummaryCard(
    item: PlayableMediaItem,
    isCurrentPlayback: Boolean,
    isPlaying: Boolean,
    isOfflineRetained: Boolean,
    canPlay: Boolean,
    onInspect: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    isSelectedDetail: Boolean = false
) {
    val metrics = LocalChorusLayoutMetrics.current
    val containerColor = when {
        isSelectedDetail -> MaterialTheme.colorScheme.secondaryContainer
        isCurrentPlayback -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    ElevatedCard(
        onClick = onInspect,
        modifier = modifier
            .fillMaxWidth()
            .testTag("track_card_${item.mediaId}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ChorusArtworkBadge(
                mediaId = item.mediaId,
                size = 52.dp,
                shape = MaterialTheme.shapes.medium
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(item.subtitle)
                        append(" · ")
                        append(formatDurationMs(item.durationMs))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (isCurrentPlayback) {
                        Text(
                            text = if (isPlaying) "Now Playing" else "Paused in Player",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                    if (isOfflineRetained) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DownloadDone,
                                contentDescription = "Offline retained",
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.sizeIn(maxWidth = 14.dp, maxHeight = 14.dp)
                            )
                            Text(
                                text = "Offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            FilledTonalIconButton(
                onClick = onPlay,
                enabled = canPlay,
                modifier = Modifier
                    .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                    .testTag("track_play_${item.mediaId}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play ${item.title}"
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
