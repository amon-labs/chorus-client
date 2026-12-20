package love.amon.chorus.media

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import love.amon.chorus.runtime.DiagnosticRateLimiter
import love.amon.chorus.runtime.DiagnosticSanitizer
import love.amon.chorus.runtime.RuntimeLogger
import love.amon.chorus.runtime.TimberRuntimeLogger

enum class DiagnosticSeverity {
    /** Normal playback lifecycle transitions (kept in bounded local buffer). */
    INFO,

    /** Normal or user-initiated cancellation (distinct from failure). */
    CANCELLED,

    /** Degraded playback continuity such as audio underruns. */
    WARN,

    /** Actionable playback or audio-sink failure. */
    ERROR
}

/**
 * Non-sensitive diagnostic event emitted from Media3 [AnalyticsListener].
 *
 * Strictly excludes credentials, authorization headers, signed URLs, full media URIs,
 * or private media metadata.
 */
data class PlaybackDiagnosticEvent(
    val timestampElapsedNanos: Long,
    val severity: DiagnosticSeverity,
    val category: String,
    val code: String,
    val detail: String,
    val suppressedCount: Int = 0
)

/**
 * Lightweight, non-sensitive summary derived from Media3 [PlaybackStatsListener].
 */
data class PlaybackStatsSnapshot(
    val totalRebufferCount: Int,
    val totalRebufferTimeMs: Long,
    val fatalErrorCount: Int,
    val nonFatalErrorCount: Int,
    val totalPlayTimeMs: Long,
    val totalSeekCount: Int
)

/**
 * Media3 diagnostics collector wired to [androidx.media3.exoplayer.ExoPlayer.addAnalyticsListener].
 *
 * - Distinguishes normal lifecycle ([DiagnosticSeverity.INFO]), cancellations
 *   ([DiagnosticSeverity.CANCELLED]), continuity degradations ([DiagnosticSeverity.WARN]), and
 *   failures ([DiagnosticSeverity.ERROR]).
 * - Sanitizes and rate-limits noisy events so bursts never flood Logcat or evict earlier root-cause
 *   events from the bounded ring buffer.
 * - Reuses Media3 [PlaybackStatsListener] for aggregate continuity stats instead of reimplementing
 *   custom rebuffer/error counters.
 */
@OptIn(UnstableApi::class)
class PlaybackDiagnosticsListener(
    private val logger: RuntimeLogger = TimberRuntimeLogger,
    private val monotonicNanosClock: () -> Long = { SystemClock.elapsedRealtimeNanos() },
    private val rateLimiter: DiagnosticRateLimiter = DiagnosticRateLimiter()
) : AnalyticsListener {
    private val _events = MutableStateFlow<List<PlaybackDiagnosticEvent>>(emptyList())
    val events: StateFlow<List<PlaybackDiagnosticEvent>> = _events.asStateFlow()

    val playbackStatsListener: PlaybackStatsListener = PlaybackStatsListener(false, null)

    fun currentStatsSnapshot(): PlaybackStatsSnapshot? {
        val stats: PlaybackStats = playbackStatsListener.playbackStats ?: return null
        return PlaybackStatsSnapshot(
            totalRebufferCount = stats.totalRebufferCount,
            totalRebufferTimeMs = stats.totalRebufferTimeMs,
            fatalErrorCount = stats.fatalErrorCount,
            nonFatalErrorCount = stats.nonFatalErrorCount,
            totalPlayTimeMs = stats.totalPlayTimeMs,
            totalSeekCount = stats.totalSeekCount
        )
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
        val code = error.errorCodeName
        val detail = "exception=${error::class.simpleName},window=${eventTime.windowIndex}"
        record(
            severity = DiagnosticSeverity.ERROR,
            category = "error",
            code = code,
            detail = detail,
            rateLimit = true
        )
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "state",
            code = playbackStateName(state),
            detail = "window=${eventTime.windowIndex}"
        )
    }

    override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "transport",
            code = if (isPlaying) "playing" else "not_playing",
            detail = "window=${eventTime.windowIndex}"
        )
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "discontinuity",
            code = discontinuityReasonName(reason),
            detail =
                "fromMs=${oldPosition.positionMs},toMs=${newPosition.positionMs}," +
                    "fromIdx=${oldPosition.mediaItemIndex},toIdx=${newPosition.mediaItemIndex}"
        )
    }

    override fun onLoadStarted(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        retryCount: Int
    ) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "load",
            code = "started",
            detail = "dataType=${mediaLoadData.dataType},retry=$retryCount"
        )
    }

    override fun onLoadCompleted(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData
    ) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "load",
            code = "completed",
            detail = "dataType=${mediaLoadData.dataType},bytes=${loadEventInfo.bytesLoaded}"
        )
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean
    ) {
        record(
            severity = if (wasCanceled) DiagnosticSeverity.CANCELLED else DiagnosticSeverity.ERROR,
            category = "load_error",
            code = error::class.simpleName ?: "IOException",
            detail = "dataType=${mediaLoadData.dataType},canceled=$wasCanceled",
            rateLimit = !wasCanceled
        )
    }

    override fun onAudioAttributesChanged(eventTime: AnalyticsListener.EventTime, audioAttributes: AudioAttributes) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "audio_route",
            code = "attributes",
            detail = "usage=${audioAttributes.usage},contentType=${audioAttributes.contentType}"
        )
    }

    override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "audio_route",
            code = "session_id",
            detail = "sessionId=$audioSessionId"
        )
    }

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long
    ) {
        record(
            severity = DiagnosticSeverity.WARN,
            category = "audio_sink",
            code = "underrun",
            detail = "bufferBytes=$bufferSize,bufferMs=$bufferSizeMs,elapsedMs=$elapsedSinceLastFeedMs",
            rateLimit = true
        )
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        record(
            severity = DiagnosticSeverity.ERROR,
            category = "audio_sink",
            code = audioSinkError::class.simpleName ?: "AudioSinkError",
            detail = "window=${eventTime.windowIndex}",
            rateLimit = true
        )
    }

    override fun onDeviceInfoChanged(eventTime: AnalyticsListener.EventTime, deviceInfo: DeviceInfo) {
        record(
            severity = DiagnosticSeverity.INFO,
            category = "audio_route",
            code = "device",
            detail = "playbackType=${deviceInfo.playbackType}"
        )
    }

    fun clear() {
        _events.value = emptyList()
        rateLimiter.reset()
    }

    private fun record(
        severity: DiagnosticSeverity,
        category: String,
        code: String,
        detail: String,
        rateLimit: Boolean = false
    ) {
        val nowNanos = monotonicNanosClock()
        var suppressed = 0
        if (rateLimit) {
            val decision = rateLimiter.check(key = "$severity:$category:$code", nowNanos = nowNanos)
            if (!decision.shouldEmit) return
            suppressed = decision.suppressedCount
        }

        val sanitizedDetail = DiagnosticSanitizer.sanitize(detail)
        val event = PlaybackDiagnosticEvent(
            timestampElapsedNanos = nowNanos,
            severity = severity,
            category = category,
            code = code,
            detail = sanitizedDetail,
            suppressedCount = suppressed
        )
        _events.update { current -> (current + event).takeLast(MAX_EVENTS) }

        val suffix = if (suppressed > 0) " suppressed=$suppressed" else ""
        val logLine = "severity=$severity category=$category code=$code $sanitizedDetail$suffix"
        when (severity) {
            DiagnosticSeverity.ERROR -> logger.logError(LOG_TAG, logLine)
            DiagnosticSeverity.WARN -> logger.logWarn(LOG_TAG, logLine)
            DiagnosticSeverity.INFO, DiagnosticSeverity.CANCELLED -> Unit
        }
    }

    private companion object {
        const val LOG_TAG = "ChorusMedia"
        const val MAX_EVENTS = 50

        fun playbackStateName(state: Int): String = when (state) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "UNKNOWN($state)"
        }

        fun discontinuityReasonName(reason: Int): String = when (reason) {
            Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> "AUTO_TRANSITION"
            Player.DISCONTINUITY_REASON_SEEK -> "SEEK"
            Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> "SEEK_ADJUSTMENT"
            Player.DISCONTINUITY_REASON_SKIP -> "SKIP"
            Player.DISCONTINUITY_REASON_REMOVE -> "REMOVE"
            Player.DISCONTINUITY_REASON_INTERNAL -> "INTERNAL"
            Player.DISCONTINUITY_REASON_SILENCE_SKIP -> "SILENCE_SKIP"
            else -> "OTHER($reason)"
        }
    }
}
