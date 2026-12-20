package love.amon.chorus.ui.destinations

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import love.amon.chorus.media.LocalAudioFixtures
import love.amon.chorus.media.PlayableMediaItem
import love.amon.chorus.media.PlaybackDiagnosticEvent
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.ui.theme.LocalChorusLayoutMetrics

val PRIMARY_LOCAL_ACCOUNT = AccountId("local-rehearsal-account")
val SECONDARY_LOCAL_ACCOUNT = AccountId("local-bandmate-account")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AccountScreen(
    activeAccount: AccountSession?,
    buildInfo: BuildInfo,
    useDynamicColor: Boolean,
    isolatedFailureCount: Int,
    diagnosticEvents: List<PlaybackDiagnosticEvent>,
    bottomContentPadding: Dp,
    onActivateAccount: (AccountId) -> Unit,
    onSignOut: () -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val metrics = LocalChorusLayoutMetrics.current
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("account_screen"),
        contentPadding = PaddingValues(
            start = metrics.contentHorizontalPadding,
            end = metrics.contentHorizontalPadding,
            top = 12.dp,
            bottom = bottomContentPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing)
    ) {
        item(key = "account_session_card") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Account Session",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = activeAccount?.let {
                            "Active: ${it.accountId.rawValue} (session #${it.sessionInstanceId})"
                        } ?: "Signed out — playback and account-scoped resources are stopped.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onActivateAccount(PRIMARY_LOCAL_ACCOUNT) },
                            modifier = Modifier.testTag("account_activate_primary")
                        ) {
                            Text("Rehearsal Account")
                        }
                        FilledTonalButton(
                            onClick = { onActivateAccount(SECONDARY_LOCAL_ACCOUNT) },
                            modifier = Modifier.testTag("account_activate_secondary")
                        ) {
                            Text("Switch Account")
                        }
                    }
                    if (activeAccount != null) {
                        OutlinedButton(
                            onClick = onSignOut,
                            modifier = Modifier.testTag("account_sign_out")
                        ) {
                            Text("Sign Out & Stop Playback")
                        }
                    }
                }
            }
        }

        item(key = "appearance_card") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Dynamic System Color",
                            style = MaterialTheme.typography.titleSmallEmphasized
                        )
                        Text(
                            text = if (supportsDynamicColor) {
                                "Optional Android 12+ wallpaper palette. Chorus brand theme is default (provisional tokens)."
                            } else {
                                "Requires Android 12 or later; using provisional Chorus brand theme."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useDynamicColor && supportsDynamicColor,
                        onCheckedChange = onSetDynamicColor,
                        enabled = supportsDynamicColor,
                        modifier = Modifier.testTag("dynamic_color_switch")
                    )
                }
            }
        }

        item(key = "build_diagnostics_card") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Build & Sanitized Diagnostics",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text =
                            "Version ${buildInfo.versionName} (${buildInfo.versionCode}) · ${buildInfo.milestone}\n" +
                                "Commit ${buildInfo.gitSha.take(12)} · Isolated failures: $isolatedFailureCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = buildString {
                            appendLine("Media3 events (${diagnosticEvents.size}):")
                            diagnosticEvents.takeLast(4).reversed().forEach { event ->
                                appendLine("• [${event.category}] ${event.code} (${event.detail})")
                            }
                            if (diagnosticEvents.isEmpty()) {
                                append("No playback events recorded yet.")
                            }
                        }.trimEnd(),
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
fun MusicSourcesScreen(
    fixtures: List<PlayableMediaItem>,
    offlineRetainedKeys: Set<String>,
    bottomContentPadding: Dp,
    modifier: Modifier = Modifier
) {
    val metrics = LocalChorusLayoutMetrics.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("music_sources_screen"),
        contentPadding = PaddingValues(
            start = metrics.contentHorizontalPadding,
            end = metrics.contentHorizontalPadding,
            top = 12.dp,
            bottom = bottomContentPadding + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing)
    ) {
        item(key = "local_fixture_source") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Local Legal Fixtures",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = "Source ID: ${LocalAudioFixtures.FIXTURE_SOURCE_ID}\n" +
                            "Available renditions: ${fixtures.size} · Offline retained: ${offlineRetainedKeys.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "remote_relay_boundary") {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Remote Relay Sources",
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = "Remote music sources are not connected yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
