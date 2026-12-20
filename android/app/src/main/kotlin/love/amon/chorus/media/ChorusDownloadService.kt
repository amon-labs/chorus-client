package love.amon.chorus.media

import android.app.Notification
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import love.amon.chorus.R
import love.amon.chorus.runtime.AccountSession
import love.amon.chorus.runtime.ApplicationRuntime
import org.koin.android.ext.android.inject

/**
 * Media3 [DownloadService] for explicit offline retention of authorized Renditions.
 *
 * Delegates durable download execution to the shared [DeviceMediaCache.downloadManager]
 * (backed by [androidx.media3.datasource.cache.NoOpCacheEvictor] so explicit offline downloads
 * are never evicted by temporary playback cache LRU pressure).
 */
@OptIn(UnstableApi::class)
class ChorusDownloadService :
    DownloadService(
        FOREGROUND_NOTIFICATION_ID,
        DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
        DOWNLOAD_NOTIFICATION_CHANNEL_ID,
        R.string.download_channel_name,
        R.string.download_channel_description
    ) {
    private val mediaCache: DeviceMediaCache by inject()
    private val runtime: ApplicationRuntime by inject()
    private lateinit var notificationHelper: DownloadNotificationHelper

    override fun onCreate() {
        super.onCreate()
        notificationHelper = DownloadNotificationHelper(this, DOWNLOAD_NOTIFICATION_CHANNEL_ID)
        if (runtime.activeAccount.value == null) {
            mediaCache.cancelIncompleteDownloadsAndPause()
        }
    }

    override fun getDownloadManager(): DownloadManager = mediaCache.downloadManager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification =
        notificationHelper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            /* contentIntent = */
            null,
            /* message = */
            null,
            downloads,
            notMetRequirements
        )

    companion object {
        const val FOREGROUND_NOTIFICATION_ID = 2001
        const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = "chorus_offline_downloads"

        fun requestDownload(
            context: Context,
            mediaCache: DeviceMediaCache,
            accountSession: AccountSession?,
            item: PlayableMediaItem
        ): Boolean {
            if (!mediaCache.enqueueOfflineDownload(accountSession, item)) return false
            try {
                start(context, ChorusDownloadService::class.java)
            } catch (_: IllegalStateException) {
                // Background-restricted context: download is already safely enqueued in DownloadManager.
            }
            return true
        }

        fun requestRemove(context: Context, mediaCache: DeviceMediaCache, downloadId: String) {
            try {
                sendRemoveDownload(
                    context,
                    ChorusDownloadService::class.java,
                    downloadId,
                    /* foreground = */
                    false
                )
            } catch (_: IllegalStateException) {
                mediaCache.downloadManager.removeDownload(downloadId)
            }
        }
    }
}
