package love.amon.chorus.ui.destinations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(
    fixtures: List<PlayableMediaItem>,
    playbackState: PlaybackSnapshot,
    offlineRetainedKeys: Set<String>,
    canPlay: Boolean,
    bottomContentPadding: Dp,
    onInspectTrack: (PlayableMediaItem) -> Unit,
    onPlayTrack: (PlayableMediaItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val metrics = LocalChorusLayoutMetrics.current
    val haptics = LocalHapticFeedback.current
    var query by rememberSaveable { mutableStateOf("") }

    val trimmedQuery = query.trim()
    val results = if (trimmedQuery.isEmpty()) {
        fixtures
    } else {
        fixtures.filter { item ->
            item.title.contains(trimmedQuery, ignoreCase = true) ||
                item.subtitle.contains(trimmedQuery, ignoreCase = true) ||
                item.musicalTimeline?.sectionMarkers?.any {
                    it.name.contains(trimmedQuery, ignoreCase = true)
                } == true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("search_screen")
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = metrics.contentHorizontalPadding, vertical = 10.dp)
                .testTag("search_query_field"),
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            placeholder = { Text("Search local fixtures, BPM, or sections") },
            leadingIcon = {
                Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear search query"
                        )
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = metrics.contentHorizontalPadding,
                end = metrics.contentHorizontalPadding,
                top = 4.dp,
                bottom = bottomContentPadding + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(metrics.itemSpacing)
        ) {
            item(key = "search_scope_note") {
                Text(
                    text = if (trimmedQuery.isEmpty()) {
                        "Local fixture catalog (${results.size}) · Remote Relay catalog search is not yet connected."
                    } else {
                        "${results.size} local match(es) for \"$trimmedQuery\""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() }
                )
            }

            if (results.isEmpty()) {
                item(key = "search_empty") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "No matching local fixtures",
                                style = MaterialTheme.typography.titleMediumEmphasized
                            )
                            Text(
                                text = "Try searching for \"Pulse\", \"Waltz\", \"120\", \"Chorus\", or \"Bridge\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(results, key = { it.mediaId }) { item ->
                    val isCurrent = playbackState.currentItem?.mediaId == item.mediaId
                    TrackSummaryCard(
                        item = item,
                        isCurrentPlayback = isCurrent,
                        isPlaying = isCurrent && playbackState.isPlaying,
                        isOfflineRetained = item.identity.cacheKey in offlineRetainedKeys,
                        canPlay = canPlay,
                        onInspect = { onInspectTrack(item) },
                        onPlay = {
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                            onPlayTrack(item)
                        }
                    )
                }
            }
        }
    }
}
