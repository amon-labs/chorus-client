package love.amon.chorus.media

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import love.amon.chorus.musictime.EpochInvalidationReason
import love.amon.chorus.musictime.MusicTimeSnapshot
import love.amon.chorus.musictime.MusicTimeTracker
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.RuntimeLogger
import love.amon.chorus.runtime.TimberRuntimeLogger

enum class PlaybackEngineState {
    IDLE,
    BUFFERING,
    READY,
    ENDED
}

/**
 * Read-only UI/domain projection of the Media3 playback authority.
 */
data class PlaybackSnapshot(
    val boundAccountId: AccountId? = null,
    val boundSessionInstanceId: Long? = null,
    val isConnected: Boolean = false,
    val engineState: PlaybackEngineState = PlaybackEngineState.IDLE,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val queue: List<PlayableMediaItem> = emptyList(),
    val currentIndex: Int = -1,
    val lastErrorCode: String? = null,
    val musicTime: MusicTimeSnapshot = MusicTimeSnapshot()
) {
    val currentItem: PlayableMediaItem?
        get() = queue.getOrNull(currentIndex)
}

/**
 * Abstraction for acquiring the Media3 [Player] (production connects to [ChorusMediaLibraryService]
 * via [MediaController]; unit tests may inject a Robolectric [androidx.media3.exoplayer.ExoPlayer]).
 */
interface PlaybackConnectionFactory {
    suspend fun connect(): ConnectedPlayer
}

data class ConnectedPlayer(val player: Player, val release: () -> Unit)

class MediaControllerConnectionFactory(private val context: Context) : PlaybackConnectionFactory {
    override suspend fun connect(): ConnectedPlayer {
        val appContext = context.applicationContext
        val token = SessionToken(
            appContext,
            ComponentName(appContext, ChorusMediaLibraryService::class.java)
        )
        val future: ListenableFuture<MediaController> =
            MediaController.Builder(appContext, token).buildAsync()
        val controller = future.await()
        return ConnectedPlayer(
            player = controller,
            release = { MediaController.releaseFuture(future) }
        )
    }
}

/**
 * Application-scoped Media3 playback coordinator.
 *
 * - Independent of Activity/UI recreation and Band collaboration connectivity.
 * - Strictly bound to [ApplicationRuntime.activeAccount]: sign-out or account switch stops
 *   playback, clears the queue, and invalidates [MusicTimeTracker] epoch.
 * - Treats Media3 [Player] as the single source of truth for both playback state and queue order
 *   (no duplicate local queue copy); external controller changes reconcile immediately via
 *   [Player.Listener.onTimelineChanged] and [Player.Listener.onMediaItemTransition].
 * - Adjacent track preloading is owned natively by [ChorusMediaLibraryService]'s [ExoPlayer] via
 *   [androidx.media3.exoplayer.ExoPlayer.PreloadConfiguration] rather than a disconnected
 *   controller-side preload manager.
 */
@OptIn(UnstableApi::class)
class PlaybackCoordinator(
    private val context: Context,
    private val runtime: ApplicationRuntime,
    private val mediaCache: DeviceMediaCache,
    val diagnostics: PlaybackDiagnosticsListener,
    private val mediaCatalog: PlayableMediaCatalog = PlayableMediaCatalog(),
    private val connectionFactory: PlaybackConnectionFactory = MediaControllerConnectionFactory(context),
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val logger: RuntimeLogger = TimberRuntimeLogger,
    monotonicNanosClock: () -> Long = { SystemClock.elapsedRealtimeNanos() }
) : AutoCloseable {
    val musicTimeTracker = MusicTimeTracker(monotonicNanosClock = monotonicNanosClock)

    private val coordinatorScope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val connectionMutex = Mutex()

    private var connection: ConnectedPlayer? = null
    private var boundSessionInstanceId: Long? = null

    private val _state = MutableStateFlow(
        PlaybackSnapshot(
            boundAccountId = runtime.activeAccount.value?.accountId,
            boundSessionInstanceId = runtime.activeAccount.value?.sessionInstanceId,
            musicTime = musicTimeTracker.snapshot.value
        )
    )
    val state: StateFlow<PlaybackSnapshot> = _state.asStateFlow()

    val offlineRetainedKeys: StateFlow<Set<String>> = mediaCache.offlineRetainedKeys

    private val playerListener = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            val player = connection?.player ?: return
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                val currentItem = resolveCurrentItem(player)
                musicTimeTracker.invalidateEpoch(
                    reason = EpochInvalidationReason.QUEUE_REPLACED,
                    confirmedPositionMs = player.currentPosition.coerceAtLeast(0L),
                    isPlaying = player.isPlaying,
                    playbackSpeed = player.playbackParameters.speed,
                    durationMs = resolveDurationMs(player, currentItem),
                    timeline = currentItem?.musicalTimeline
                )
            } else {
                syncMusicTimeFromPlayer(player)
            }
            updateStateFromPlayer(player, lastErrorCode = _state.value.lastErrorCode)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = connection?.player ?: return
            syncSnapshotFromPlayer(player, clearPendingRequest = playbackState == Player.STATE_READY)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val player = connection?.player ?: return
            syncSnapshotFromPlayer(player)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            val player = connection?.player ?: return
            syncSnapshotFromPlayer(player)
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            val player = connection?.player ?: return
            syncSnapshotFromPlayer(player)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            val player = connection?.player ?: return
            val epochReason = when (reason) {
                Player.DISCONTINUITY_REASON_SEEK,
                Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                -> EpochInvalidationReason.SEEK

                Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> EpochInvalidationReason.MEDIA_ITEM_TRANSITION

                else -> EpochInvalidationReason.DISCONTINUITY
            }
            val currentItem = resolveCurrentItem(player)
            musicTimeTracker.invalidateEpoch(
                reason = epochReason,
                confirmedPositionMs = player.currentPosition.coerceAtLeast(0L),
                isPlaying = player.isPlaying,
                playbackSpeed = player.playbackParameters.speed,
                durationMs = resolveDurationMs(player, currentItem),
                timeline = currentItem?.musicalTimeline
            )
            updateStateFromPlayer(player, lastErrorCode = _state.value.lastErrorCode)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = connection?.player ?: return
            val currentItem = resolveCurrentItem(player, overrideMediaItem = mediaItem)
            musicTimeTracker.invalidateEpoch(
                reason = EpochInvalidationReason.MEDIA_ITEM_TRANSITION,
                confirmedPositionMs = player.currentPosition.coerceAtLeast(0L),
                isPlaying = player.isPlaying,
                playbackSpeed = player.playbackParameters.speed,
                durationMs = resolveDurationMs(player, currentItem),
                timeline = currentItem?.musicalTimeline
            )
            updateStateFromPlayer(player, lastErrorCode = null)
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = connection?.player ?: return
            val currentItem = resolveCurrentItem(player)
            musicTimeTracker.invalidateEpoch(
                reason = EpochInvalidationReason.PLAYER_ERROR,
                confirmedPositionMs = player.currentPosition.coerceAtLeast(0L),
                isPlaying = false,
                playbackSpeed = player.playbackParameters.speed,
                durationMs = resolveDurationMs(player, currentItem),
                timeline = currentItem?.musicalTimeline
            )
            updateStateFromPlayer(player, lastErrorCode = error.errorCodeName)
        }
    }

    private val accountObserverJob: Job = coordinatorScope.launch {
        runtime.activeAccount.collect { nextSession ->
            onActiveAccountChanged(nextSession)
        }
    }

    /**
     * Loads an authorized queue for the current active [AccountSession] and prepares playback.
     * Returns false if no active account exists or no items are authorized.
     */
    suspend fun loadQueue(
        items: List<PlayableMediaItem>,
        startIndex: Int = 0,
        playWhenReady: Boolean = false
    ): Boolean = withContext(mainDispatcher) {
        val activeAccount = runtime.activeAccount.value ?: return@withContext false
        if (!activeAccount.isActive.value || items.isEmpty()) return@withContext false

        val requestedIndex = startIndex.coerceIn(0, items.lastIndex)
        val authorizedEntries = items.mapIndexedNotNull { originalIndex, item ->
            mediaCache.buildAuthorizedMediaItem(activeAccount, item)?.let { mediaItem ->
                Triple(originalIndex, item, mediaItem)
            }
        }
        if (authorizedEntries.isEmpty()) return@withContext false

        // Preserve the caller's selected item across authorization filtering rather than silently
        // starting a different track when the requested item was removed.
        val authorizedStartIndex = authorizedEntries.indexOfFirst { (originalIndex, _, _) ->
            originalIndex == requestedIndex
        }
        if (authorizedStartIndex < 0) return@withContext false

        mediaCatalog.register(authorizedEntries.map { it.second })

        val player = ensureConnectedLocked() ?: return@withContext false
        // Re-check account after suspension during controller connection.
        val currentAccount = runtime.activeAccount.value
        if (currentAccount == null || currentAccount.sessionInstanceId != activeAccount.sessionInstanceId) {
            return@withContext false
        }

        val mediaItems = authorizedEntries.map { it.third }

        player.setMediaItems(mediaItems, authorizedStartIndex, 0L)
        player.playWhenReady = playWhenReady
        player.prepare()

        val currentItem = resolveCurrentItem(player)
        musicTimeTracker.invalidateEpoch(
            reason = EpochInvalidationReason.QUEUE_REPLACED,
            confirmedPositionMs = 0L,
            isPlaying = player.isPlaying,
            playbackSpeed = player.playbackParameters.speed,
            durationMs = resolveDurationMs(player, currentItem),
            timeline = currentItem?.musicalTimeline
        )
        updateStateFromPlayer(player, lastErrorCode = null)
        true
    }

    suspend fun play(): Boolean = withContext(mainDispatcher) {
        val activeAccount = runtime.activeAccount.value ?: return@withContext false
        if (!activeAccount.isActive.value) return@withContext false
        val player = ensureConnectedLocked() ?: return@withContext false
        if (player.mediaItemCount == 0) {
            return@withContext loadQueue(LocalAudioFixtures.all, startIndex = 0, playWhenReady = true)
        }
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
        }
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        player.play()
        syncSnapshotFromPlayer(player)
        true
    }

    suspend fun pause() = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        player.pause()
        syncSnapshotFromPlayer(player)
    }

    suspend fun togglePlayPause(): Boolean = withContext(mainDispatcher) {
        val player = connection?.player
        if (player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            pause()
            true
        } else {
            play()
        }
    }

    suspend fun seekTo(positionMs: Long) = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        if (runtime.activeAccount.value == null || player.mediaItemCount == 0) return@withContext
        val clamped = positionMs.coerceAtLeast(0L)
        musicTimeTracker.recordSeekRequest(clamped)
        _state.update { it.copy(musicTime = musicTimeTracker.snapshot.value) }
        player.seekTo(clamped)
    }

    /**
     * Selects [mediaId] in the current Media3 [Player] queue if present; otherwise reloads
     * [fallbackItems] starting at [mediaId] (or loads the single catalog item if absent from
     * [fallbackItems]). Never assumes fixture list indices match the current queue order.
     */
    suspend fun selectOrLoadByMediaId(
        mediaId: String,
        fallbackItems: List<PlayableMediaItem> = LocalAudioFixtures.all,
        autoPlay: Boolean = true
    ): Boolean = withContext(mainDispatcher) {
        val activeAccount = runtime.activeAccount.value ?: return@withContext false
        if (!activeAccount.isActive.value) return@withContext false

        val player = ensureConnectedLocked() ?: return@withContext false
        val currentAccount = runtime.activeAccount.value
        if (currentAccount == null || currentAccount.sessionInstanceId != activeAccount.sessionInstanceId) {
            return@withContext false
        }

        val matchingIndex = (0 until player.mediaItemCount).firstOrNull { index ->
            player.getMediaItemAt(index).mediaId == mediaId
        }
        if (matchingIndex != null) {
            val catalogItem = mediaCatalog.findByMediaId(mediaId)
            if (catalogItem != null && mediaCache.buildAuthorizedMediaItem(currentAccount, catalogItem) == null) {
                return@withContext false
            }
            musicTimeTracker.recordSeekRequest(0L)
            if (player.playbackState == Player.STATE_IDLE) {
                player.prepare()
            }
            player.seekToDefaultPosition(matchingIndex)
            if (autoPlay) {
                player.play()
            }
            syncSnapshotFromPlayer(player)
            return@withContext true
        }

        val fallbackIndex = fallbackItems.indexOfFirst { it.mediaId == mediaId }
        if (fallbackIndex >= 0) {
            return@withContext loadQueue(
                items = fallbackItems,
                startIndex = fallbackIndex,
                playWhenReady = autoPlay
            )
        }

        val catalogItem = mediaCatalog.findByMediaId(mediaId) ?: return@withContext false
        loadQueue(
            items = listOf(catalogItem),
            startIndex = 0,
            playWhenReady = autoPlay
        )
    }

    suspend fun selectTrack(index: Int, autoPlay: Boolean = true) = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        if (runtime.activeAccount.value == null || index !in 0 until player.mediaItemCount) {
            return@withContext
        }
        musicTimeTracker.recordSeekRequest(0L)
        player.seekToDefaultPosition(index)
        if (autoPlay) {
            player.play()
        }
        syncSnapshotFromPlayer(player)
    }

    suspend fun next() = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        if (runtime.activeAccount.value == null || !player.hasNextMediaItem()) return@withContext
        player.seekToNextMediaItem()
        syncSnapshotFromPlayer(player)
    }

    suspend fun previous() = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        if (runtime.activeAccount.value == null) return@withContext
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        } else {
            player.seekTo(0L)
        }
        syncSnapshotFromPlayer(player)
    }

    suspend fun setPlaybackSpeed(speed: Float) = withContext(mainDispatcher) {
        val player = connection?.player ?: return@withContext
        if (runtime.activeAccount.value == null) return@withContext
        val clamped = speed.coerceIn(0.5f, 2.0f)
        player.setPlaybackSpeed(clamped)
        syncSnapshotFromPlayer(player)
    }

    suspend fun recoverFromError(): Boolean = withContext(mainDispatcher) {
        if (runtime.activeAccount.value == null) return@withContext false
        val player = connection?.player ?: return@withContext false
        if (player.mediaItemCount == 0) return@withContext false
        player.prepare()
        syncSnapshotFromPlayer(player, clearError = true)
        true
    }

    /**
     * Requests explicit offline retention for [item] via Media3 [ChorusDownloadService] /
     * [DeviceMediaCache.downloadManager] if the current account is active and authorized.
     */
    fun requestOfflineRetention(item: PlayableMediaItem): Boolean {
        val activeAccount = runtime.activeAccount.value ?: return false
        return ChorusDownloadService.requestDownload(context, mediaCache, activeAccount, item)
    }

    fun removeOfflineRetention(item: PlayableMediaItem) {
        ChorusDownloadService.requestRemove(context, mediaCache, item.identity.cacheKey)
    }

    private suspend fun onActiveAccountChanged(nextSession: AccountSession?) {
        val nextId = nextSession?.sessionInstanceId
        val changed = boundSessionInstanceId != nextId
        boundSessionInstanceId = nextId
        if (!changed) return

        // Stop and clear any playback owned by the previous account session.
        connection?.player?.let { player ->
            player.stop()
            player.clearMediaItems()
        }

        musicTimeTracker.invalidateEpoch(
            reason = EpochInvalidationReason.ACCOUNT_CHANGED,
            confirmedPositionMs = 0L,
            isPlaying = false,
            playbackSpeed = 1.0f,
            durationMs = 0L,
            timeline = null
        )

        _state.value = PlaybackSnapshot(
            boundAccountId = nextSession?.accountId,
            boundSessionInstanceId = nextId,
            isConnected = connection != null,
            engineState = PlaybackEngineState.IDLE,
            isPlaying = false,
            playWhenReady = false,
            queue = emptyList(),
            currentIndex = -1,
            lastErrorCode = null,
            musicTime = musicTimeTracker.snapshot.value
        )
    }

    private suspend fun ensureConnectedLocked(): Player? = connectionMutex.withLock {
        connection?.player?.let { return it }
        return try {
            val connected = connectionFactory.connect()
            connected.player.addListener(playerListener)
            connection = connected
            syncSnapshotFromPlayer(connected.player)
            connected.player
        } catch (t: Throwable) {
            logger.logError(LOG_TAG, "MediaController connect failed (${t::class.simpleName})")
            null
        }
    }

    private fun syncMusicTimeFromPlayer(player: Player, clearPendingRequest: Boolean = false) {
        val currentItem = resolveCurrentItem(player)
        musicTimeTracker.syncFromEngine(
            confirmedPositionMs = player.currentPosition.coerceAtLeast(0L),
            isPlaying = player.isPlaying,
            playbackSpeed = player.playbackParameters.speed,
            durationMs = resolveDurationMs(player, currentItem),
            timeline = currentItem?.musicalTimeline,
            clearPendingRequest = clearPendingRequest
        )
    }

    private fun syncSnapshotFromPlayer(
        player: Player,
        clearPendingRequest: Boolean = false,
        clearError: Boolean = false
    ) {
        syncMusicTimeFromPlayer(player, clearPendingRequest = clearPendingRequest)
        updateStateFromPlayer(
            player = player,
            lastErrorCode = if (clearError) null else _state.value.lastErrorCode
        )
    }

    private fun updateStateFromPlayer(player: Player, lastErrorCode: String?) {
        val currentAccount = runtime.activeAccount.value
        val queue = resolveQueueFromPlayer(player)
        val currentIndex = if (queue.isEmpty()) {
            -1
        } else {
            player.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
        }
        _state.value = PlaybackSnapshot(
            boundAccountId = currentAccount?.accountId,
            boundSessionInstanceId = currentAccount?.sessionInstanceId,
            isConnected = true,
            engineState = mapEngineState(player.playbackState),
            isPlaying = player.isPlaying,
            playWhenReady = player.playWhenReady,
            queue = queue,
            currentIndex = currentIndex,
            lastErrorCode = lastErrorCode,
            musicTime = musicTimeTracker.snapshot.value
        )
    }

    private fun resolveQueueFromPlayer(player: Player): List<PlayableMediaItem> {
        val count = player.mediaItemCount
        if (count <= 0) return emptyList()
        return List(count) { index ->
            resolveMediaItem(player.getMediaItemAt(index))
        }
    }

    private fun resolveCurrentItem(player: Player, overrideMediaItem: MediaItem? = null): PlayableMediaItem? {
        val mediaItem = overrideMediaItem ?: player.currentMediaItem ?: return null
        return resolveMediaItem(mediaItem)
    }

    private fun resolveMediaItem(mediaItem: MediaItem): PlayableMediaItem {
        val mediaId = mediaItem.mediaId
        mediaCatalog.findByMediaId(mediaId)?.let { return it }
        val fallbackId = mediaId.ifBlank { "unknown" }
        return PlayableMediaItem(
            mediaId = fallbackId,
            title = mediaItem.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: fallbackId,
            subtitle = mediaItem.mediaMetadata.subtitle?.toString().orEmpty(),
            uri = mediaItem.localConfiguration?.uri?.toString().orEmpty(),
            identity = ExactRenditionIdentity(
                source = RenditionSource.ExternalMedia3,
                assetId = fallbackId,
                assetVersion = "unknown",
                renditionProfile = "unknown",
                renditionVersion = "unknown"
            ),
            durationMs = 0L,
            musicalTimeline = null
        )
    }

    override fun close() {
        accountObserverJob.cancel()
        connection?.let { connected ->
            connected.player.removeListener(playerListener)
            connected.release()
        }
        connection = null
        coordinatorScope.cancel()
    }

    private companion object {
        const val LOG_TAG = "ChorusMedia"

        fun resolveDurationMs(player: Player, item: PlayableMediaItem?): Long {
            val playerDuration = player.duration
            return when {
                playerDuration > 0L -> playerDuration
                item != null && item.durationMs > 0L -> item.durationMs
                else -> 0L
            }
        }

        fun mapEngineState(state: Int): PlaybackEngineState = when (state) {
            Player.STATE_BUFFERING -> PlaybackEngineState.BUFFERING
            Player.STATE_READY -> PlaybackEngineState.READY
            Player.STATE_ENDED -> PlaybackEngineState.ENDED
            else -> PlaybackEngineState.IDLE
        }
    }
}
