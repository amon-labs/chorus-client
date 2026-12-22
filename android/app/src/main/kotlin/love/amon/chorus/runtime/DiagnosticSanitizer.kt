package love.amon.chorus.runtime

import java.util.LinkedHashMap

/**
 * Pure Kotlin sanitizer for local diagnostics and log messages.
 *
 * Ensures tokens, URLs, query parameters, JWT-shaped strings, and common credential key-value
 * pairs are redacted and bounded before hitting Logcat or in-memory diagnostic ring buffers.
 */
object DiagnosticSanitizer {
    const val MAX_MESSAGE_LENGTH: Int = 256
    private const val MAX_RAW_LENGTH = 4_096
    private const val REDACTED = "[REDACTED]"
    private const val REDACTED_URL = "[REDACTED_URL]"

    private val urlPattern = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val bearerPattern = Regex("""Bearer\s+\S+""", RegexOption.IGNORE_CASE)
    private val jwtPattern = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
    private val secretKeyValuePattern = Regex(
        """(?i)\b(authorization|token|access_token|refresh_token|dpop|sig|signature|x-amz-signature|password|secret|api_key)=([^\s,&;]+)"""
    )

    fun sanitize(raw: String, maxLength: Int = MAX_MESSAGE_LENGTH): String {
        if (raw.isEmpty()) return raw
        val truncated = raw.length > MAX_RAW_LENGTH
        val bounded = if (truncated) {
            // Omit the final token if it may contain an incomplete credential or URL.
            raw.take(MAX_RAW_LENGTH).dropLastWhile { !it.isWhitespace() }
        } else {
            raw
        }
        val redacted = bounded
            .replace(bearerPattern, "Bearer $REDACTED")
            .replace(urlPattern, REDACTED_URL)
            .replace(jwtPattern, REDACTED)
            .replace(secretKeyValuePattern) { match -> "${match.groupValues[1]}=$REDACTED" }
            .replace('\n', ' ')
            .replace('\r', ' ')
        return if (!truncated && redacted.length <= maxLength) {
            redacted
        } else {
            redacted.take(maxLength.coerceAtLeast(3) - 3) + "..."
        }
    }
}

/**
 * Decision returned by [DiagnosticRateLimiter.check] for a diagnostic event key.
 */
data class RateLimitDecision(val shouldEmit: Boolean, val suppressedCount: Int)

/**
 * Lightweight, bounded-memory rate limiter using a monotonic nanosecond clock.
 *
 * Intended strictly for non-real-time diagnostic callbacks so noisy failures (for example
 * repeated audio underruns or load errors) cannot flood Logcat or evict earlier root-cause events.
 */
class DiagnosticRateLimiter(
    private val windowNanos: Long = DEFAULT_WINDOW_NANOS,
    private val maxKeys: Int = DEFAULT_MAX_KEYS
) {
    private class Entry(var lastEmittedNanos: Long, var suppressedSinceLastEmit: Int = 0)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    @Synchronized
    fun check(key: String, nowNanos: Long): RateLimitDecision {
        val existing = entries[key]
        if (existing == null) {
            if (entries.size >= maxKeys) {
                val oldestKey = entries.entries.iterator().next().key
                entries.remove(oldestKey)
            }
            entries[key] = Entry(lastEmittedNanos = nowNanos)
            return RateLimitDecision(shouldEmit = true, suppressedCount = 0)
        }

        val elapsed = nowNanos - existing.lastEmittedNanos
        if (elapsed >= windowNanos || elapsed < 0L) {
            val suppressed = existing.suppressedSinceLastEmit
            existing.lastEmittedNanos = nowNanos
            existing.suppressedSinceLastEmit = 0
            return RateLimitDecision(shouldEmit = true, suppressedCount = suppressed)
        }

        existing.suppressedSinceLastEmit += 1
        return RateLimitDecision(shouldEmit = false, suppressedCount = existing.suppressedSinceLastEmit)
    }

    @Synchronized
    fun reset() {
        entries.clear()
    }

    companion object {
        const val DEFAULT_WINDOW_NANOS: Long = 5_000_000_000L
        const val DEFAULT_MAX_KEYS: Int = 64
    }
}
