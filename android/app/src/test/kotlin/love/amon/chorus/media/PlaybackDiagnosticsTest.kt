package love.amon.chorus.media

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException
import love.amon.chorus.runtime.DiagnosticRateLimiter
import love.amon.chorus.runtime.LogLevel
import love.amon.chorus.runtime.RuntimeLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(UnstableApi::class)
class PlaybackDiagnosticsTest {
    private fun fakeEventTime(realtimeMs: Long = 0L): AnalyticsListener.EventTime = AnalyticsListener.EventTime(
        realtimeMs,
        Timeline.EMPTY,
        0,
        null,
        0L,
        Timeline.EMPTY,
        0,
        null,
        0L,
        0L
    )

    private fun fakeLoadEventInfo(): LoadEventInfo {
        val uri = Uri.parse("https://example.invalid/fixture.wav")
        return LoadEventInfo(
            0L,
            DataSpec(uri),
            uri,
            emptyMap(),
            0L,
            0L,
            0L
        )
    }

    private fun fakeLoadData(): MediaLoadData = MediaLoadData(C.DATA_TYPE_MEDIA)

    @Test
    fun canceledLoadErrorIsClassifiedAsCancelledNotLoggedAsError() {
        val logged = mutableListOf<Pair<LogLevel, String>>()
        val listener = PlaybackDiagnosticsListener(
            logger = RuntimeLogger { level, _, message -> logged += level to message },
            monotonicNanosClock = { 1_000L }
        )

        listener.onLoadError(
            eventTime = fakeEventTime(),
            loadEventInfo = fakeLoadEventInfo(),
            mediaLoadData = fakeLoadData(),
            error = IOException("user canceled"),
            wasCanceled = true
        )

        val event = listener.events.value.single()
        assertEquals(DiagnosticSeverity.CANCELLED, event.severity)
        assertTrue("Cancelled loads must not log ERROR/WARN", logged.isEmpty())
        assertNull(listener.currentStatsSnapshot())
    }

    @Test
    fun realLoadErrorLogsErrorSeverity() {
        val logged = mutableListOf<Pair<LogLevel, String>>()
        val listener = PlaybackDiagnosticsListener(
            logger = RuntimeLogger { level, _, message -> logged += level to message },
            monotonicNanosClock = { 1_000L }
        )

        listener.onLoadError(
            eventTime = fakeEventTime(),
            loadEventInfo = fakeLoadEventInfo(),
            mediaLoadData = fakeLoadData(),
            error = IOException("network timeout"),
            wasCanceled = false
        )

        assertEquals(DiagnosticSeverity.ERROR, listener.events.value.single().severity)
        assertEquals(1, logged.size)
        assertEquals(LogLevel.ERROR, logged.single().first)
    }

    @Test
    fun audioUnderrunLogsWarnAndRateLimitsBursts() {
        var nowNanos = 1_000_000_000L
        val logged = mutableListOf<Pair<LogLevel, String>>()
        val listener = PlaybackDiagnosticsListener(
            logger = RuntimeLogger { level, _, message -> logged += level to message },
            monotonicNanosClock = { nowNanos },
            rateLimiter = DiagnosticRateLimiter(windowNanos = 5_000_000_000L)
        )

        listener.onAudioUnderrun(fakeEventTime(), 4096, 80L, 120L)
        nowNanos += 1_000_000_000L
        listener.onAudioUnderrun(fakeEventTime(), 4096, 80L, 130L)
        nowNanos += 1_000_000_000L
        listener.onAudioUnderrun(fakeEventTime(), 4096, 80L, 140L)
        assertEquals(1, listener.events.value.size)
        assertEquals(1, logged.size)
        assertEquals(LogLevel.WARN, logged.single().first)

        nowNanos += 4_000_000_000L
        listener.onAudioUnderrun(fakeEventTime(), 4096, 80L, 150L)
        assertEquals(2, listener.events.value.size)
        assertEquals(2, listener.events.value.last().suppressedCount)
        assertTrue(logged.last().second.contains("suppressed=2"))
    }
}
