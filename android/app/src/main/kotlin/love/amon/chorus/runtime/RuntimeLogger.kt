package love.amon.chorus.runtime

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
 * across parallel host JVM tests. Production uses a bounded asynchronous logger.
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

internal data class RuntimeLogRecord(
    val occurredAtMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String
)

/** Best-effort delivery independent of account and application runtime lifetimes. */
internal class BufferedRuntimeLogger(workerScope: CoroutineScope, sink: (RuntimeLogRecord) -> Unit) : RuntimeLogger {
    private val queue = Channel<RuntimeLogRecord>(capacity = 256)
    private val dropped = AtomicLong()
    private val failedWrites = AtomicLong()
    val droppedCount: Long get() = dropped.get()
    val failedWriteCount: Long get() = failedWrites.get()

    init {
        workerScope.launch {
            for (record in queue) {
                try {
                    sink(record)
                } catch (_: Exception) {
                    // A failed write must not stop subsequent records or cause recursive logging.
                    failedWrites.incrementAndGet()
                }
            }
        }
    }

    override fun write(level: LogLevel, tag: String, message: String) {
        val record = RuntimeLogRecord(
            occurredAtMillis = System.currentTimeMillis(),
            level = level,
            tag = DiagnosticSanitizer.sanitize(tag, maxLength = 64),
            message = DiagnosticSanitizer.sanitize(message)
        )
        if (queue.trySend(record).isFailure) {
            dropped.incrementAndGet()
        }
    }
}

object TimberRuntimeLogger : RuntimeLogger {
    private val bufferedLogger = lazy {
        BufferedRuntimeLogger(CoroutineScope(SupervisorJob() + Dispatchers.IO)) { record ->
            val tagged = Timber.tag(record.tag)
            val message = "occurredAtMs=${record.occurredAtMillis} ${record.message}"
            when (record.level) {
                LogLevel.DEBUG -> tagged.d(message)
                LogLevel.INFO -> tagged.i(message)
                LogLevel.WARN -> tagged.w(message)
                LogLevel.ERROR -> tagged.e(message)
            }
        }
    }

    internal val droppedCount: Long
        get() = if (bufferedLogger.isInitialized()) bufferedLogger.value.droppedCount else 0L
    internal val failedWriteCount: Long
        get() = if (bufferedLogger.isInitialized()) bufferedLogger.value.failedWriteCount else 0L

    override fun write(level: LogLevel, tag: String, message: String) {
        if (Timber.treeCount > 0) {
            bufferedLogger.value.write(level, tag, message)
        }
    }
}
