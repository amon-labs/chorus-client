package love.amon.chorus.ui

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.runBlocking
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory
import love.amon.chorus.media.LocalAudioFixtures
import love.amon.chorus.media.PlaybackEngineState
import love.amon.chorus.media.PlaybackSnapshot
import love.amon.chorus.musictime.MusicTimeSnapshot
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.ui.adaptive.ChorusFoldPosture
import love.amon.chorus.ui.theme.ChorusTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-xxhdpi")
class ChorusShellNavigationAndPlaybackTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val testBuildInfo = BuildInfo("0.3.0-test", 1, "test", "abcdef123456")

    private val compactAdaptiveInfo = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(widthDp = 411f, heightDp = 915f),
        windowPosture = Posture()
    )

    private val expandedAdaptiveInfo = WindowAdaptiveInfo(
        windowSizeClass = WindowSizeClass(widthDp = 960f, heightDp = 640f),
        windowPosture = Posture()
    )

    private fun samplePlayback(index: Int = 0, isPlaying: Boolean = true): PlaybackSnapshot {
        val item = LocalAudioFixtures.all[index]
        return PlaybackSnapshot(
            boundAccountId = AccountId("local-rehearsal-account"),
            boundSessionInstanceId = 1L,
            isConnected = true,
            engineState = PlaybackEngineState.READY,
            isPlaying = isPlaying,
            playWhenReady = isPlaying,
            queue = LocalAudioFixtures.all,
            currentIndex = index,
            musicTime = MusicTimeSnapshot(
                confirmedPositionMs = 2_000L,
                durationMs = item.durationMs,
                isPlaying = isPlaying,
                playbackSpeed = 1.0f,
                timeline = item.musicalTimeline,
                timelineEpoch = 1L
            )
        )
    }

    private fun createRuntime(): ApplicationRuntime {
        val context = RuntimeEnvironment.getApplication()
        return ApplicationRuntime(
            buildInfo = testBuildInfo,
            databaseFactory = object : AccountDatabaseFactory {
                override fun open(accountId: AccountId): AccountDatabase =
                    androidx.room3.Room.inMemoryDatabaseBuilder<AccountDatabase>(context)
                        .setDriver(androidx.sqlite.driver.AndroidSQLiteDriver())
                        .build()
            }
        )
    }

    @Test
    fun navigationAndDetailSelectionRemainIndependentFromActivePlayback() {
        val runtime = createRuntime()
        val session = runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        var playCalls = 0
        val playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = true))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = session,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        onPlayTrack = { playCalls++ },
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Home + persistent Mini Player visible
            composeRule.onNodeWithTag("home_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()

            // Navigate to Library and inspect the second fixture WITHOUT changing playback
            composeRule.onNodeWithTag("nav_tab_library").performClick()
            composeRule.onNodeWithTag("library_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()

            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").performClick()
            composeRule.onNodeWithTag("track_detail_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").assertIsDisplayed()
            assertEquals("Inspecting detail must not trigger playback", 0, playCalls)
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()

            // Back returns to Library
            composeRule.onNodeWithTag("top_bar_back").performClick()
            composeRule.onNodeWithTag("library_screen").assertIsDisplayed()

            // Explicit Play triggers callback
            composeRule.onNodeWithTag("track_play_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").performClick()
            assertEquals(1, playCalls)
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun miniPlayerPersistsWhenPausedAndExpandsToNowPlaying() {
        val runtime = createRuntime()
        val session = runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        var playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = true))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = session,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        onPlayPause = {
                            playbackState = playbackState.copy(
                                isPlaying = !playbackState.isPlaying,
                                playWhenReady = !playbackState.isPlaying
                            )
                        },
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Pause via Mini Player — Mini Player MUST remain visible
            composeRule.onNodeWithTag("mini_player_play_pause").performClick()
            assertFalse(playbackState.isPlaying)
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()

            // Expand to Now Playing and collapse back
            composeRule.onNodeWithTag("mini_player").performClick()
            composeRule.onNodeWithTag("now_playing_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("now_playing_compact").assertIsDisplayed()

            composeRule.onNodeWithTag("now_playing_collapse").performClick()
            composeRule.onNodeWithTag("now_playing_screen").assertDoesNotExist()
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun accountSignOutClearsDetailSelectionAndCollapsesPlayer() {
        val runtime = createRuntime()
        var activeAccount: AccountSession? by mutableStateOf(
            runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        )
        var playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = true))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = activeAccount,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Open Library -> TrackDetail
            composeRule.onNodeWithTag("nav_tab_library").performClick()
            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalPulse120.mediaId}").performClick()
            composeRule.onNodeWithTag(
                "track_detail_${LocalAudioFixtures.rehearsalPulse120.mediaId}"
            ).assertIsDisplayed()

            // Sign out: playback clears and account transition reconciles stale detail selection
            activeAccount = null
            playbackState = PlaybackSnapshot()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("mini_player").assertDoesNotExist()
            composeRule.onNodeWithTag("library_screen").assertIsDisplayed()
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun accountSignOutClearsDetailBuriedBeneathSecondaryAccountScreen() {
        val runtime = createRuntime()
        var activeAccount: AccountSession? by mutableStateOf(
            runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        )
        var playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = true))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = activeAccount,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Open Library -> TrackDetail -> Account (detail is buried beneath Account)
            composeRule.onNodeWithTag("nav_tab_library").performClick()
            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalPulse120.mediaId}").performClick()
            composeRule.onNodeWithTag(
                "track_detail_${LocalAudioFixtures.rehearsalPulse120.mediaId}"
            ).assertIsDisplayed()
            composeRule.onNodeWithTag("top_bar_account").performClick()
            composeRule.onNodeWithTag("account_screen").assertIsDisplayed()

            // Sign out while on Account, then navigate back -> should land on Library, not stale TrackDetail
            activeAccount = null
            playbackState = PlaybackSnapshot()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("top_bar_back").performClick()
            composeRule.onNodeWithTag("library_screen").assertIsDisplayed()
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun expandedLayoutShowsListDetailSideBySideAndPreservesPlaybackAcrossResize() {
        val runtime = createRuntime()
        val session = runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        var adaptiveInfo by mutableStateOf(compactAdaptiveInfo)
        val playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = true))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = session,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        windowAdaptiveInfoOverride = adaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Start in compact, open Library -> TrackDetail
            composeRule.onNodeWithTag("nav_tab_library").performClick()
            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").performClick()
            composeRule.onNodeWithTag("track_detail_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").assertIsDisplayed()

            // Resize/unfold to expanded width -> both list and detail stay visible side-by-side + Mini Player intact
            adaptiveInfo = expandedAdaptiveInfo
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("library_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("track_detail_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").assertIsDisplayed()
            composeRule.onNodeWithTag("mini_player").assertIsDisplayed()
            assertTrue(playbackState.isPlaying)
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun tabletopPostureRendersSplitNowPlayingAvoidingHinge() {
        val runtime = createRuntime()
        val session = runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        val playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = false))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = session,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Tabletop(hingeTop = 400.dp, hingeHeight = 24.dp),
                        initialNowPlayingExpanded = true
                    )
                }
            }

            composeRule.onNodeWithTag("now_playing_tabletop").assertIsDisplayed()
            composeRule.onNodeWithTag("now_playing_play_pause").assertIsDisplayed()
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }

    @Test
    fun searchFiltersLocalFixturesAndSecondaryRoutesOpenCleanly() {
        val runtime = createRuntime()
        val session = runBlocking { runtime.activateAccount(AccountId("local-rehearsal-account")) }
        val playbackState by mutableStateOf(samplePlayback(index = 0, isPlaying = false))

        try {
            composeRule.setContent {
                ChorusTheme(reducedMotionOverride = true) {
                    ChorusShellContent(
                        activeAccount = session,
                        buildInfo = testBuildInfo,
                        fixtures = LocalAudioFixtures.all,
                        playbackState = playbackState,
                        offlineRetainedKeys = emptySet(),
                        isolatedFailureCount = 0,
                        diagnosticEvents = emptyList(),
                        useDynamicColor = false,
                        windowAdaptiveInfoOverride = compactAdaptiveInfo,
                        foldPostureOverride = ChorusFoldPosture.Flat
                    )
                }
            }

            // Search tab filters locally
            composeRule.onNodeWithTag("nav_tab_search").performClick()
            composeRule.onNodeWithTag("search_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("search_query_field").performTextInput("Waltz")
            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalWaltz96.mediaId}").assertIsDisplayed()
            composeRule.onNodeWithTag("track_card_${LocalAudioFixtures.rehearsalPulse120.mediaId}").assertDoesNotExist()

            // Secondary entries: Account & Music Sources
            composeRule.onNodeWithTag("top_bar_account").performClick()
            composeRule.onNodeWithTag("account_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("top_bar_sources").performClick()
            composeRule.onNodeWithTag("music_sources_screen").assertIsDisplayed()
            composeRule.onNodeWithText("Local Legal Fixtures").assertIsDisplayed()
        } finally {
            runBlocking { runtime.shutdown() }
        }
    }
}
