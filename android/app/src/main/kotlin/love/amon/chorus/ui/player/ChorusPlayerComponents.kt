package love.amon.chorus.ui.player

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.delay
import love.amon.chorus.media.PlayableMediaItem
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.musictime.MusicTimeSnapshot
import love.amon.chorus.ui.adaptive.ChorusFoldPosture
import love.amon.chorus.ui.components.ChorusArtworkBadge
import love.amon.chorus.ui.components.formatDurationMs
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics

/**
 * Local-only high-frequency UI clock tick.
 *
 * Scoped strictly to time/progress leaf composables so 80ms playback ticks never trigger
 * recomposition of the navigation shell or collection lists.
 */
@Composable
private fun rememberMusicTimeTickNanos(isPlaying: Boolean, timelineEpoch: Long): Long {
    var clockNanos by remember { mutableLongStateOf(SystemClock.elapsedRealtimeNanos()) }
    LaunchedEffect(isPlaying, timelineEpoch) {
        clockNanos = SystemClock.elapsedRealtimeNanos()
        while (isPlaying) {
            delay(80L)
            clockNanos = SystemClock.elapsedRealtimeNanos()
        }
    }
    return clockNanos
}

/**
 * Persistent Mini Player bound to the shared Media3 [PlaybackSnapshot].
 *
 * - Stays visible whenever a track is loaded, including while paused.
 * - Rounded container + rounded-rectangle artwork badge + expressive tinted Play/Pause button
 *   for cross-platform Squint Test parity while preserving native M3 Expressive craft.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChorusMiniPlayer(
    state: PlaybackSnapshot,
    enabled: Boolean,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentItem = state.currentItem ?: return
    val metrics = LocalChorusLayoutMetrics.current
    val haptics = LocalHapticFeedback.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("mini_player")
            .semantics {
                stateDescription =
                    if (state.isPlaying) "Playing ${currentItem.title}" else "Paused ${currentItem.title}"
            },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Open Now Playing",
                    onClick = onExpand
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = metrics.miniPlayerHeight)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ChorusArtworkBadge(
                    mediaId = currentItem.mediaId,
                    size = metrics.miniPlayerArtworkSize,
                    shape = MaterialTheme.shapes.small
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = currentItem.title,
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    MiniPlayerSubtitle(
                        musicTime = state.musicTime,
                        isPlaying = state.isPlaying
                    )
                }

                FilledIconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onPlayPause()
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                        .testTag("mini_player_play_pause"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play"
                    )
                }

                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onNext()
                    },
                    enabled = enabled && state.queue.size > 1,
                    modifier = Modifier
                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                        .testTag("mini_player_next")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next track"
                    )
                }
            }

            MiniPlayerProgressStrip(
                musicTime = state.musicTime,
                isPlaying = state.isPlaying
            )
        }
    }
}

@Composable
private fun MiniPlayerSubtitle(musicTime: MusicTimeSnapshot, isPlaying: Boolean) {
    val clockNanos = rememberMusicTimeTickNanos(
        isPlaying = isPlaying,
        timelineEpoch = musicTime.timelineEpoch
    )
    val coord = musicTime.estimateUiCoordinate(clockNanos)
    val posMs = musicTime.estimateUiPositionMs(clockNanos)
    val label = if (coord != null) {
        val status = if (isPlaying) "Playing" else "Paused"
        "$status · Bar ${coord.formatBarBeat()} · ${coord.bpm.toInt()} BPM"
    } else {
        "${if (isPlaying) "Playing" else "Paused"} · ${formatDurationMs(posMs)}"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun MiniPlayerProgressStrip(musicTime: MusicTimeSnapshot, isPlaying: Boolean) {
    val clockNanos = rememberMusicTimeTickNanos(
        isPlaying = isPlaying,
        timelineEpoch = musicTime.timelineEpoch
    )
    val durationMs = musicTime.durationMs.coerceAtLeast(1L)
    val fraction = (musicTime.estimateUiPositionMs(clockNanos).toFloat() / durationMs.toFloat())
        .coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(MaterialTheme.shapes.extraSmall),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        drawStopIndicator = {}
    )
}

/**
 * Full-focus Now Playing surface sharing the exact same [PlaybackSnapshot] owner.
 *
 * Adapts to Compact (vertical stack), Expanded (side-by-side two-column), and
 * Foldable Tabletop posture (artwork + musical readout above hinge, transport controls below).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChorusNowPlayingOverlay(
    state: PlaybackSnapshot,
    offlineRetainedKeys: Set<String>,
    isExpandedWidth: Boolean,
    foldPosture: ChorusFoldPosture,
    enabled: Boolean,
    onCollapse: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectQueueItem: (PlayableMediaItem) -> Unit,
    onToggleOffline: (PlayableMediaItem, Boolean) -> Unit,
    onRecoverError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentItem = state.currentItem
    val metrics = LocalChorusLayoutMetrics.current

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("now_playing_screen"),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // Top dismiss header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onCollapse,
                    modifier = Modifier
                        .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                        .testTag("now_playing_collapse")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Collapse Now Playing"
                    )
                }
                Text(
                    text = "Now Playing",
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    modifier = Modifier.semantics { heading() }
                )
                if (currentItem != null) {
                    val isRetained = currentItem.identity.cacheKey in offlineRetainedKeys
                    IconButton(
                        onClick = { onToggleOffline(currentItem, isRetained) },
                        enabled = enabled,
                        modifier = Modifier
                            .sizeIn(minWidth = metrics.minTouchTarget, minHeight = metrics.minTouchTarget)
                            .testTag("now_playing_offline_toggle")
                    ) {
                        Icon(
                            imageVector = if (isRetained) {
                                Icons.Rounded.DownloadDone
                            } else {
                                Icons.Rounded.DownloadForOffline
                            },
                            contentDescription = if (isRetained) "Remove offline copy" else "Keep offline"
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(metrics.minTouchTarget))
                }
            }

            when {
                currentItem == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No active track loaded.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                foldPosture is ChorusFoldPosture.Tabletop -> {
                    // Tabletop posture: align the upper pane height with the physical hinge's
                    // window Y coordinate so artwork/readout never crosses the hinge gap.
                    val density = LocalDensity.current
                    var contentWindowTopPx by remember { mutableFloatStateOf(0f) }
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp)
                            .onGloballyPositioned { coords ->
                                contentWindowTopPx = coords.positionInWindow().y
                            }
                            .testTag("now_playing_tabletop")
                    ) {
                        val hingeGap = foldPosture.hingeHeight.coerceAtLeast(16.dp)
                        val hingeTopPx = with(density) { foldPosture.hingeTop.toPx() }
                        val rawUpperDp = with(density) { (hingeTopPx - contentWindowTopPx).toDp() }
                        val maxUpperDp = (maxHeight - hingeGap - 120.dp).coerceAtLeast(80.dp)
                        val upperPaneHeight = rawUpperDp.coerceIn(80.dp, maxUpperDp)

                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(upperPaneHeight),
                                contentAlignment = Alignment.Center
                            ) {
                                NowPlayingHeroSummary(
                                    item = currentItem,
                                    state = state,
                                    artworkSize = 112.dp
                                )
                            }
                            Spacer(modifier = Modifier.height(hingeGap))
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(bottom = 16.dp)
                            ) {
                                item(key = "tabletop_controls") {
                                    NowPlayingControlsBlock(
                                        state = state,
                                        enabled = enabled,
                                        onPlayPause = onPlayPause,
                                        onPrevious = onPrevious,
                                        onNext = onNext,
                                        onSeek = onSeek,
                                        onSpeedChange = onSpeedChange,
                                        onRecoverError = onRecoverError
                                    )
                                }
                            }
                        }
                    }
                }

                isExpandedWidth -> {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = metrics.expandedHorizontalPadding, vertical = 12.dp)
                            .testTag("now_playing_expanded"),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            NowPlayingHeroSummary(
                                item = currentItem,
                                state = state,
                                artworkSize = 188.dp
                            )
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1.1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(bottom = 20.dp)
                        ) {
                            item(key = "expanded_controls") {
                                NowPlayingControlsBlock(
                                    state = state,
                                    enabled = enabled,
                                    onPlayPause = onPlayPause,
                                    onPrevious = onPrevious,
                                    onNext = onNext,
                                    onSeek = onSeek,
                                    onSpeedChange = onSpeedChange,
                                    onRecoverError = onRecoverError
                                )
                            }
                            if (state.queue.isNotEmpty()) {
                                item(key = "expanded_queue_header") {
                                    Text(
                                        text = "Up Next (${state.queue.size})",
                                        style = MaterialTheme.typography.titleSmallEmphasized,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                }
                                items(state.queue, key = { it.mediaId }) { queueItem ->
                                    QueueRow(
                                        item = queueItem,
                                        isCurrent = queueItem.mediaId == currentItem.mediaId,
                                        enabled = enabled,
                                        onSelect = { onSelectQueueItem(queueItem) }
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("now_playing_compact"),
                        contentPadding = PaddingValues(
                            horizontal = 20.dp,
                            vertical = 12.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        item(key = "compact_hero") {
                            NowPlayingHeroSummary(
                                item = currentItem,
                                state = state,
                                artworkSize = 168.dp
                            )
                        }
                        item(key = "compact_controls") {
                            NowPlayingControlsBlock(
                                state = state,
                                enabled = enabled,
                                onPlayPause = onPlayPause,
                                onPrevious = onPrevious,
                                onNext = onNext,
                                onSeek = onSeek,
                                onSpeedChange = onSpeedChange,
                                onRecoverError = onRecoverError
                            )
                        }
                        if (state.queue.isNotEmpty()) {
                            item(key = "compact_queue_header") {
                                Text(
                                    text = "Active Queue (${state.queue.size})",
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                    modifier = Modifier.semantics { heading() }
                                )
                            }
                            items(state.queue, key = { it.mediaId }) { queueItem ->
                                QueueRow(
                                    item = queueItem,
                                    isCurrent = queueItem.mediaId == currentItem.mediaId,
                                    enabled = enabled,
                                    onSelect = { onSelectQueueItem(queueItem) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlayingHeroSummary(
    item: PlayableMediaItem,
    state: PlaybackSnapshot,
    artworkSize: androidx.compose.ui.unit.Dp
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ChorusArtworkBadge(
            mediaId = item.mediaId,
            size = artworkSize,
            shape = MaterialTheme.shapes.extraLarge
        )
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = item.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        MusicalCoordinatePill(
            musicTime = state.musicTime,
            isPlaying = state.isPlaying
        )
    }
}

@Composable
private fun MusicalCoordinatePill(musicTime: MusicTimeSnapshot, isPlaying: Boolean) {
    val clockNanos = rememberMusicTimeTickNanos(
        isPlaying = isPlaying,
        timelineEpoch = musicTime.timelineEpoch
    )
    val coord = musicTime.estimateUiCoordinate(clockNanos)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = coord?.let {
                val section = it.sectionName?.let { s -> " · $s" }.orEmpty()
                "Bar ${it.formatBarBeat()} · ${it.beatsPerBar}/4 · ${it.bpm.toInt()} BPM$section · Epoch #${musicTime.timelineEpoch}"
            } ?: "Epoch #${musicTime.timelineEpoch}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NowPlayingControlsBlock(
    state: PlaybackSnapshot,
    enabled: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onRecoverError: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val metrics = LocalChorusLayoutMetrics.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NowPlayingTimeScrubber(
            musicTime = state.musicTime,
            isPlaying = state.isPlaying,
            enabled = enabled && state.currentItem != null,
            onSeek = { targetMs ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSeek(targetMs)
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalIconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPrevious()
                },
                enabled = enabled,
                modifier = Modifier
                    .size(52.dp)
                    .testTag("now_playing_previous")
            ) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous track")
            }

            FilledIconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onPlayPause()
                },
                enabled = enabled,
                modifier = Modifier
                    .size(68.dp)
                    .testTag("now_playing_play_pause"),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(34.dp)
                )
            }

            FilledTonalIconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onNext()
                },
                enabled = enabled,
                modifier = Modifier
                    .size(52.dp)
                    .testTag("now_playing_next")
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next track")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            listOf(0.75f, 1.0f, 1.25f).forEach { speed ->
                val selected = abs(state.musicTime.playbackSpeed - speed) < 0.05f
                if (selected) {
                    Button(
                        onClick = { onSpeedChange(speed) },
                        enabled = enabled,
                        modifier = Modifier.sizeIn(minHeight = metrics.minTouchTarget)
                    ) {
                        Text("${speed}x")
                    }
                } else {
                    FilledTonalButton(
                        onClick = { onSpeedChange(speed) },
                        enabled = enabled,
                        modifier = Modifier.sizeIn(minHeight = metrics.minTouchTarget)
                    ) {
                        Text("${speed}x")
                    }
                }
            }
        }

        if (state.lastErrorCode != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Playback error: ${state.lastErrorCode}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = onRecoverError) {
                        Text("Recover")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowPlayingTimeScrubber(
    musicTime: MusicTimeSnapshot,
    isPlaying: Boolean,
    enabled: Boolean,
    onSeek: (Long) -> Unit
) {
    val clockNanos = rememberMusicTimeTickNanos(
        isPlaying = isPlaying,
        timelineEpoch = musicTime.timelineEpoch
    )
    val durationMs = musicTime.durationMs.coerceAtLeast(1L)
    val estimatedMs = musicTime.estimateUiPositionMs(clockNanos)
    var isDragging by remember { mutableStateOf(false) }

    val sliderState = remember {
        SliderState(
            value = 0f
        )
    }

    if (!isDragging) {
        sliderState.value = (estimatedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            state = sliderState,
            onValueChange = { nextFraction ->
                isDragging = true
                sliderState.value = nextFraction
            },
            onValueChangeFinished = {
                val targetMs = (sliderState.value * durationMs).toLong()
                isDragging = false
                onSeek(targetMs)
            },
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("now_playing_scrubber")
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val displayedMs = if (isDragging) (sliderState.value * durationMs).toLong() else estimatedMs
            Text(
                text = formatDurationMs(displayedMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatDurationMs(musicTime.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun QueueRow(item: PlayableMediaItem, isCurrent: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Surface(
        onClick = onSelect,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (isCurrent) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ChorusArtworkBadge(
                mediaId = item.mediaId,
                size = 36.dp,
                shape = MaterialTheme.shapes.extraSmall
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = formatDurationMs(item.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
