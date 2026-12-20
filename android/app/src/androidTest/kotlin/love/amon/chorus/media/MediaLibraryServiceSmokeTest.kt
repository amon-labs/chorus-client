package love.amon.chorus.media

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import love.amon.chorus.musictime.EpochInvalidationReason
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.ApplicationRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/**
 * Real-device instrumentation smoke test verifying Media3 [ChorusMediaLibraryService],
 * [androidx.media3.session.MediaController] IPC, native audio playback, Music Time projection,
 * seek/track switch, and account sign-out teardown on physical Android hardware.
 */
@RunWith(AndroidJUnit4::class)
class MediaLibraryServiceSmokeTest {
    private val runtime: ApplicationRuntime
        get() = GlobalContext.get().get()

    private val playbackCoordinator: PlaybackCoordinator
        get() = GlobalContext.get().get()

    @After
    fun tearDown() {
        runBlocking {
            runtime.clearAccount()
        }
    }

    @Test
    fun mediaLibraryServicePlaysRealAudioFixtureAndRespectsAccountLifecycle() = runBlocking {
        // Signed-out gate
        runtime.clearAccount()
        assertFalse(playbackCoordinator.play())

        // Activate account and start real MediaController -> ChorusMediaLibraryService playback
        runtime.activateAccount(AccountId("device-smoke-account"))
        assertTrue(
            playbackCoordinator.loadQueue(
                items = LocalAudioFixtures.all,
                startIndex = 0,
                playWhenReady = true
            )
        )

        waitUntil(timeoutMs = 8_000L) {
            playbackCoordinator.state.value.isConnected &&
                playbackCoordinator.state.value.engineState == PlaybackEngineState.READY &&
                playbackCoordinator.state.value.isPlaying
        }

        // Let real ExoPlayer audio pipeline advance
        val beforeMs = playbackCoordinator.state.value.musicTime.estimateUiPositionMs(
            SystemClock.elapsedRealtimeNanos()
        )
        delay(600L)
        val afterMs = playbackCoordinator.state.value.musicTime.estimateUiPositionMs(
            SystemClock.elapsedRealtimeNanos()
        )
        assertTrue("Expected estimated playback position to advance ($beforeMs -> $afterMs)", afterMs > beforeMs)

        // Verify sanitized Media3 AnalyticsListener recorded real audio playback & route events
        val diagnostics = playbackCoordinator.diagnostics.events.value
        assertTrue(
            "Expected transport playing event in diagnostics",
            diagnostics.any { it.category == "transport" && it.code == "playing" }
        )

        // Seek to Bar 2 (2000ms @ 120 BPM 4/4) and verify TimelineEpoch invalidation
        val epochBeforeSeek = playbackCoordinator.musicTimeTracker.currentEpoch
        playbackCoordinator.seekTo(2_000L)
        waitUntil(timeoutMs = 5_000L) {
            playbackCoordinator.musicTimeTracker.currentEpoch > epochBeforeSeek &&
                playbackCoordinator.state.value.musicTime.lastInvalidationReason == EpochInvalidationReason.SEEK
        }
        val seekCoord = playbackCoordinator.state.value.musicTime.estimateUiCoordinate(
            SystemClock.elapsedRealtimeNanos()
        )
        assertEquals(2, seekCoord?.bar)

        // Switch to Track 2 (96 BPM 3/4)
        playbackCoordinator.selectTrack(1, autoPlay = false)
        waitUntil(timeoutMs = 5_000L) {
            playbackCoordinator.state.value.currentItem?.mediaId == LocalAudioFixtures.rehearsalWaltz96.mediaId
        }
        assertEquals(3, playbackCoordinator.state.value.musicTime.timeline?.meterSegments?.first()?.beatsPerBar)

        // Sign out immediately stops playback and clears queue
        runtime.clearAccount()
        waitUntil(timeoutMs = 5_000L) {
            !playbackCoordinator.state.value.isPlaying &&
                playbackCoordinator.state.value.queue.isEmpty() &&
                playbackCoordinator.state.value.musicTime.lastInvalidationReason ==
                EpochInvalidationReason.ACCOUNT_CHANGED
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            delay(50L)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms; state=${playbackCoordinator.state.value}", condition())
    }
}
