package love.amon.chorus.media

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import love.amon.chorus.MainActivity
import love.amon.chorus.runtime.ApplicationRuntime
import org.koin.android.ext.android.inject

/**
 * Official Media3 [MediaLibraryService] owning [ExoPlayer] and [MediaLibrarySession].
 *
 * - Uses native Android audio output with automatic audio focus (`USAGE_MEDIA` /
 *   `AUDIO_CONTENT_TYPE_MUSIC`), becoming-noisy handling, and native [ExoPlayer.PreloadConfiguration]
 *   so adjacent queue-item preloading shares [DeviceMediaCache.playbackDataSourceFactory] and feeds
 *   directly into playback.
 * - Independent of Activity/UI recreation and Band collaboration connectivity.
 * - Strictly bound to [ApplicationRuntime.activeAccount]: signing out or switching accounts
 *   immediately stops playback and clears queued media items.
 * - [onAddMediaItems] resolves all incoming media IDs against [PlayableMediaCatalog] and enforces
 *   [DeviceMediaCache.buildAuthorizedMediaItem]; unverified `localConfiguration` URIs are never
 *   passed through.
 */
@OptIn(UnstableApi::class)
class ChorusMediaLibraryService : MediaLibraryService() {
    private val runtime: ApplicationRuntime by inject()
    private val mediaCache: DeviceMediaCache by inject()
    private val mediaCatalog: PlayableMediaCatalog by inject()
    private val diagnosticsListener: PlaybackDiagnosticsListener by inject()

    private var player: ExoPlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(LIBRARY_ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Chorus Library")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val activeAccount = runtime.activeAccount.value
            if (parentId != LIBRARY_ROOT_ID || activeAccount == null) {
                return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), params))
            }
            val items = resolveAuthorizedLibraryChildren(
                requestedIds = LocalAudioFixtures.all.map { it.mediaId },
                activeAccount = activeAccount,
                catalog = mediaCatalog,
                mediaCache = mediaCache,
                page = page,
                pageSize = pageSize
            )
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val activeAccount = runtime.activeAccount.value
                ?: return Futures.immediateFuture(mutableListOf())
            val resolved = resolveAuthorizedMediaItems(
                requestedIds = mediaItems.map { it.mediaId },
                activeAccount = activeAccount,
                catalog = mediaCatalog,
                mediaCache = mediaCache
            ).toMutableList()
            return Futures.immediateFuture(resolved)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.playbackDataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exoPlayer.setPreloadConfiguration(
            ExoPlayer.PreloadConfiguration(ADJACENT_PRELOAD_DURATION_US)
        )
        exoPlayer.addAnalyticsListener(diagnosticsListener)
        exoPlayer.addAnalyticsListener(diagnosticsListener.playbackStatsListener)
        player = exoPlayer

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, exoPlayer, libraryCallback)
            .setId(SESSION_ID)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()

        var observedSessionInstanceId: Long? = runtime.activeAccount.value?.sessionInstanceId
        serviceScope.launch {
            runtime.activeAccount.collect { nextAccount ->
                val nextId = nextAccount?.sessionInstanceId
                if (observedSessionInstanceId != null && nextId != observedSessionInstanceId) {
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                } else if (nextId == null) {
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                }
                observedSessionInstanceId = nextId
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaLibrarySession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val activePlayer = player
        if (activePlayer == null || !activePlayer.playWhenReady || activePlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        player?.removeAnalyticsListener(diagnosticsListener.playbackStatsListener)
        player?.removeAnalyticsListener(diagnosticsListener)
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val SESSION_ID = "chorus_primary_playback"
        const val LIBRARY_ROOT_ID = "chorus_root"
        const val ADJACENT_PRELOAD_DURATION_US = 2_000_000L

        internal fun resolveAuthorizedLibraryChildren(
            requestedIds: List<String>,
            activeAccount: love.amon.chorus.runtime.AccountSession?,
            catalog: PlayableMediaCatalog,
            mediaCache: DeviceMediaCache,
            page: Int,
            pageSize: Int
        ): List<MediaItem> {
            val authorized = resolveAuthorizedMediaItems(
                requestedIds = requestedIds,
                activeAccount = activeAccount,
                catalog = catalog,
                mediaCache = mediaCache
            )
            return paginateMediaItems(items = authorized, page = page, pageSize = pageSize)
        }

        internal fun paginateMediaItems(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
            if (page < 0 || pageSize <= 0 || items.isEmpty()) return emptyList()
            val fromIndexLong = page.toLong() * pageSize.toLong()
            if (fromIndexLong >= items.size) return emptyList()
            val fromIndex = fromIndexLong.toInt()
            val toIndex = minOf(fromIndexLong + pageSize.toLong(), items.size.toLong()).toInt()
            return items.subList(fromIndex, toIndex)
        }

        /**
         * Strictly resolves requested media IDs against [catalog] and [mediaCache] authorization.
         * Never passes through arbitrary `localConfiguration` URIs.
         */
        internal fun resolveAuthorizedMediaItems(
            requestedIds: List<String>,
            activeAccount: love.amon.chorus.runtime.AccountSession?,
            catalog: PlayableMediaCatalog,
            mediaCache: DeviceMediaCache
        ): List<MediaItem> {
            if (activeAccount == null || !activeAccount.isActive.value) return emptyList()
            return requestedIds.mapNotNull { mediaId ->
                val item = catalog.findByMediaId(mediaId) ?: return@mapNotNull null
                mediaCache.buildAuthorizedMediaItem(activeAccount, item)
            }
        }
    }
}
