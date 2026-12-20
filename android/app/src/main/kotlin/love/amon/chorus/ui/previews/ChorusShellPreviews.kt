package love.amon.chorus.ui.previews

import android.content.res.Configuration
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import love.amon.chorus.media.LocalAudioFixtures
import love.amon.chorus.media.PlaybackEngineState
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.musictime.MusicTimeSnapshot
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.ui.ChorusShellContent
import love.amon.chorus.ui.adaptive.ChorusFoldPosture
import love.amon.chorus.ui.theme.ChorusTheme

private val previewBuildInfo = BuildInfo(
    versionName = "0.3.0-dev",
    versionCode = 1,
    milestone = "Preview",
    gitSha = "preview000000"
)

private val previewPlaybackPlaying = PlaybackSnapshot(
    boundAccountId = AccountId("local-rehearsal-account"),
    boundSessionInstanceId = 1L,
    isConnected = true,
    engineState = PlaybackEngineState.READY,
    isPlaying = false,
    playWhenReady = false,
    queue = LocalAudioFixtures.all,
    currentIndex = 0,
    musicTime = MusicTimeSnapshot(
        confirmedPositionMs = 4_000L,
        durationMs = LocalAudioFixtures.rehearsalPulse120.durationMs,
        isPlaying = false,
        playbackSpeed = 1.0f,
        timeline = LocalAudioFixtures.rehearsalPulse120.musicalTimeline,
        timelineEpoch = 2L
    )
)

private val compactAdaptiveInfo = WindowAdaptiveInfo(
    windowSizeClass = WindowSizeClass(widthDp = 411f, heightDp = 915f),
    windowPosture = Posture()
)

private val expandedAdaptiveInfo = WindowAdaptiveInfo(
    windowSizeClass = WindowSizeClass(widthDp = 960f, heightDp = 640f),
    windowPosture = Posture()
)

@Preview(
    name = "Compact Light — Home + Mini Player",
    widthDp = 411,
    heightDp = 915,
    showBackground = true
)
@Composable
fun ChorusCompactHomeLightPreview() {
    ChorusTheme(darkTheme = false, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            initialSectionId = "home",
            windowAdaptiveInfoOverride = compactAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Flat,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}

@Preview(
    name = "Compact Dark — Library + Mini Player",
    widthDp = 411,
    heightDp = 915,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true
)
@Composable
fun ChorusCompactLibraryDarkPreview() {
    ChorusTheme(darkTheme = true, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            initialSectionId = "library",
            windowAdaptiveInfoOverride = compactAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Flat,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}

@Preview(
    name = "Expanded — Adaptive Rail + List-Detail + Mini Player",
    widthDp = 960,
    heightDp = 640,
    showBackground = true
)
@Composable
fun ChorusExpandedLibraryPreview() {
    ChorusTheme(darkTheme = false, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            initialSectionId = "library",
            windowAdaptiveInfoOverride = expandedAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Flat,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}

@Preview(
    name = "Compact — Large Font Scale (1.5x)",
    widthDp = 411,
    heightDp = 915,
    fontScale = 1.5f,
    showBackground = true
)
@Composable
fun ChorusLargeFontScalePreview() {
    ChorusTheme(darkTheme = false, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            initialSectionId = "home",
            windowAdaptiveInfoOverride = compactAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Flat,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}

@Preview(
    name = "Now Playing — Compact",
    widthDp = 411,
    heightDp = 915,
    showBackground = true
)
@Composable
fun ChorusNowPlayingCompactPreview() {
    ChorusTheme(darkTheme = false, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            windowAdaptiveInfoOverride = compactAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Flat,
            initialNowPlayingExpanded = true,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}

@Preview(
    name = "Now Playing — Foldable Tabletop Posture",
    widthDp = 673,
    heightDp = 841,
    showBackground = true
)
@Composable
fun ChorusNowPlayingTabletopPreview() {
    ChorusTheme(darkTheme = false, reducedMotionOverride = true) {
        ChorusShellContent(
            activeAccount = null,
            buildInfo = previewBuildInfo,
            fixtures = LocalAudioFixtures.all,
            playbackState = previewPlaybackPlaying,
            offlineRetainedKeys = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey),
            isolatedFailureCount = 0,
            diagnosticEvents = emptyList(),
            useDynamicColor = false,
            windowAdaptiveInfoOverride = compactAdaptiveInfo,
            foldPostureOverride = ChorusFoldPosture.Tabletop(hingeTop = 410.dp, hingeHeight = 24.dp),
            initialNowPlayingExpanded = true,
            previewAccountLabelOverride = "local-rehearsal-account"
        )
    }
}
