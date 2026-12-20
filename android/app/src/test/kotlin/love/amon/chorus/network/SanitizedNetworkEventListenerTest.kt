package love.amon.chorus.network

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import love.amon.chorus.runtime.LogLevel
import love.amon.chorus.runtime.RuntimeLogger
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SanitizedNetworkEventListenerTest {
    private val secretHost = "private-relay.example.invalid"
    private val secretToken = "super-secret-dpop-token"

    private fun buildCall(canceled: Boolean = false): okhttp3.Call {
        val request = Request.Builder()
            .url("https://$secretHost/stream/1?token=$secretToken")
            .header("Authorization", "Bearer $secretToken")
            .build()
        val call = OkHttpClient().newCall(request)
        if (canceled) {
            call.cancel()
        }
        return call
    }

    @Test
    fun emitsSanitizedTimingAndOutcomeWithoutHostOrToken() {
        var nowNanos = TimeUnit.MILLISECONDS.toNanos(100)
        val logged = mutableListOf<Triple<LogLevel, String, String>>()
        val listener = SanitizedNetworkEventListener(
            logger = RuntimeLogger { level, tag, message -> logged += Triple(level, tag, message) },
            monotonicNanosClock = { nowNanos }
        )
        val call = buildCall()

        listener.callStart(call)
        nowNanos += TimeUnit.MILLISECONDS.toNanos(42)
        listener.callEnd(call)

        assertEquals(1, logged.size)
        val (level, tag, message) = logged.single()
        assertEquals(LogLevel.DEBUG, level)
        assertEquals("ChorusNetwork", tag)
        assertEquals("outcome=success durationMs=42", message)
        assertFalse(message.contains(secretHost))
        assertFalse(message.contains(secretToken))
    }

    @Test
    fun distinguishesCanceledCallFromNetworkFailure() {
        val logged = mutableListOf<Pair<LogLevel, String>>()
        val listener = SanitizedNetworkEventListener(
            logger = RuntimeLogger { level, _, message -> logged += level to message },
            monotonicNanosClock = { 1_000_000L }
        )
        val canceledCall = buildCall(canceled = true)

        listener.callStart(canceledCall)
        listener.callFailed(canceledCall, IOException("Canceled: $secretToken"))
        assertEquals(LogLevel.DEBUG, logged.last().first)
        assertTrue(logged.last().second.contains("outcome=cancelled"))

        val failedCall = buildCall(canceled = false)
        listener.callStart(failedCall)
        listener.callFailed(failedCall, SocketTimeoutException("https://$secretHost/$secretToken"))
        assertEquals(LogLevel.WARN, logged.last().first)
        assertTrue(logged.last().second.contains("outcome=failed"))
        assertTrue(logged.last().second.contains("errorType=SocketTimeoutException"))
        assertFalse(logged.last().second.contains(secretHost))
        assertFalse(logged.last().second.contains(secretToken))
    }
}
