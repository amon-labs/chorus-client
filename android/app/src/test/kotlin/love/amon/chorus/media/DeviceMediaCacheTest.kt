package love.amon.chorus.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.Download
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory
import love.amon.chorus.identity.RelaySourceId
import love.amon.chorus.network.HttpClientFactory
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import love.amon.chorus.runtime.RuntimeLogger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class DeviceMediaCacheTest {
    private lateinit var tempDir: File
    private lateinit var context: Context
    private lateinit var httpServer: HttpServer
    private lateinit var mediaCache: DeviceMediaCache
    private lateinit var runtime: ApplicationRuntime
    private val httpHitCount = AtomicInteger(0)
    private val payloadBytes = ByteArray(16_384) { index -> ((index * 31) and 0xFF).toByte() }
    private val revokedByAccount = mutableMapOf<String, Set<String>>()
    private val slowEndpointStarted = CountDownLatch(1)
    private val releaseSlowEndpoint = CountDownLatch(1)

    private val sharedIdentity = ExactRenditionIdentity(
        source = RenditionSource.Relay(RelaySourceId(7001)),
        assetId = "shared-track",
        assetVersion = "1",
        renditionProfile = "pcm16",
        renditionVersion = "1"
    )
    private val offlineIdentity = ExactRenditionIdentity(
        source = RenditionSource.Relay(RelaySourceId(7001)),
        assetId = "offline-track",
        assetVersion = "1",
        renditionProfile = "pcm16",
        renditionVersion = "1"
    )
    private val slowPendingIdentity = ExactRenditionIdentity(
        source = RenditionSource.Relay(RelaySourceId(7001)),
        assetId = "slow-pending-track",
        assetVersion = "1",
        renditionProfile = "pcm16",
        renditionVersion = "1"
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = File(context.cacheDir, "media-cache-test-${System.nanoTime()}").apply { mkdirs() }
        httpHitCount.set(0)
        httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/rendition") { exchange ->
                httpHitCount.incrementAndGet()
                exchange.responseHeaders.add("Content-Type", "audio/wav")
                exchange.sendResponseHeaders(200, payloadBytes.size.toLong())
                exchange.responseBody.use { it.write(payloadBytes) }
            }
            createContext("/slow-rendition") { exchange ->
                slowEndpointStarted.countDown()
                releaseSlowEndpoint.await(5, TimeUnit.SECONDS)
                exchange.responseHeaders.add("Content-Type", "audio/wav")
                exchange.sendResponseHeaders(200, payloadBytes.size.toLong())
                exchange.responseBody.use { it.write(payloadBytes) }
            }
            start()
        }

        runtime = ApplicationRuntime(
            buildInfo = BuildInfo("0.2.0-test", 1, "test", "test"),
            databaseFactory = object : AccountDatabaseFactory {
                override fun open(accountId: AccountId): AccountDatabase =
                    androidx.room3.Room.inMemoryDatabaseBuilder<AccountDatabase>(context)
                        .setDriver(androidx.sqlite.driver.AndroidSQLiteDriver())
                        .build()
            },
            logger = RuntimeLogger { _, _, _ -> }
        )

        val allowedKeys = LocalAudioFixtures.all.map { it.identity.cacheKey }.toSet() + setOf(
            sharedIdentity.cacheKey,
            offlineIdentity.cacheKey,
            slowPendingIdentity.cacheKey
        )
        mediaCache = DeviceMediaCache(
            context = context,
            storageRoot = File(tempDir, "media_cache"),
            httpClientFactory = HttpClientFactory(),
            runtime = runtime,
            authorization = LocalFixtureAuthorizationPolicy(
                allowedCacheKeys = allowedKeys,
                revokedKeysByAccount = { revokedByAccount }
            ),
            temporaryCacheMaxBytes = 2L * 1024L * 1024L,
            mainDispatcher = Dispatchers.Main.immediate
        )
    }

    @After
    fun tearDown() {
        releaseSlowEndpoint.countDown()
        runBlocking {
            runtime.shutdown()
        }
        mediaCache.close()
        httpServer.stop(0)
        tempDir.deleteRecursively()
    }

    @Test
    fun exactRenditionIdentityExcludesUrlAuthAndExpiry() {
        val base = ExactRenditionIdentity(
            source = RenditionSource.Relay(RelaySourceId(7001)),
            assetId = "asset-101",
            assetVersion = "2",
            renditionProfile = "aac-128",
            renditionVersion = "1"
        )
        val identical = base.copy()
        val differentVersion = base.copy(renditionVersion = "2")
        val differentSource = base.copy(source = RenditionSource.Relay(RelaySourceId(7002)))

        assertEquals(base.cacheKey, identical.cacheKey)
        assertNotEquals(base.cacheKey, differentVersion.cacheKey)
        assertNotEquals(base.cacheKey, differentSource.cacheKey)
        assertTrue(base.cacheKey.startsWith("rendition_v2_"))
        assertEquals("7001:asset-101:2:aac-128:v1", base.wireCacheIdentity)
    }

    @Test
    fun defaultLocalFixturePolicyDeniesUnknownOrRemoteRenditionsByDefault() = runBlocking {
        val defaultPolicy = LocalFixtureAuthorizationPolicy()
        val session = runtime.activateAccount(AccountId("strict-policy-user"))

        // Bundled local fixtures are allowed for an active session
        assertTrue(defaultPolicy.isAuthorized(session, LocalAudioFixtures.rehearsalPulse120.identity))
        // Arbitrary remote/unknown rendition is denied by default
        val unknownRemote = ExactRenditionIdentity(
            source = RenditionSource.Relay(RelaySourceId(9999)),
            assetId = "secret-master",
            assetVersion = "1",
            renditionProfile = "flac",
            renditionVersion = "1"
        )
        assertFalse(defaultPolicy.isAuthorized(session, unknownRemote))
        assertFalse(defaultPolicy.isAuthorized(null, LocalAudioFixtures.rehearsalPulse120.identity))
    }

    @Test
    fun deviceSharedCacheReusesBytesAcrossAccountsWhileEnforcingAuthorizationIndependently() = runBlocking {
        val port = httpServer.address.port
        val accountAItem = PlayableMediaItem(
            mediaId = "track-a",
            title = "Shared Track",
            subtitle = "Signed URL A",
            uri = "http://127.0.0.1:$port/rendition?sig=accountA&exp=1000",
            identity = sharedIdentity,
            durationMs = 4_000L
        )
        val accountBItem = accountAItem.copy(
            mediaId = "track-b",
            uri = "http://127.0.0.1:$port/rendition?sig=accountB&exp=9999"
        )

        // Signed out cannot build authorized media item
        assertNull(mediaCache.buildAuthorizedMediaItem(null, accountAItem))

        // Account A reads via Media3 CacheDataSource -> hits local HTTP once and populates temp cache
        val sessionA = runtime.activateAccount(AccountId("account-a"))
        val mediaItemA = mediaCache.buildAuthorizedMediaItem(sessionA, accountAItem)
        assertNotNull(mediaItemA)
        val readA = readAllBytes(mediaItemA!!.localConfiguration!!.uri, sharedIdentity.cacheKey)
        assertArrayEquals(payloadBytes, readA)
        assertEquals(1, httpHitCount.get())
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedTemporaryBytes(sharedIdentity))

        // Account B accesses same ExactRenditionIdentity with a different signed URL -> 0 extra HTTP requests!
        val sessionB = runtime.activateAccount(AccountId("account-b"))
        val mediaItemB = mediaCache.buildAuthorizedMediaItem(sessionB, accountBItem)
        assertNotNull(mediaItemB)
        val readB = readAllBytes(mediaItemB!!.localConfiguration!!.uri, sharedIdentity.cacheKey)
        assertArrayEquals(payloadBytes, readB)
        assertEquals(1, httpHitCount.get())

        // Stale sessionA is no longer the active runtime session and is rejected
        assertNull(mediaCache.buildAuthorizedMediaItem(sessionA, accountAItem))

        // Revoking Account B denies access even though bytes remain cached on device
        revokedByAccount["account-b"] = setOf(sharedIdentity.cacheKey)
        assertTrue(mediaCache.cachedTemporaryBytes(sharedIdentity) > 0L)
        assertNull(mediaCache.buildAuthorizedMediaItem(sessionB, accountBItem))
        assertNull(mediaCache.buildAuthorizedDownloadRequest(sessionB, accountBItem))
    }

    @Test
    fun promotingTempCachedRenditionToOfflineReusesBytesWithZeroDuplicateHttpDownloads() = runBlocking {
        val port = httpServer.address.port
        val item = PlayableMediaItem(
            mediaId = "promote-1",
            title = "Promoted Track",
            subtitle = "Temp -> Offline",
            uri = "http://127.0.0.1:$port/rendition?mode=promote",
            identity = offlineIdentity,
            durationMs = 4_000L
        )

        val session = runtime.activateAccount(AccountId("offline-user"))
        shadowOf(context.mainLooper).idle()

        // 1. Play/read into temporaryCache first -> 1 HTTP hit
        val readTemp = readAllBytes(Uri.parse(item.uri), offlineIdentity.cacheKey)
        assertArrayEquals(payloadBytes, readTemp)
        assertEquals(1, httpHitCount.get())
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedTemporaryBytes(offlineIdentity))
        assertEquals(0L, mediaCache.cachedOfflineBytes(offlineIdentity))

        // 2. Promote to explicit offline retention -> DownloadManager reads from temporaryCache (0 extra HTTP!)
        assertTrue(mediaCache.enqueueOfflineDownload(session, item))
        awaitDownloadCompleted(offlineIdentity.cacheKey)

        assertTrue(mediaCache.isRetainedOffline(offlineIdentity))
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedOfflineBytes(offlineIdentity))
        assertEquals("Promoting temp-cached bytes to offline must not re-download over HTTP", 1, httpHitCount.get())

        // 3. Clearing temporary cache does NOT evict explicit offline retention; playback still makes 0 HTTP hits
        mediaCache.clearTemporaryCache()
        assertEquals(0L, mediaCache.cachedTemporaryBytes(offlineIdentity))
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedOfflineBytes(offlineIdentity))

        val readOffline = readAllBytes(Uri.parse(item.uri), offlineIdentity.cacheKey)
        assertArrayEquals(payloadBytes, readOffline)
        assertEquals(1, httpHitCount.get())
    }

    @Test
    fun accountExitStopsAndCancelsPendingDownloadsWhilePreservingCompletedOfflineBytes() = runBlocking {
        // Before any account is active, DownloadManager stays paused
        assertTrue(mediaCache.downloadManager.downloadsPaused)

        val port = httpServer.address.port
        val completedItem = PlayableMediaItem(
            mediaId = "completed-offline",
            title = "Completed Offline",
            subtitle = "Fast",
            uri = "http://127.0.0.1:$port/rendition?mode=completed",
            identity = offlineIdentity,
            durationMs = 4_000L
        )
        val slowPendingItem = PlayableMediaItem(
            mediaId = "slow-pending",
            title = "Slow Pending",
            subtitle = "In-flight",
            uri = "http://127.0.0.1:$port/slow-rendition",
            identity = slowPendingIdentity,
            durationMs = 4_000L
        )

        val session = runtime.activateAccount(AccountId("download-owner"))
        shadowOf(context.mainLooper).idle()

        // Complete offline download #1
        assertTrue(mediaCache.enqueueOfflineDownload(session, completedItem))
        awaitDownloadCompleted(offlineIdentity.cacheKey)
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedOfflineBytes(offlineIdentity))

        // Start in-flight download #2 that blocks on slow HTTP endpoint
        assertTrue(mediaCache.enqueueOfflineDownload(session, slowPendingItem))
        val deadlineStart = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadlineStart && slowEndpointStarted.count > 0) {
            shadowOf(context.mainLooper).idle()
            Thread.sleep(20L)
        }

        // Account signs out -> pending download is paused & cancelled, completed offline bytes remain intact!
        runtime.clearAccount()
        shadowOf(context.mainLooper).idle()
        releaseSlowEndpoint.countDown()

        assertTrue(mediaCache.downloadManager.downloadsPaused)

        val deadlineCancel = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadlineCancel) {
            shadowOf(context.mainLooper).idle()
            val pending = mediaCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
            if (pending == null || pending.state == Download.STATE_REMOVING) break
            Thread.sleep(25L)
        }

        val pendingAfterExit = mediaCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
        assertTrue(
            "Expected pending download to be cancelled/removed on account exit, was state=${pendingAfterExit?.state}",
            pendingAfterExit == null || pendingAfterExit.state == Download.STATE_REMOVING
        )
        assertEquals(
            Download.STATE_COMPLETED,
            mediaCache.downloadManager.downloadIndex.getDownload(offlineIdentity.cacheKey)?.state
        )
        assertEquals(payloadBytes.size.toLong(), mediaCache.cachedOfflineBytes(offlineIdentity))
    }

    @Test
    fun rapidAccountSwitchBeforeObserverRunsCancelsSessionAWithoutCancellingSessionB() = runBlocking {
        // Use a delayed observer dispatcher to deterministically reproduce collector lag on A -> B.
        val delayedObserverDispatcher = StandardTestDispatcher()
        val allowedKeys = setOf(offlineIdentity.cacheKey, slowPendingIdentity.cacheKey)
        val isolatedCache = DeviceMediaCache(
            context = context,
            storageRoot = File(tempDir, "race_switch_cache"),
            httpClientFactory = HttpClientFactory(),
            runtime = runtime,
            authorization = LocalFixtureAuthorizationPolicy(allowedCacheKeys = allowedKeys),
            mainDispatcher = delayedObserverDispatcher
        )
        try {
            val port = httpServer.address.port
            val slowItemA = PlayableMediaItem(
                mediaId = "race-slow-a",
                title = "Slow A",
                subtitle = "Session A",
                uri = "http://127.0.0.1:$port/slow-rendition",
                identity = slowPendingIdentity,
                durationMs = 4_000L
            )
            val fastItemB = PlayableMediaItem(
                mediaId = "race-fast-b",
                title = "Fast B",
                subtitle = "Session B",
                uri = "http://127.0.0.1:$port/rendition?mode=raceB",
                identity = offlineIdentity,
                durationMs = 4_000L
            )

            // Session A starts slow download (observer still hasn't even advanced yet)
            val sessionA = runtime.activateAccount(AccountId("race-account-a"))
            assertTrue(isolatedCache.enqueueOfflineDownload(sessionA, slowItemA))
            assertFalse(isolatedCache.downloadManager.downloadsPaused)

            // Rapidly switch A -> B BEFORE delayedObserverDispatcher runs!
            val sessionB = runtime.activateAccount(AccountId("race-account-b"))
            // Session B immediately enqueues its own download
            assertTrue(isolatedCache.enqueueOfflineDownload(sessionB, fastItemB))
            assertFalse(isolatedCache.downloadManager.downloadsPaused)

            // Now let the lagged account observer run for A -> B and release slow endpoint
            delayedObserverDispatcher.scheduler.advanceUntilIdle()
            releaseSlowEndpoint.countDown()

            awaitDownloadCompleted(isolatedCache, offlineIdentity.cacheKey)
            assertFalse(isolatedCache.downloadManager.downloadsPaused)
            assertEquals(payloadBytes.size.toLong(), isolatedCache.cachedOfflineBytes(offlineIdentity))

            // Session A's pending download must have been cancelled/removed, never completed under B
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline) {
                shadowOf(context.mainLooper).idle()
                val downloadA = isolatedCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
                if (downloadA == null || downloadA.state == Download.STATE_REMOVING) break
                Thread.sleep(25L)
            }
            val downloadAAfter = isolatedCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
            assertTrue(
                "Expected session A download to be cancelled/removed after switch, was state=${downloadAAfter?.state}",
                downloadAAfter == null || downloadAAfter.state == Download.STATE_REMOVING
            )
            assertEquals(0L, isolatedCache.cachedOfflineBytes(slowPendingIdentity))
        } finally {
            isolatedCache.close()
        }
    }

    @Test
    fun rapidEnqueueExitAndReenterNeverResumesStaleDownloadForNextAccount() = runBlocking {
        val port = httpServer.address.port
        val slowItemA = PlayableMediaItem(
            mediaId = "stale-slow-a",
            title = "Stale Slow A",
            subtitle = "Before immediate exit",
            uri = "http://127.0.0.1:$port/slow-rendition",
            identity = slowPendingIdentity,
            durationMs = 4_000L
        )
        val fastItemB = PlayableMediaItem(
            mediaId = "fresh-fast-b",
            title = "Fresh Fast B",
            subtitle = "After re-entry",
            uri = "http://127.0.0.1:$port/rendition?mode=freshB",
            identity = offlineIdentity,
            durationMs = 4_000L
        )

        val sessionA = runtime.activateAccount(AccountId("rapid-exit-a"))
        assertTrue(mediaCache.enqueueOfflineDownload(sessionA, slowItemA))
        // Sign out immediately before DownloadManager finishes writing slowItemA to DownloadIndex
        runtime.clearAccount()
        // Even before MainLooper processes accountObserverJob, stale sessionA is rejected and
        // immediately reconciles DownloadManager into paused state.
        assertFalse(mediaCache.enqueueOfflineDownload(sessionA, fastItemB))
        assertTrue(mediaCache.downloadManager.downloadsPaused)

        // Activate account B and enqueue fastItemB (which calls resumeDownloads)
        val sessionB = runtime.activateAccount(AccountId("rapid-enter-b"))
        assertTrue(mediaCache.enqueueOfflineDownload(sessionB, fastItemB))
        releaseSlowEndpoint.countDown()

        awaitDownloadCompleted(offlineIdentity.cacheKey)

        val deadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(context.mainLooper).idle()
            val staleA = mediaCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
            if (staleA == null || staleA.state == Download.STATE_REMOVING) break
            Thread.sleep(25L)
        }
        val staleAAfter = mediaCache.downloadManager.downloadIndex.getDownload(slowPendingIdentity.cacheKey)
        assertTrue(
            "Expected stale session A download to never resume under B, was state=${staleAAfter?.state}",
            staleAAfter == null || staleAAfter.state == Download.STATE_REMOVING
        )
        assertEquals(0L, mediaCache.cachedOfflineBytes(slowPendingIdentity))
    }

    @Test
    fun rapidAccountSwitchWithSameCacheKeyKeepsNewSessionDownload() = runBlocking {
        val delayedObserverDispatcher = StandardTestDispatcher()
        val isolatedCache = DeviceMediaCache(
            context = context,
            storageRoot = File(tempDir, "race_same_key_cache"),
            httpClientFactory = HttpClientFactory(),
            runtime = runtime,
            authorization = LocalFixtureAuthorizationPolicy(allowedCacheKeys = setOf(slowPendingIdentity.cacheKey)),
            mainDispatcher = delayedObserverDispatcher
        )
        try {
            val port = httpServer.address.port
            val itemSessionA = PlayableMediaItem(
                mediaId = "same-key-a",
                title = "Same Key A",
                subtitle = "Slow URL",
                uri = "http://127.0.0.1:$port/slow-rendition",
                identity = slowPendingIdentity,
                durationMs = 4_000L
            )
            val itemSessionB = itemSessionA.copy(
                mediaId = "same-key-b",
                subtitle = "Fast URL",
                uri = "http://127.0.0.1:$port/rendition?mode=sameKeyB"
            )

            val sessionA = runtime.activateAccount(AccountId("same-key-user-a"))
            assertTrue(isolatedCache.enqueueOfflineDownload(sessionA, itemSessionA))

            val sessionB = runtime.activateAccount(AccountId("same-key-user-b"))
            assertTrue(isolatedCache.enqueueOfflineDownload(sessionB, itemSessionB))

            delayedObserverDispatcher.scheduler.advanceUntilIdle()
            releaseSlowEndpoint.countDown()

            awaitDownloadCompleted(isolatedCache, slowPendingIdentity.cacheKey)
            assertTrue(isolatedCache.isRetainedOffline(slowPendingIdentity))
            assertEquals(payloadBytes.size.toLong(), isolatedCache.cachedOfflineBytes(slowPendingIdentity))
        } finally {
            isolatedCache.close()
        }
    }

    private fun awaitDownloadCompleted(downloadId: String) = awaitDownloadCompleted(mediaCache, downloadId)

    private fun awaitDownloadCompleted(cache: DeviceMediaCache, downloadId: String) {
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(context.mainLooper).idle()
            val download = cache.downloadManager.downloadIndex.getDownload(downloadId)
            if (download?.state == Download.STATE_COMPLETED) return
            Thread.sleep(25L)
        }
        assertEquals(
            Download.STATE_COMPLETED,
            cache.downloadManager.downloadIndex.getDownload(downloadId)?.state
        )
    }

    private fun readAllBytes(uri: Uri, cacheKey: String): ByteArray {
        val dataSource = mediaCache.playbackDataSourceFactory.createDataSource()
        val spec = DataSpec.Builder()
            .setUri(uri)
            .setKey(cacheKey)
            .build()
        val out = java.io.ByteArrayOutputStream()
        try {
            dataSource.open(spec)
            val buffer = ByteArray(4096)
            while (true) {
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == -1) break
                out.write(buffer, 0, read)
            }
        } finally {
            dataSource.close()
        }
        return out.toByteArray()
    }
}
