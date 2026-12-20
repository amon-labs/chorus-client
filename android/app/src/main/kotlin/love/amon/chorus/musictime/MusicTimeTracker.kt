package love.amon.chorus.musictime

import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reason why a [MusicTimeSnapshot.timelineEpoch] advanced and invalidated prior time-bound
 * projections or pending dispatches.
 */
enum class EpochInvalidationReason {
    INITIAL,
    SEEK,
    MEDIA_ITEM_TRANSITION,
    QUEUE_REPLACED,
    PLAYER_ERROR,
    ACCOUNT_CHANGED,
    DISCONTINUITY
}

/**
 * Authoritative Music Time snapshot projected from Media3 playback state.
 *
 * Explicitly separates:
 * - [requestedPositionMs]: pending user/command seek target not yet confirmed by Media3.
 * - [confirmedPositionMs]: last Media3-confirmed media position anchored at
 *   [confirmedAtElapsedRealtimeNanos] (monotonic host clock).
 * - [estimateUiPositionMs]: smooth UI projection extrapolated from [confirmedPositionMs].
 *   This is an **estimated UI projection only** — it MUST NOT be treated as measured
 *   acoustic/heard output time.
 */
data class MusicTimeSnapshot(
    val timelineEpoch: Long = 0L,
    val lastInvalidationReason: EpochInvalidationReason = EpochInvalidationReason.INITIAL,
    val requestedPositionMs: Long? = null,
    val confirmedPositionMs: Long = 0L,
    val confirmedAtElapsedRealtimeNanos: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val timeline: MusicalTimeline? = null
) {
    /**
     * Computes an estimated UI media position at [nowElapsedRealtimeNanos].
     *
     * Never claims acoustic precision; while paused or stopped returns [confirmedPositionMs].
     */
    fun estimateUiPositionMs(nowElapsedRealtimeNanos: Long): Long {
        if (!isPlaying || confirmedAtElapsedRealtimeNanos <= 0L) {
            return clampDuration(confirmedPositionMs)
        }
        val elapsedNanos = (nowElapsedRealtimeNanos - confirmedAtElapsedRealtimeNanos).coerceAtLeast(0L)
        val deltaMs = ((elapsedNanos / 1_000_000.0) * playbackSpeed.toDouble()).toLong()
        return clampDuration(confirmedPositionMs + deltaMs)
    }

    /**
     * Projects [estimateUiPositionMs] onto [timeline] (recording media time).
     * Playback speed scales media-time advancement without mutating [timeline].
     */
    fun estimateUiCoordinate(nowElapsedRealtimeNanos: Long): MusicalCoordinate? {
        val activeTimeline = timeline ?: return null
        return MusicTimeMapper.mediaPositionToCoordinate(
            timeline = activeTimeline,
            positionMs = estimateUiPositionMs(nowElapsedRealtimeNanos)
        )
    }

    private fun clampDuration(positionMs: Long): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        return if (durationMs > 0L) nonNegative.coerceAtMost(durationMs) else nonNegative
    }
}

/**
 * Handle for a projection or pending callback bound to a specific [epoch].
 *
 * Automatically invalidated as soon as [MusicTimeTracker] advances [MusicTimeSnapshot.timelineEpoch].
 */
class EpochBoundTask internal constructor(
    val epoch: Long,
    private val tracker: MusicTimeTracker,
    private val onInvalidated: (() -> Unit)? = null
) {
    @Volatile
    private var cancelled: Boolean = false

    fun isCurrent(): Boolean = !cancelled && tracker.currentEpoch == epoch

    /**
     * Runs [action] only if this task's [epoch] is still current. Returns true if executed.
     */
    fun runIfCurrent(action: () -> Unit): Boolean {
        if (!isCurrent()) return false
        action()
        return true
    }

    internal fun invalidate() {
        if (cancelled) return
        cancelled = true
        onInvalidated?.invoke()
    }
}

/**
 * Tracks Media3-authoritative playback time, monotonic host clock anchors, and [timelineEpoch]
 * invalidations without constructing a virtual or parallel player.
 */
class MusicTimeTracker(private val monotonicNanosClock: () -> Long = { SystemClock.elapsedRealtimeNanos() }) {
    private val lock = Any()
    private val boundTasks = CopyOnWriteArrayList<EpochBoundTask>()

    private val _snapshot = MutableStateFlow(
        MusicTimeSnapshot(
            timelineEpoch = 0L,
            confirmedAtElapsedRealtimeNanos = monotonicNanosClock()
        )
    )
    val snapshot: StateFlow<MusicTimeSnapshot> = _snapshot.asStateFlow()

    val currentEpoch: Long
        get() = _snapshot.value.timelineEpoch

    /**
     * Records a pending seek request before Media3 confirms the discontinuity.
     */
    fun recordSeekRequest(targetPositionMs: Long) {
        synchronized(lock) {
            val current = _snapshot.value
            val clampedTarget = if (current.durationMs > 0L) {
                targetPositionMs.coerceIn(0L, current.durationMs)
            } else {
                targetPositionMs.coerceAtLeast(0L)
            }
            _snapshot.value = current.copy(requestedPositionMs = clampedTarget)
        }
    }

    /**
     * Updates confirmed Media3 state without advancing [timelineEpoch] (e.g. play/pause,
     * speed change, duration discovery, or periodic heartbeat sync).
     */
    fun syncFromEngine(
        confirmedPositionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        durationMs: Long,
        timeline: MusicalTimeline? = _snapshot.value.timeline,
        clearPendingRequest: Boolean = false
    ) {
        synchronized(lock) {
            val current = _snapshot.value
            _snapshot.value = current.copy(
                requestedPositionMs = if (clearPendingRequest) null else current.requestedPositionMs,
                confirmedPositionMs = confirmedPositionMs.coerceAtLeast(0L),
                confirmedAtElapsedRealtimeNanos = monotonicNanosClock(),
                playbackSpeed = playbackSpeed.coerceAtLeast(0.1f),
                isPlaying = isPlaying,
                durationMs = durationMs.coerceAtLeast(0L),
                timeline = timeline
            )
        }
    }

    /**
     * Advances [timelineEpoch], cancels all [EpochBoundTask]s registered under prior epochs,
     * clears stale [MusicTimeSnapshot.requestedPositionMs], and anchors the new confirmed state.
     */
    fun invalidateEpoch(
        reason: EpochInvalidationReason,
        confirmedPositionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        durationMs: Long,
        timeline: MusicalTimeline? = _snapshot.value.timeline
    ): Long {
        val tasksToCancel: List<EpochBoundTask>
        val nextEpoch: Long
        synchronized(lock) {
            val current = _snapshot.value
            nextEpoch = current.timelineEpoch + 1L
            _snapshot.value = MusicTimeSnapshot(
                timelineEpoch = nextEpoch,
                lastInvalidationReason = reason,
                requestedPositionMs = null,
                confirmedPositionMs = confirmedPositionMs.coerceAtLeast(0L),
                confirmedAtElapsedRealtimeNanos = monotonicNanosClock(),
                playbackSpeed = playbackSpeed.coerceAtLeast(0.1f),
                isPlaying = isPlaying,
                durationMs = durationMs.coerceAtLeast(0L),
                timeline = timeline
            )
            tasksToCancel = boundTasks.filter { it.epoch < nextEpoch }
            boundTasks.removeAll(tasksToCancel.toSet())
        }
        tasksToCancel.forEach { it.invalidate() }
        return nextEpoch
    }

    /**
     * Binds a projection or pending callback to the current [timelineEpoch].
     * If a discontinuity occurs before it executes, [onInvalidated] is invoked and
     * [EpochBoundTask.runIfCurrent] returns false.
     */
    fun bindToCurrentEpoch(onInvalidated: (() -> Unit)? = null): EpochBoundTask {
        synchronized(lock) {
            val task = EpochBoundTask(
                epoch = _snapshot.value.timelineEpoch,
                tracker = this,
                onInvalidated = onInvalidated
            )
            boundTasks.add(task)
            return task
        }
    }
}
