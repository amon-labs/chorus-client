package love.amon.chorus.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import love.amon.chorus.network.HttpClientFactory
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.ApplicationRuntime
import okhttp3.OkHttpClient

/**
 * Device-level Media3 resource cache and offline retention engine.
 *
 * Reuses Media3 native [SimpleCache], two-tier [CacheDataSource], [DownloadManager], and
 * [OkHttpDataSource]:
 * - Identical [ExactRenditionIdentity] bytes are shared across accounts on the device via
 *   [ExactRenditionIdentity.cacheKey] (URLs, tokens, and expiry never enter the key).
 * - Explicit offline retention ([offlineCache] + [NoOpCacheEvictor], written exclusively by
 *   [DownloadManager]) is physically separated from evictable temporary playback cache
 *   ([temporaryCache] + [LeastRecentlyUsedCacheEvictor]).
 * - [DownloadManager] reads through a read-only [temporaryCache] [CacheDataSource] before hitting
 *   network upstream, so promoting a temp-cached rendition to explicit offline retention reuses
 *   existing bytes without duplicate network downloads.
 * - Reading or downloading always requires an active, authorized [AccountSession]. Incomplete
 *   downloads are paused and cancelled immediately when the authorizing account exits or switches,
 *   while completed device-shared offline bytes remain intact.
 */
@OptIn(UnstableApi::class)
class DeviceMediaCache(
    context: Context,
    storageRoot: File,
    httpClientFactory: HttpClientFactory,
    private val runtime: ApplicationRuntime,
    val authorization: MediaResourceAuthorization = LocalFixtureAuthorizationPolicy(),
    temporaryCacheMaxBytes: Long = DEFAULT_TEMP_CACHE_MAX_BYTES,
    mediaOkHttpClient: OkHttpClient = httpClientFactory.createMediaOkHttpClient(),
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val released = AtomicBoolean(false)
    private val lifecycleScope = CoroutineScope(SupervisorJob() + mainDispatcher)

    private val offlineDir = File(storageRoot, "offline").apply { mkdirs() }
    private val tempDir = File(storageRoot, "temp").apply { mkdirs() }

    private val databaseProvider: DatabaseProvider = StandaloneDatabaseProvider(appContext)
    val offlineCache: SimpleCache = SimpleCache(offlineDir, NoOpCacheEvictor(), databaseProvider)
    val temporaryCache: SimpleCache = SimpleCache(
        tempDir,
        LeastRecentlyUsedCacheEvictor(temporaryCacheMaxBytes),
        databaseProvider
    )

    val okHttpDataSourceFactory: OkHttpDataSource.Factory =
        OkHttpDataSource.Factory(mediaOkHttpClient)

    val upstreamDataSourceFactory: DataSource.Factory =
        DefaultDataSource.Factory(appContext, okHttpDataSourceFactory)

    /**
     * Two-tier playback [DataSource.Factory]:
     * 1. Check [offlineCache] first (read-only during playback, never writes to offline tier).
     * 2. Fall back to [temporaryCache] (read/write LRU playback cache).
     * 3. Fall back to [upstreamDataSourceFactory] (OkHttp for HTTP/HTTPS, Asset/File/Content locally).
     */
    val playbackDataSourceFactory: DataSource.Factory = run {
        val tempTierFactory = CacheDataSource.Factory()
            .setCache(temporaryCache)
            .setUpstreamDataSourceFactory(upstreamDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        CacheDataSource.Factory()
            .setCache(offlineCache)
            .setUpstreamDataSourceFactory(tempTierFactory)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * Upstream for [DownloadManager]: reads from [temporaryCache] first (read-only) before
     * falling back to [upstreamDataSourceFactory]. Promoting a played/temp-cached rendition to
     * explicit offline retention reuses cached bytes without duplicate HTTP downloads.
     */
    private val downloadUpstreamDataSourceFactory: DataSource.Factory =
        CacheDataSource.Factory()
            .setCache(temporaryCache)
            .setUpstreamDataSourceFactory(upstreamDataSourceFactory)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private val downloadExecutor: ExecutorService = Executors.newFixedThreadPool(2)

    val downloadManager: DownloadManager = DownloadManager(
        appContext,
        databaseProvider,
        offlineCache,
        downloadUpstreamDataSourceFactory,
        downloadExecutor
    ).apply {
        maxParallelDownloads = 2
        // Do not impose a global internet-validated gate on local/LAN downloads.
        // Downloads remain paused until an active, authorized AccountSession enqueues work.
        requirements = Requirements(0)
        pauseDownloads()
    }

    private val _offlineRetainedKeys = MutableStateFlow<Set<String>>(emptySet())
    val offlineRetainedKeys: StateFlow<Set<String>> = _offlineRetainedKeys.asStateFlow()

    private val downloadStateLock = Any()
    private val pendingDownloadOwners = mutableMapOf<String, Long>()
    private var boundSessionInstanceId: Long? = runtime.activeAccount.value?.sessionInstanceId

    private val downloadListener = object : DownloadManager.Listener {
        override fun onInitialized(downloadManager: DownloadManager) {
            synchronized(downloadStateLock) {
                if (released.get()) return
                reconcileAccountSessionLocked()
                val currentId = boundSessionInstanceId
                if (currentId == null) {
                    cancelIncompleteDownloadsAndPauseLocked(keepSessionId = null)
                } else {
                    // Cancel persisted incomplete downloads from a prior process without an active owner.
                    val unownedIds = collectIncompleteDownloadIdsLocked().filter { id ->
                        pendingDownloadOwners[id] != currentId
                    }
                    unownedIds.forEach { id ->
                        pendingDownloadOwners.remove(id)
                        downloadManager.removeDownload(id)
                    }
                }
            }
            refreshOfflineRetainedKeys()
        }

        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?
        ) {
            synchronized(downloadStateLock) {
                if (released.get()) return
                reconcileAccountSessionLocked()
                val currentId = boundSessionInstanceId
                val downloadId = download.request.id
                if (download.state == Download.STATE_COMPLETED) {
                    pendingDownloadOwners.remove(downloadId)
                } else if (download.state in INCOMPLETE_STATES) {
                    val owner = pendingDownloadOwners[downloadId]
                    if (currentId == null || owner != currentId) {
                        if (owner != null && owner != currentId) {
                            pendingDownloadOwners.remove(downloadId)
                        }
                        if (currentId == null) {
                            downloadManager.pauseDownloads()
                        }
                        downloadManager.removeDownload(downloadId)
                    }
                }
            }
            refreshOfflineRetainedKeys()
        }

        override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
            refreshOfflineRetainedKeys()
        }
    }

    private val accountObserverJob: Job = lifecycleScope.launch {
        runtime.activeAccount.collect {
            synchronized(downloadStateLock) {
                if (released.get()) return@collect
                reconcileAccountSessionLocked()
            }
        }
    }

    init {
        downloadManager.addListener(downloadListener)
        refreshOfflineRetainedKeys()
    }

    /**
     * Builds a Media3 [MediaItem] keyed by [PlayableMediaItem.identity] ONLY if [accountSession]
     * is the currently active session and authorized. Returns null otherwise so cached bytes
     * cannot be played without active account authorization.
     */
    fun buildAuthorizedMediaItem(accountSession: AccountSession?, item: PlayableMediaItem): MediaItem? {
        if (!isActiveAuthorizedSession(accountSession, item.identity)) {
            return null
        }
        return MediaItem.Builder()
            .setMediaId(item.mediaId)
            .setUri(Uri.parse(item.uri))
            .setCustomCacheKey(item.identity.cacheKey)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.title)
                    .setSubtitle(item.subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    /**
     * Builds a Media3 [DownloadRequest] for explicit offline retention under [ExactRenditionIdentity.cacheKey].
     * Returns null when [accountSession] is inactive or not authorized.
     */
    fun buildAuthorizedDownloadRequest(accountSession: AccountSession?, item: PlayableMediaItem): DownloadRequest? {
        if (!isActiveAuthorizedSession(accountSession, item.identity)) {
            return null
        }
        return DownloadRequest.Builder(item.identity.cacheKey, Uri.parse(item.uri))
            .setCustomCacheKey(item.identity.cacheKey)
            .build()
    }

    /**
     * Enqueues explicit offline retention directly in [downloadManager] and resumes execution
     * only when [accountSession] is the active, authorized session.
     *
     * Serialized with [downloadStateLock] so a rapid account switch (`A -> B`) reconciles and
     * cancels A's pending downloads before B's download is recorded and resumed—preventing both
     * stale-collector cancellation of B and brief resumption of A under B.
     */
    fun enqueueOfflineDownload(accountSession: AccountSession?, item: PlayableMediaItem): Boolean {
        synchronized(downloadStateLock) {
            if (released.get()) return false
            reconcileAccountSessionLocked()
            val request = buildAuthorizedDownloadRequest(accountSession, item) ?: return false
            val sessionId = accountSession?.sessionInstanceId ?: return false
            if (boundSessionInstanceId != sessionId) return false
            pendingDownloadOwners[request.id] = sessionId
            downloadManager.addDownload(request)
            downloadManager.resumeDownloads()
            return true
        }
    }

    fun removeOfflineDownload(identity: ExactRenditionIdentity) {
        synchronized(downloadStateLock) {
            if (released.get()) return
            pendingDownloadOwners.remove(identity.cacheKey)
            downloadManager.removeDownload(identity.cacheKey)
        }
    }

    /**
     * Pauses [downloadManager] and cancels/removes any incomplete downloads (queued, downloading,
     * restarting, or stopped) without touching already completed device-shared offline bytes.
     */
    fun cancelIncompleteDownloadsAndPause() {
        synchronized(downloadStateLock) {
            if (released.get()) return
            val currentId = runtime.activeAccount.value?.sessionInstanceId
            boundSessionInstanceId = currentId
            cancelIncompleteDownloadsAndPauseLocked(keepSessionId = currentId)
        }
    }

    private fun reconcileAccountSessionLocked() {
        val currentId = runtime.activeAccount.value?.sessionInstanceId
        if (currentId != boundSessionInstanceId) {
            boundSessionInstanceId = currentId
            cancelIncompleteDownloadsAndPauseLocked(keepSessionId = currentId)
        } else if (currentId == null) {
            downloadManager.pauseDownloads()
        }
    }

    private fun cancelIncompleteDownloadsAndPauseLocked(keepSessionId: Long?) {
        downloadManager.pauseDownloads()
        val idsToRemove = linkedSetOf<String>()
        val staleOwnedIds = pendingDownloadOwners
            .filterValues { ownerId -> ownerId != keepSessionId }
            .keys
            .toList()
        staleOwnedIds.forEach { id ->
            pendingDownloadOwners.remove(id)
            idsToRemove.add(id)
        }
        idsToRemove.addAll(collectIncompleteDownloadIdsLocked())
        idsToRemove.forEach { id ->
            if (pendingDownloadOwners[id] != keepSessionId) {
                pendingDownloadOwners.remove(id)
            }
            downloadManager.removeDownload(id)
        }
    }

    private fun collectIncompleteDownloadIdsLocked(): Set<String> = buildSet {
        downloadManager.currentDownloads.forEach { download ->
            if (download.state in INCOMPLETE_STATES) {
                add(download.request.id)
            }
        }
        val cursor = downloadManager.downloadIndex.getDownloads(
            Download.STATE_QUEUED,
            Download.STATE_DOWNLOADING,
            Download.STATE_RESTARTING,
            Download.STATE_STOPPED
        )
        cursor.use {
            while (it.moveToNext()) {
                add(it.download.request.id)
            }
        }
    }

    fun cachedTemporaryBytes(identity: ExactRenditionIdentity): Long =
        temporaryCache.getCachedBytes(identity.cacheKey, 0L, Long.MAX_VALUE)

    fun cachedOfflineBytes(identity: ExactRenditionIdentity): Long =
        offlineCache.getCachedBytes(identity.cacheKey, 0L, Long.MAX_VALUE)

    fun isRetainedOffline(identity: ExactRenditionIdentity): Boolean = identity.cacheKey in _offlineRetainedKeys.value

    fun clearTemporaryCache() {
        temporaryCache.keys.toList().forEach { key ->
            temporaryCache.removeResource(key)
        }
    }

    private fun isActiveAuthorizedSession(accountSession: AccountSession?, identity: ExactRenditionIdentity): Boolean {
        if (accountSession == null || !accountSession.isActive.value) return false
        val currentActive = runtime.activeAccount.value ?: return false
        if (currentActive.sessionInstanceId != accountSession.sessionInstanceId) return false
        return authorization.isAuthorized(accountSession, identity)
    }

    private fun refreshOfflineRetainedKeys() {
        val completed = buildSet {
            val cursor = downloadManager.downloadIndex.getDownloads(Download.STATE_COMPLETED)
            cursor.use {
                while (it.moveToNext()) {
                    add(it.download.request.id)
                }
            }
        }
        _offlineRetainedKeys.value = completed
    }

    override fun close() {
        if (!released.compareAndSet(false, true)) return
        accountObserverJob.cancel()
        lifecycleScope.cancel()
        downloadManager.removeListener(downloadListener)
        downloadManager.release()
        downloadExecutor.shutdownNow()
        offlineCache.release()
        temporaryCache.release()
    }

    companion object {
        const val DEFAULT_TEMP_CACHE_MAX_BYTES: Long = 128L * 1024L * 1024L

        private val INCOMPLETE_STATES = setOf(
            Download.STATE_QUEUED,
            Download.STATE_DOWNLOADING,
            Download.STATE_RESTARTING,
            Download.STATE_STOPPED
        )
    }
}
