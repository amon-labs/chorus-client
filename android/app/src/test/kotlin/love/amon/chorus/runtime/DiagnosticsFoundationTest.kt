package love.amon.chorus.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import timber.log.Timber

class DiagnosticsFoundationTest {
    @Test
    fun sanitizerRedactsUrlsTokensJwtsSecretsAndNewlines() {
        val raw = buildString {
            append("error fetching https://relay.example.invalid/media/1?sig=abc123&token=xyz\n")
            append("Authorization: Bearer secret-bearer-token ")
            append("jwt=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ1MSJ9.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c ")
            append("x-amz-signature=deadbeef password=hunter2")
        }

        val sanitized = DiagnosticSanitizer.sanitize(raw, maxLength = 512)

        assertFalse(sanitized.contains("relay.example.invalid"))
        assertFalse(sanitized.contains("abc123"))
        assertFalse(sanitized.contains("xyz"))
        assertFalse(sanitized.contains("secret-bearer-token"))
        assertFalse(sanitized.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(sanitized.contains("deadbeef"))
        assertFalse(sanitized.contains("hunter2"))
        assertFalse(sanitized.contains('\n'))
        assertTrue(sanitized.contains("[REDACTED_URL]"))
        assertTrue(sanitized.contains("Bearer [REDACTED]"))
    }

    @Test
    fun sanitizerTruncatesToBoundedLength() {
        val input = "a".repeat(400)
        val sanitized = DiagnosticSanitizer.sanitize(input, maxLength = 64)
        assertEquals(64, sanitized.length)
        assertTrue(sanitized.endsWith("..."))
    }

    @Test
    fun sanitizerOmitsOversizedPartialCredential() {
        val message = "failed token=" + "sensitive".repeat(1_000)

        assertEquals("failed ...", DiagnosticSanitizer.sanitize(message))
    }

    @Test
    fun rateLimiterSuppressesBurstsReportsCountAndBoundsMemory() {
        val limiter = DiagnosticRateLimiter(windowNanos = 5_000L, maxKeys = 2)

        assertEquals(RateLimitDecision(shouldEmit = true, suppressedCount = 0), limiter.check("k1", 1_000L))
        assertEquals(RateLimitDecision(shouldEmit = false, suppressedCount = 1), limiter.check("k1", 2_000L))
        assertEquals(RateLimitDecision(shouldEmit = false, suppressedCount = 2), limiter.check("k1", 5_999L))
        assertEquals(RateLimitDecision(shouldEmit = true, suppressedCount = 2), limiter.check("k1", 6_000L))

        // Insert k2 and k3 to evict oldest key (k1) when maxKeys = 2.
        assertTrue(limiter.check("k2", 7_000L).shouldEmit)
        assertTrue(limiter.check("k3", 8_000L).shouldEmit)
        // k1 was evicted so it emits cleanly again with zero suppressed count.
        assertEquals(RateLimitDecision(shouldEmit = true, suppressedCount = 0), limiter.check("k1", 8_500L))
    }

    @Test
    fun timberRuntimeLoggerRoutesSanitizedMessagesThroughTimber() {
        val captured = LinkedBlockingQueue<Triple<Int, String?, String>>()
        val testTree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                if (tag == "ChorusTest") {
                    captured.offer(Triple(priority, tag, message))
                }
            }
        }
        Timber.plant(testTree)
        try {
            TimberRuntimeLogger.logError(
                tag = "ChorusTest",
                message = "failed https://secret.example/audio?token=supersecret"
            )
            val (_, tag, message) = checkNotNull(captured.poll(5, TimeUnit.SECONDS))
            assertEquals("ChorusTest", tag)
            assertFalse(message.contains("supersecret"))
            assertFalse(message.contains("secret.example"))
            assertTrue(message.contains("[REDACTED_URL]"))
            assertTrue(message.startsWith("occurredAtMs="))
        } finally {
            Timber.uproot(testTree)
        }
    }

    @Test
    fun bufferedLoggerDropsIncomingRecordsDuringStallAndRecoversAfterFailedWrite() = runBlocking {
        val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val entered = CompletableDeferred<Unit>()
        val releaseSink = CountDownLatch(1)
        val drained = CompletableDeferred<Unit>()
        val recovered = CompletableDeferred<Unit>()
        val captured = mutableListOf<RuntimeLogRecord>()
        val logger = BufferedRuntimeLogger(workerScope) { record ->
            if (record.message == "stall") {
                entered.complete(Unit)
                check(releaseSink.await(10, TimeUnit.SECONDS))
                error("sink failed")
            }
            captured += record
            if (record.message == "accepted-255") drained.complete(Unit)
            if (record.message == "recovered") recovered.complete(Unit)
        }
        try {
            logger.logInfo("ChorusTest", "stall")
            withTimeout(5_000) { entered.await() }

            val before = System.currentTimeMillis()
            withTimeout(5_000) {
                withContext(Dispatchers.Default) {
                    logger.logWarn("token=secret-tag " + "x".repeat(100), "Bearer secret-message " + "x".repeat(500))
                    for (index in 1..255) {
                        logger.logInfo("ChorusTest", "accepted-$index")
                    }
                    repeat(3) { logger.logError("ChorusTest", "dropped") }
                }
            }
            val after = System.currentTimeMillis()
            assertEquals(3L, logger.droppedCount)

            releaseSink.countDown()
            withTimeout(5_000) { drained.await() }
            logger.logInfo("ChorusTest", "recovered")
            withTimeout(5_000) { recovered.await() }

            assertEquals(1L, logger.failedWriteCount)
            val first = captured.first()
            assertTrue(first.occurredAtMillis in before..after)
            assertEquals(LogLevel.WARN, first.level)
            assertEquals(64, first.tag.length)
            assertEquals(DiagnosticSanitizer.MAX_MESSAGE_LENGTH, first.message.length)
            assertFalse(first.tag.contains("secret-tag"))
            assertFalse(first.message.contains("secret-message"))
            assertEquals((1..255).map { "accepted-$it" } + "recovered", captured.drop(1).map { it.message })
        } finally {
            releaseSink.countDown()
            workerScope.cancel()
        }
    }
}
