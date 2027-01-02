package love.amon.chorus.media

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory
import love.amon.chorus.musictime.EpochInvalidationReason
import love.amon.chorus.network.HttpClientFactory
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.runtime.RuntimeLogger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class PlaybackCoordinatorTest {
    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var runtime: ApplicationRuntime
    private lateinit var mediaCache: DeviceMediaCache
    private lateinit var mediaCatalog: PlayableMediaCatalog
    private lateinit var diagnostics: PlaybackDiagnosticsListener
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var coordinator: PlaybackCoordinator
    private val loggedMessages = mutableListOf<String>()
    private val revokedByAccount = mutableMapOf<String, Set<String>>()

    private val brokenIdentity = ExactRenditionIdentity(
        source = RenditionSource.LocalFixture("local.test"),
        assetId = "missing",
        assetVersion = "1",
        renditionProfile = "pcm",
        renditionVersion = "1"
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = File(context.cacheDir, "playback-test-${System.nanoTime()}").apply { mkdirs() }
        loggedMessages.clear()
        revokedByAccount.clear()
        val logger = RuntimeLogger { _, tag, msg -> loggedMessages.add("$tag:$msg") }

        runtime = ApplicationRuntime(
            buildInfo = BuildInfo("0.2.0-test", 1, "test", "test"),
            databaseFactory = object : AccountDatabaseFactory {
                override fun open(accountId: AccountId): AccountDatabase =
                    androidx.room3.Room.inMemoryDatabaseBuilder<AccountDatabase>(context)
                        .setDriver(androidx.sqlite.driver.AndroidSQLiteDriver())
                        .build()
            },
            logger = logger
        )

        mediaCatalog = PlayableMediaCatalog()
        mediaCache = DeviceMediaCache(
            context = context,
            storageRoot = File(tempDir, "media_cache"),
            httpClientFactory = HttpClientFactory(),
            runtime = runtime,
            authorization = LocalFixtureAuthorizationPolicy(
                allowedCacheKeys = LocalAudioFixtures.all.map {
                    it.identity.cacheKey
                }.toSet() + brokenIdentity.cacheKey,
                revokedKeysByAccount = { revokedByAccount }
            ),
            mainDispatcher = Dispatchers.Main.immediate
        )
        diagnostics = PlaybackDiagnosticsListener(logger = logger)
        exoPlayer = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.playbackDataSourceFactory))
            .build()
        exoPlayer.setPreloadConfiguration(
            ExoPlayer.PreloadConfiguration(ChorusMediaLibraryService.ADJACENT_PRELOAD_DURATION_US)
        )
        exoPlayer.addAnalyticsListener(diagnostics)

        coordinator = PlaybackCoordinator(
            context = context,
            runtime = runtime,
            mediaCache = mediaCache,
            diagnostics = diagnostics,
            mediaCatalog = mediaCatalog,
            connectionFactory = object : PlaybackConnectionFactory {
                override suspend fun connect(): ConnectedPlayer = ConnectedPlayer(
                    player = exoPlayer,
                    release = { exoPlayer.release() }
                )
            },
            mainDispatcher = Dispatchers.Main.immediate,
            logger = logger
        )
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        coordinator.close()
        exoPlayer.release()
        runBlocking {
            runtime.shutdown()
        }
        mediaCache.close()
        tempDir.deleteRecursively()
    }

    private fun awaitPlaybackState(player: Player, expectedState: Int, timeoutMs: Long = 30_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val mainLooper = shadowOf(Looper.getMainLooper())
        while (System.currentTimeMillis() < deadline) {
            mainLooper.idle()
            if (player.playbackState == expectedState) return
            val error = player.playerError
            if (error != null) {
                throw IllegalStateException(
                    "Playback failed with error (${error.errorCodeName}): ${error.message}",
                    error
                )
            }
            mainLooper.idleFor(java.time.Duration.ofMillis(20))
            Thread.sleep(5L)
        }
        if (player.playbackState == expectedState) return
        throw java.util.concurrent.TimeoutException(
            "Playback state did not become $expectedState within ${timeoutMs}ms (current state: ${player.playbackState}, error: ${player.playerError})"
        )
    }

    @Test
    fun playbackLifecycleSeekTrackSwitchUiRecreationAndAccountExitBoundaries() = runBlocking {
        // 1. Signed-out gate: cannot load or play without active AccountSession
        assertFalse(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = true))
        assertFalse(coordinator.play())
        assertEquals(0, exoPlayer.mediaItemCount)

        // 2. Activate account and load real legal local WAV fixtures
        val sessionA = runtime.activateAccount(AccountId("musician-a"))
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = true))
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(sessionA.sessionInstanceId, coordinator.state.value.boundSessionInstanceId)
        assertEquals(PlaybackEngineState.READY, coordinator.state.value.engineState)
        assertTrue(coordinator.state.value.playWhenReady)
        assertEquals(LocalAudioFixtures.rehearsalPulse120.mediaId, coordinator.state.value.currentItem?.mediaId)
        assertEquals(
            ChorusMediaLibraryService.ADJACENT_PRELOAD_DURATION_US,
            exoPlayer.preloadConfiguration.targetPreloadDurationUs
        )

        // 3. UI collector cancellation (simulating Activity destroy/recreation) does NOT stop playback
        val uiCollectorJob = launch(Dispatchers.Main.immediate) {
            coordinator.state.collect { /* observe */ }
        }
        uiCollectorJob.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(exoPlayer.playWhenReady)
        assertEquals(2, exoPlayer.mediaItemCount)

        // 4. Pause, seek, and verify TimelineEpoch invalidation of old EpochBoundTask
        coordinator.pause()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(coordinator.state.value.playWhenReady)

        var oldEpochInvalidated = false
        val epochBeforeSeek = coordinator.musicTimeTracker.currentEpoch
        val boundTask = coordinator.musicTimeTracker.bindToCurrentEpoch { oldEpochInvalidated = true }

        coordinator.seekTo(2_000L)
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(oldEpochInvalidated)
        assertFalse(boundTask.isCurrent())
        assertTrue(coordinator.musicTimeTracker.currentEpoch > epochBeforeSeek)
        assertEquals(EpochInvalidationReason.SEEK, coordinator.state.value.musicTime.lastInvalidationReason)
        assertEquals(2_000L, coordinator.state.value.musicTime.confirmedPositionMs)
        assertEquals(2, coordinator.state.value.musicTime.estimateUiCoordinate(0L)?.bar)

        // 5. Switch track in queue -> updates timeline to 96 BPM 3/4 and advances epoch
        val epochBeforeSwitch = coordinator.musicTimeTracker.currentEpoch
        coordinator.selectTrack(1, autoPlay = false)
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(LocalAudioFixtures.rehearsalWaltz96.mediaId, coordinator.state.value.currentItem?.mediaId)
        assertTrue(coordinator.musicTimeTracker.currentEpoch > epochBeforeSwitch)
        assertEquals(3, coordinator.state.value.musicTime.timeline?.meterSegments?.first()?.beatsPerBar)

        // 6. Account sign-out immediately stops & clears player and invalidates epoch
        val taskBeforeSignOut = coordinator.musicTimeTracker.bindToCurrentEpoch()
        runtime.clearAccount()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(coordinator.state.value.boundAccountId)
        assertEquals(0, exoPlayer.mediaItemCount)
        assertEquals(PlaybackEngineState.IDLE, coordinator.state.value.engineState)
        assertFalse(taskBeforeSignOut.isCurrent())
        assertEquals(EpochInvalidationReason.ACCOUNT_CHANGED, coordinator.state.value.musicTime.lastInvalidationReason)
    }

    @Test
    fun externalControllerQueueReplacementReconcilesFromPlayerAuthority() = runBlocking {
        val session = runtime.activateAccount(AccountId("external-ctrl-user"))
        shadowOf(Looper.getMainLooper()).idle()

        // Coordinator initially loads [pulse, waltz]
        assertTrue(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = false))
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, coordinator.state.value.queue.size)
        assertEquals(LocalAudioFixtures.rehearsalPulse120.mediaId, coordinator.state.value.currentItem?.mediaId)

        // External MediaController replaces the queue directly on Player with ONLY [waltz]
        val waltzOnly = requireNotNull(
            mediaCache.buildAuthorizedMediaItem(session, LocalAudioFixtures.rehearsalWaltz96)
        )
        exoPlayer.setMediaItems(listOf(waltzOnly), 0, 0L)
        exoPlayer.prepare()
        shadowOf(Looper.getMainLooper()).idle()
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, coordinator.state.value.queue.size)
        assertEquals(0, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalWaltz96.mediaId, coordinator.state.value.currentItem?.mediaId)
        assertEquals(3, coordinator.state.value.musicTime.timeline?.meterSegments?.first()?.beatsPerBar)
        assertEquals(96.0, coordinator.state.value.musicTime.timeline?.tempoSegments?.first()?.bpm ?: 0.0, 0.001)

        // Selecting waltz by mediaId hits index 0 in the existing waltz-only queue without replacing it
        assertTrue(
            coordinator.selectOrLoadByMediaId(
                mediaId = LocalAudioFixtures.rehearsalWaltz96.mediaId,
                fallbackItems = LocalAudioFixtures.all,
                autoPlay = true
            )
        )
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, coordinator.state.value.queue.size)
        assertEquals(0, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalWaltz96.mediaId, coordinator.state.value.currentItem?.mediaId)
        assertTrue(coordinator.state.value.playWhenReady)

        // Selecting pulse (absent from waltz-only queue) reloads fallback fixture queue at pulse
        assertTrue(
            coordinator.selectOrLoadByMediaId(
                mediaId = LocalAudioFixtures.rehearsalPulse120.mediaId,
                fallbackItems = LocalAudioFixtures.all,
                autoPlay = true
            )
        )
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, coordinator.state.value.queue.size)
        assertEquals(0, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalPulse120.mediaId, coordinator.state.value.currentItem?.mediaId)

        // External controller reorders queue to [waltz, pulse]; selecting by mediaId resolves swapped indices
        val pulseOnly = requireNotNull(
            mediaCache.buildAuthorizedMediaItem(session, LocalAudioFixtures.rehearsalPulse120)
        )
        exoPlayer.setMediaItems(listOf(waltzOnly, pulseOnly), 0, 0L)
        exoPlayer.prepare()
        shadowOf(Looper.getMainLooper()).idle()
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            coordinator.selectOrLoadByMediaId(
                mediaId = LocalAudioFixtures.rehearsalPulse120.mediaId,
                fallbackItems = LocalAudioFixtures.all,
                autoPlay = false
            )
        )
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, coordinator.state.value.queue.size)
        assertEquals(1, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalPulse120.mediaId, coordinator.state.value.currentItem?.mediaId)
        assertEquals(4, coordinator.state.value.musicTime.timeline?.meterSegments?.first()?.beatsPerBar)
    }

    @Test
    fun libraryServiceRejectsUnverifiedPassThroughAndUnauthorizedMediaItems() = runBlocking {
        // Signed out -> always empty
        val signedOutResolved = ChorusMediaLibraryService.resolveAuthorizedMediaItems(
            requestedIds = listOf(LocalAudioFixtures.rehearsalPulse120.mediaId),
            activeAccount = null,
            catalog = mediaCatalog,
            mediaCache = mediaCache
        )
        assertTrue(signedOutResolved.isEmpty())

        val session = runtime.activateAccount(AccountId("service-auth-user"))
        shadowOf(Looper.getMainLooper()).idle()

        // Unknown / injected IDs are rejected (no localConfiguration pass-through)
        val injectedResolved = ChorusMediaLibraryService.resolveAuthorizedMediaItems(
            requestedIds = listOf("injected-arbitrary-uri-item"),
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache
        )
        assertTrue(injectedResolved.isEmpty())

        // Known authorized fixture resolves with exact rendition cache key
        val validResolved = ChorusMediaLibraryService.resolveAuthorizedMediaItems(
            requestedIds = listOf(LocalAudioFixtures.rehearsalPulse120.mediaId),
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache
        )
        assertEquals(1, validResolved.size)
        assertEquals(
            LocalAudioFixtures.rehearsalPulse120.identity.cacheKey,
            validResolved.first().localConfiguration?.customCacheKey
        )

        // Revoked fixture is rejected even for an active account
        revokedByAccount["service-auth-user"] = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey)
        val revokedResolved = ChorusMediaLibraryService.resolveAuthorizedMediaItems(
            requestedIds = listOf(LocalAudioFixtures.rehearsalPulse120.mediaId),
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache
        )
        assertTrue(revokedResolved.isEmpty())
    }

    @Test
    fun loadQueueAndSelectByMediaIdPreserveSelectedItemAcrossAuthorizationFiltering() = runBlocking {
        runtime.activateAccount(AccountId("filtered-selection-user"))
        shadowOf(Looper.getMainLooper()).idle()

        // Revoke pulse (index 0); waltz (index 1) remains authorized.
        revokedByAccount["filtered-selection-user"] = setOf(LocalAudioFixtures.rehearsalPulse120.identity.cacheKey)

        // Requesting revoked index 0 must fail rather than silently starting waltz.
        assertFalse(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = true))
        assertEquals(0, exoPlayer.mediaItemCount)

        // Media-ID selection fallback for revoked pulse must likewise fail cleanly.
        assertFalse(
            coordinator.selectOrLoadByMediaId(
                mediaId = LocalAudioFixtures.rehearsalPulse120.mediaId,
                fallbackItems = LocalAudioFixtures.all,
                autoPlay = true
            )
        )
        assertEquals(0, exoPlayer.mediaItemCount)

        // Requesting authorized waltz (original index 1) maps cleanly to filtered index 0.
        assertTrue(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 1, playWhenReady = false))
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, coordinator.state.value.queue.size)
        assertEquals(0, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalWaltz96.mediaId, coordinator.state.value.currentItem?.mediaId)

        // Media-ID fallback for authorized waltz also works from an empty queue.
        exoPlayer.clearMediaItems()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            coordinator.selectOrLoadByMediaId(
                mediaId = LocalAudioFixtures.rehearsalWaltz96.mediaId,
                fallbackItems = LocalAudioFixtures.all,
                autoPlay = false
            )
        )
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, coordinator.state.value.queue.size)
        assertEquals(0, coordinator.state.value.currentIndex)
        assertEquals(LocalAudioFixtures.rehearsalWaltz96.mediaId, coordinator.state.value.currentItem?.mediaId)
    }

    @Test
    fun libraryChildrenRespectRequestedPaginationBounds() = runBlocking {
        val session = runtime.activateAccount(AccountId("pagination-user"))
        shadowOf(Looper.getMainLooper()).idle()
        val ids = LocalAudioFixtures.all.map { it.mediaId }

        val page0Size1 = ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
            requestedIds = ids,
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache,
            page = 0,
            pageSize = 1
        )
        assertEquals(listOf(LocalAudioFixtures.rehearsalPulse120.mediaId), page0Size1.map { it.mediaId })

        val page1Size1 = ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
            requestedIds = ids,
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache,
            page = 1,
            pageSize = 1
        )
        assertEquals(listOf(LocalAudioFixtures.rehearsalWaltz96.mediaId), page1Size1.map { it.mediaId })

        val outOfRange = ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
            requestedIds = ids,
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache,
            page = 2,
            pageSize = 1
        )
        assertTrue(outOfRange.isEmpty())

        val fullPage = ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
            requestedIds = ids,
            activeAccount = session,
            catalog = mediaCatalog,
            mediaCache = mediaCache,
            page = 0,
            pageSize = Int.MAX_VALUE
        )
        assertEquals(ids, fullPage.map { it.mediaId })

        assertTrue(
            ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
                requestedIds = ids,
                activeAccount = session,
                catalog = mediaCatalog,
                mediaCache = mediaCache,
                page = 1,
                pageSize = Int.MAX_VALUE
            ).isEmpty()
        )
        assertTrue(
            ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
                requestedIds = ids,
                activeAccount = session,
                catalog = mediaCatalog,
                mediaCache = mediaCache,
                page = -1,
                pageSize = 1
            ).isEmpty()
        )
        assertTrue(
            ChorusMediaLibraryService.resolveAuthorizedLibraryChildren(
                requestedIds = ids,
                activeAccount = session,
                catalog = mediaCatalog,
                mediaCache = mediaCache,
                page = 0,
                pageSize = 0
            ).isEmpty()
        )
    }

    @Test
    fun playbackErrorRecordsSanitizedDiagnosticsAndRecoversCleanly() = runBlocking {
        runtime.activateAccount(AccountId("error-recovery-user"))
        shadowOf(Looper.getMainLooper()).idle()

        val secretToken = "SUPER_SECRET_SIGNED_TOKEN_XYZ"
        val brokenItem = PlayableMediaItem(
            mediaId = "broken-fixture",
            title = "Broken Track",
            subtitle = "Missing Asset",
            uri = "asset:///fixtures/does_not_exist.wav?token=$secretToken",
            identity = brokenIdentity,
            durationMs = 1_000L
        )

        assertTrue(coordinator.loadQueue(listOf(brokenItem), startIndex = 0, playWhenReady = true))
        TestPlayerRunHelper.runUntilError(exoPlayer)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(coordinator.state.value.lastErrorCode)
        assertEquals(EpochInvalidationReason.PLAYER_ERROR, coordinator.state.value.musicTime.lastInvalidationReason)
        assertTrue(diagnostics.events.value.any { it.category == "error" })

        // Verify zero sensitive URI/token leakage in diagnostics or logs
        diagnostics.events.value.forEach { event ->
            assertFalse("Secret leaked in diagnostic detail", event.detail.contains(secretToken))
            assertFalse("Secret leaked in diagnostic code", event.code.contains(secretToken))
        }
        loggedMessages.forEach { line ->
            assertFalse("Secret leaked in RuntimeLogger", line.contains(secretToken))
        }

        // Recover by loading valid fixture
        assertTrue(coordinator.loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = false))
        awaitPlaybackState(exoPlayer, Player.STATE_READY)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(coordinator.state.value.lastErrorCode)
        assertEquals(PlaybackEngineState.READY, coordinator.state.value.engineState)
    }
}
