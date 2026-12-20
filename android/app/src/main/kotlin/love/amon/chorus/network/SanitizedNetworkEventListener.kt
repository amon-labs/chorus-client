package love.amon.chorus.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import love.amon.chorus.runtime.LogLevel
import love.amon.chorus.runtime.RuntimeLogger
import love.amon.chorus.runtime.TimberRuntimeLogger
import okhttp3.Call
import okhttp3.EventListener

/**
 * Non-sensitive OkHttp [EventListener] that records only call duration, outcome
 * (`success` / `cancelled` / `failed`), and simple exception class name.
 *
 * Strictly excludes hosts, URLs, paths, query parameters, headers, credentials, and DPoP proofs.
 */
class SanitizedNetworkEventListener(
    private val logger: RuntimeLogger = TimberRuntimeLogger,
    private val monotonicNanosClock: () -> Long = { System.nanoTime() }
) : EventListener() {
    private var startNanos: Long = 0L

    override fun callStart(call: Call) {
        startNanos = monotonicNanosClock()
    }

    override fun callEnd(call: Call) {
        val elapsedMs = elapsedMillis()
        logger.log(
            level = LogLevel.DEBUG,
            tag = LOG_TAG,
            message = "outcome=success durationMs=$elapsedMs"
        )
    }

    override fun canceled(call: Call) {
        val elapsedMs = elapsedMillis()
        logger.log(
            level = LogLevel.DEBUG,
            tag = LOG_TAG,
            message = "outcome=cancelled durationMs=$elapsedMs"
        )
    }

    override fun callFailed(call: Call, ioe: IOException) {
        val elapsedMs = elapsedMillis()
        if (call.isCanceled()) {
            logger.log(
                level = LogLevel.DEBUG,
                tag = LOG_TAG,
                message = "outcome=cancelled durationMs=$elapsedMs"
            )
            return
        }
        val errorType = ioe::class.simpleName ?: "IOException"
        logger.logWarn(
            tag = LOG_TAG,
            message = "outcome=failed errorType=$errorType durationMs=$elapsedMs"
        )
    }

    private fun elapsedMillis(): Long {
        if (startNanos == 0L) return -1L
        val elapsed = (monotonicNanosClock() - startNanos).coerceAtLeast(0L)
        return TimeUnit.NANOSECONDS.toMillis(elapsed)
    }

    companion object {
        const val LOG_TAG = "ChorusNetwork"

        fun factory(
            logger: RuntimeLogger = TimberRuntimeLogger,
            monotonicNanosClock: () -> Long = { System.nanoTime() }
        ): Factory = Factory {
            SanitizedNetworkEventListener(
                logger = logger,
                monotonicNanosClock = monotonicNanosClock
            )
        }
    }
}
