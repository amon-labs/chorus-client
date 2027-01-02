package love.amon.chorus.ui.destinations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import love.amon.chorus.media.PlayableMediaItem
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.musictime.MusicTimeMapper
import love.amon.chorus.ui.components.ChorusArtworkBadge
import love.amon.chorus.ui.components.formatDurationMs
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibraryScreen(
    fixtures: List<PlayableMediaItem>,
    selectedMediaId: String?,
    playbackState: PlaybackSnapshot,
    offlineRetainedKeys: Set<String>,
    canPlay: Boolean,
    bottomContentPadding: Dp,
    onSelectTrack: (PlayableMediaItem) -> Unit,
    onPlayTrack: (PlayableMediaItem) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    val metrics = LocalChorusLayoutMetrics.current
    val haptics = LocalHapticFeedback.current

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("library_screen"),
        contentPadding = PaddingValues(
            start = metrics.contentHorizontalPadding,
            end = metrics.contentHorizontalPadding,
            top = 12.dp,
            bottom = bottomContentPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(metrics.itemSpacing)
    ) {
        item(key = "library_header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Local Rehearsal Library",
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text =
                        "${fixtures.size} legal fixtures · ${offlineRetainedKeys.size} offline retained. " +
                            "Selecting a track inspects it without changing playback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(fixtures, key = { it.mediaId }) { item ->
            val isCurrent = playbackState.currentItem?.mediaId == item.mediaId
            TrackSummaryCard(
                item = item,
                isCurrentPlayback = isCurrent,
                isPlaying = isCurrent && playbackState.isPlaying,
                isOfflineRetained = item.identity.cacheKey in offlineRetainedKeys,
                canPlay = canPlay,
                isSelectedDetail = item.mediaId == selectedMediaId,
                onInspect = { onSelectTrack(item) },
                onPlay = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPlayTrack(item)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TrackDetailScreen(
    item: PlayableMediaItem?,
    playbackState: PlaybackSnapshot,
    isOfflineRetained: Boolean,
    canPlay: Boolean,
    bottomContentPadding: Dp,
    onPlayTrack: (PlayableMediaItem) -> Unit,
    onPlayFromPosition: (PlayableMediaItem, Long) -> Unit,
    onToggleOffline: (PlayableMediaItem, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val metrics = LocalChorusLayoutMetrics.current
    val haptics = LocalHapticFeedback.current

    if (item == null) {
        TrackDetailPlaceholder(modifier = modifier)
        return
    }

    val isCurrentPlayback = playbackState.currentItem?.mediaId == item.mediaId
    val timeline = item.musicalTimeline

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("track_detail_${item.mediaId}"),
        contentPadding = PaddingValues(
            start = metrics.contentHorizontalPadding,
            end = metrics.contentHorizontalPadding,
            top = 12.dp,
            bottom = bottomContentPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing)
    ) {
        item(key = "detail_hero") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChorusArtworkBadge(
                            mediaId = item.mediaId,
                            size = 84.dp,
                            shape = MaterialTheme.shapes.large
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleLargeEmphasized,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = buildString {
                                    append("Duration ${formatDurationMs(item.durationMs)}")
                                    if (isCurrentPlayback) {
                                        append(if (playbackState.isPlaying) " · Playing" else " · Paused in Player")
                                    } else {
                                        append(" · Inspecting independently")
                                    }
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onPlayTrack(item)
                            },
                            enabled = canPlay,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("detail_play_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text(if (isCurrentPlayback && playbackState.isPlaying) "Restart" else "Play Track")
                        }
                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onToggleOffline(item, isOfflineRetained)
                            },
                            enabled = canPlay,
                            modifier = Modifier.testTag("detail_offline_button")
                        ) {
                            Icon(
                                imageVector = if (isOfflineRetained) {
                                    Icons.Rounded.DownloadDone
                                } else {
                                    Icons.Rounded.DownloadForOffline
                                },
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text(if (isOfflineRetained) "Offline" else "Keep")
                        }
                    }
                }
            }
        }

        if (timeline != null) {
            item(key = "detail_sections") {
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
                            text = "Musical Sections",
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text =
                                "Jump directly to a bar anchor when ready; " +
                                    "viewing sections does not interrupt current playback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        timeline.sectionMarkers.forEach { marker ->
                            val targetMs = MusicTimeMapper.coordinateToMediaPositionMs(
                                timeline = timeline,
                                bar = marker.startBar,
                                beat = 1
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = marker.name,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Bar ${marker.startBar} · ${formatDurationMs(targetMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                        onPlayFromPosition(item, targetMs)
                                    },
                                    enabled = canPlay,
                                    modifier = Modifier.testTag("section_play_${marker.name}")
                                ) {
                                    Text("Play from Bar ${marker.startBar}")
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "detail_rendition_identity") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Exact Rendition Identity",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = "Source: ${item.identity.source.displayLabel}\n" +
                            "Asset: ${item.identity.assetId} (v${item.identity.assetVersion})\n" +
                            "Rendition: ${item.identity.renditionProfile} (v${item.identity.renditionVersion})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TrackDetailPlaceholder(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag("track_detail_placeholder"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Select a track to inspect",
            style = MaterialTheme.typography.titleMediumEmphasized
        )
        Text(
            text = "Sections, tempo anchors, and offline status appear here without interrupting playback.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
