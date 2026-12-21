package love.amon.chorus.runtime

import timber.log.Timber

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

/**
 * Minimal injection and test seam backed by [TimberRuntimeLogger] in production.
 *
 * Timber is the single Android logging backend (planted only in debug builds by
 * `ChorusApplication`). Keeping this tiny functional sink avoids mutating global `Timber.forest()`
 * across parallel host JVM tests and guarantees non-sensitive operational sanitization.
 */
fun interface RuntimeLogger {
    fun write(level: LogLevel, tag: String, message: String)

    fun log(level: LogLevel, tag: String, message: String) {
        try {
            write(level, tag, message)
        } catch (_: Exception) {
            // A failed diagnostic sink cannot own task failure or cleanup. Never log recursively.
        }
    }

    fun logInfo(tag: String, message: String) {
        log(LogLevel.INFO, tag, message)
    }

    fun logWarn(tag: String, message: String) {
        log(LogLevel.WARN, tag, message)
    }

    fun logError(tag: String, message: String) {
        log(LogLevel.ERROR, tag, message)
    }
}

object TimberRuntimeLogger : RuntimeLogger {
    override fun write(level: LogLevel, tag: String, message: String) {
        val sanitized = DiagnosticSanitizer.sanitize(message)
        val tagged = Timber.tag(tag)
        when (level) {
            LogLevel.DEBUG -> tagged.d(sanitized)
            LogLevel.INFO -> tagged.i(sanitized)
            LogLevel.WARN -> tagged.w(sanitized)
            LogLevel.ERROR -> tagged.e(sanitized)
        }
    }
}
