package love.amon.chorus.runtime

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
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

private const val LOG_CAPACITY = 256
private const val HIGH_SEVERITY_RESERVE = 32

/**
 * Independently sampled local counters. Pending includes producer reservations and excludes the
 * in-flight sink call. A sink return is observable, but downstream filtering, retention and loss
 * are owned by Timber and Logcat and cannot be measured here.
 */
internal data class RuntimeLogSnapshot(
    val capacity: Int = LOG_CAPACITY,
    val highSeverityReserve: Int = HIGH_SEVERITY_RESERVE,
    val pendingCount: Int = 0,
    val droppedByLevel: Map<LogLevel, Long> = LogLevel.entries.associateWith { 0L },
    val successfulWrites: Long = 0,
    val failedWrites: Long = 0
)

/** Best-effort delivery independent of account and application runtime lifetimes. */
internal class BufferedRuntimeLogger(workerScope: CoroutineScope, sink: (RuntimeLogRecord) -> Unit) : RuntimeLogger {
    private val queue = Channel<RuntimeLogRecord>(capacity = LOG_CAPACITY)
    private val lowSeveritySlots = Semaphore(LOG_CAPACITY - HIGH_SEVERITY_RESERVE)
    private val pendingSlots = Semaphore(LOG_CAPACITY)
    private val dropped = AtomicLongArray(LogLevel.entries.size)
    private val successfulWrites = AtomicLong()
    private val failedWrites = AtomicLong()

    fun snapshot(): RuntimeLogSnapshot = RuntimeLogSnapshot(
        pendingCount = LOG_CAPACITY - pendingSlots.availablePermits,
        droppedByLevel = LogLevel.entries.associateWith { dropped.get(it.ordinal) },
        successfulWrites = successfulWrites.get(),
        failedWrites = failedWrites.get()
    )

    init {
        workerScope.launch {
            for (record in queue) {
                releaseSlot(record.level)
                try {
                    sink(record)
                    successfulWrites.incrementAndGet()
                } catch (_: Exception) {
                    // A failed write must not stop subsequent records or cause recursive logging.
                    failedWrites.incrementAndGet()
                }
            }
        }
    }

    override fun write(level: LogLevel, tag: String, message: String) {
        if (!reserveSlot(level)) {
            dropped.incrementAndGet(level.ordinal)
            return
        }
        var enqueued = false
        try {
            val record = RuntimeLogRecord(
                occurredAtMillis = System.currentTimeMillis(),
                level = level,
                tag = DiagnosticSanitizer.sanitize(tag, maxLength = 64),
                message = DiagnosticSanitizer.sanitize(message)
            )
            enqueued = queue.trySend(record).isSuccess
        } finally {
            if (!enqueued) {
                releaseSlot(level)
                dropped.incrementAndGet(level.ordinal)
            }
        }
    }

    private fun reserveSlot(level: LogLevel): Boolean {
        if (level.isLowSeverity && !lowSeveritySlots.tryAcquire()) return false
        if (pendingSlots.tryAcquire()) return true
        if (level.isLowSeverity) lowSeveritySlots.release()
        return false
    }

    private fun releaseSlot(level: LogLevel) {
        pendingSlots.release()
        if (level.isLowSeverity) lowSeveritySlots.release()
    }

    private val LogLevel.isLowSeverity: Boolean
        get() = this == LogLevel.DEBUG || this == LogLevel.INFO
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

    internal fun snapshot(): RuntimeLogSnapshot =
        if (bufferedLogger.isInitialized()) bufferedLogger.value.snapshot() else RuntimeLogSnapshot()

    override fun write(level: LogLevel, tag: String, message: String) {
        if (Timber.treeCount > 0) {
            bufferedLogger.value.write(level, tag, message)
        }
    }
}
