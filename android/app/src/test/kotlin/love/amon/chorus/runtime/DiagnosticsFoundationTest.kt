package love.amon.chorus.runtime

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
        val captured = mutableListOf<Triple<Int, String?, String>>()
        val testTree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                captured += Triple(priority, tag, message)
            }
        }
        Timber.plant(testTree)
        try {
            TimberRuntimeLogger.logError(
                tag = "ChorusTest",
                message = "failed https://secret.example/audio?token=supersecret"
            )
            assertEquals(1, captured.size)
            val (_, tag, message) = captured.single()
            assertEquals("ChorusTest", tag)
            assertFalse(message.contains("supersecret"))
            assertFalse(message.contains("secret.example"))
            assertTrue(message.contains("[REDACTED_URL]"))
        } finally {
            Timber.uproot(testTree)
        }
    }
}
