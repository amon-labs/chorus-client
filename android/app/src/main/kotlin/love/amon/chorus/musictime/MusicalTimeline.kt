package love.amon.chorus.musictime

import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Immutable tempo segment in media time (independent of client playback speed).
 * Changing playback speed NEVER mutates [TempoSegment] or [MusicalTimeline].
 */
data class TempoSegment(val startPositionMs: Long, val bpm: Double) {
    init {
        require(startPositionMs >= 0L) { "startPositionMs must be >= 0" }
        require(bpm > 0.0 && bpm.isFinite()) { "bpm must be positive and finite" }
    }
}

/**
 * Immutable meter segment starting at a 1-indexed [startBar].
 */
data class MeterSegment(val startBar: Int, val beatsPerBar: Int, val beatUnit: Int = 4) {
    init {
        require(startBar >= 1) { "startBar must be >= 1" }
        require(beatsPerBar >= 1) { "beatsPerBar must be >= 1" }
        require(beatUnit >= 1) { "beatUnit must be >= 1" }
    }
}

/**
 * Structural anchor marker on a 1-indexed bar boundary.
 */
data class SectionMarker(val name: String, val startBar: Int) {
    init {
        require(name.isNotBlank()) { "section name must not be blank" }
        require(startBar >= 1) { "startBar must be >= 1" }
    }
}

/**
 * Minimal, immutable Musical Layers projection input for a Recording.
 *
 * Captures Tempo, Meter, and Structure anchors in recording media time without
 * committing to a premature schema or empty analysis engine.
 */
data class MusicalTimeline(
    val recordingId: String,
    val tempoSegments: List<TempoSegment>,
    val meterSegments: List<MeterSegment> = listOf(MeterSegment(startBar = 1, beatsPerBar = 4)),
    val sectionMarkers: List<SectionMarker> = emptyList()
) {
    init {
        require(recordingId.isNotBlank()) { "recordingId must not be blank" }
        require(tempoSegments.isNotEmpty()) { "tempoSegments must not be empty" }
        require(tempoSegments.first().startPositionMs == 0L) {
            "First tempo segment must start at 0ms"
        }
        require(tempoSegments.zipWithNext().all { (a, b) -> b.startPositionMs > a.startPositionMs }) {
            "tempoSegments must be strictly increasing by startPositionMs"
        }
        require(meterSegments.isNotEmpty()) { "meterSegments must not be empty" }
        require(meterSegments.first().startBar == 1) { "First meter segment must start at bar 1" }
        require(meterSegments.zipWithNext().all { (a, b) -> b.startBar > a.startBar }) {
            "meterSegments must be strictly increasing by startBar"
        }
    }
}

/**
 * 1-indexed musical coordinate derived from media position and [MusicalTimeline].
 */
data class MusicalCoordinate(
    val bar: Int,
    val beat: Int,
    val beatFraction: Double,
    val totalBeats: Double,
    val bpm: Double,
    val beatsPerBar: Int,
    val sectionName: String?
) {
    fun formatBarBeat(): String = "$bar:$beat"
}

/**
 * Pure, deterministic mapper between recording media position (ms) and [MusicalCoordinate].
 */
object MusicTimeMapper {
    fun mediaPositionToCoordinate(timeline: MusicalTimeline, positionMs: Long): MusicalCoordinate {
        val clampedMs = positionMs.coerceAtLeast(0L)
        var accumulatedBeats = 0.0
        var activeBpm = timeline.tempoSegments.first().bpm

        for (index in timeline.tempoSegments.indices) {
            val segment = timeline.tempoSegments[index]
            val nextStartMs = timeline.tempoSegments.getOrNull(index + 1)?.startPositionMs
            if (nextStartMs == null || clampedMs < nextStartMs) {
                val deltaMs = clampedMs - segment.startPositionMs
                accumulatedBeats += (deltaMs / 60_000.0) * segment.bpm
                activeBpm = segment.bpm
                break
            } else {
                val segmentDurationMs = nextStartMs - segment.startPositionMs
                accumulatedBeats += (segmentDurationMs / 60_000.0) * segment.bpm
            }
        }

        val (bar, beat, beatFraction, beatsPerBar) = totalBeatsToBarBeat(
            meterSegments = timeline.meterSegments,
            totalBeats = accumulatedBeats
        )
        val sectionName = timeline.sectionMarkers
            .lastOrNull { it.startBar <= bar }
            ?.name

        return MusicalCoordinate(
            bar = bar,
            beat = beat,
            beatFraction = beatFraction,
            totalBeats = accumulatedBeats,
            bpm = activeBpm,
            beatsPerBar = beatsPerBar,
            sectionName = sectionName
        )
    }

    fun coordinateToMediaPositionMs(timeline: MusicalTimeline, bar: Int, beat: Int, beatFraction: Double = 0.0): Long {
        require(bar >= 1) { "bar must be >= 1" }
        require(beat >= 1) { "beat must be >= 1" }
        require(beatFraction in 0.0..<1.0) { "beatFraction must be in [0.0, 1.0)" }

        val targetTotalBeats = barBeatToTotalBeats(
            meterSegments = timeline.meterSegments,
            targetBar = bar,
            targetBeat = beat,
            beatFraction = beatFraction
        )

        var remainingBeats = targetTotalBeats
        for (index in timeline.tempoSegments.indices) {
            val segment = timeline.tempoSegments[index]
            val nextStartMs = timeline.tempoSegments.getOrNull(index + 1)?.startPositionMs
            if (nextStartMs == null) {
                val offsetMs = (remainingBeats / segment.bpm) * 60_000.0
                return (segment.startPositionMs + offsetMs).roundToLong()
            }
            val segmentDurationMs = nextStartMs - segment.startPositionMs
            val segmentBeats = (segmentDurationMs / 60_000.0) * segment.bpm
            if (remainingBeats < segmentBeats) {
                val offsetMs = (remainingBeats / segment.bpm) * 60_000.0
                return (segment.startPositionMs + offsetMs).roundToLong()
            }
            remainingBeats -= segmentBeats
        }
        return 0L
    }

    private data class BarBeatResult(val bar: Int, val beat: Int, val beatFraction: Double, val beatsPerBar: Int)

    private fun totalBeatsToBarBeat(meterSegments: List<MeterSegment>, totalBeats: Double): BarBeatResult {
        var remainingBeats = totalBeats.coerceAtLeast(0.0)
        for (index in meterSegments.indices) {
            val segment = meterSegments[index]
            val nextStartBar = meterSegments.getOrNull(index + 1)?.startBar
            if (nextStartBar == null) {
                val wholeBars = floor(remainingBeats / segment.beatsPerBar).toInt()
                val beatsIntoBar = remainingBeats - (wholeBars * segment.beatsPerBar)
                val beatIndex = floor(beatsIntoBar).toInt().coerceIn(0, segment.beatsPerBar - 1)
                val fraction = (beatsIntoBar - beatIndex).coerceIn(0.0, 0.999999)
                return BarBeatResult(
                    bar = segment.startBar + wholeBars,
                    beat = beatIndex + 1,
                    beatFraction = fraction,
                    beatsPerBar = segment.beatsPerBar
                )
            }
            val barsInSegment = nextStartBar - segment.startBar
            val beatsInSegment = (barsInSegment * segment.beatsPerBar).toDouble()
            if (remainingBeats < beatsInSegment) {
                val wholeBars = floor(remainingBeats / segment.beatsPerBar).toInt()
                val beatsIntoBar = remainingBeats - (wholeBars * segment.beatsPerBar)
                val beatIndex = floor(beatsIntoBar).toInt().coerceIn(0, segment.beatsPerBar - 1)
                val fraction = (beatsIntoBar - beatIndex).coerceIn(0.0, 0.999999)
                return BarBeatResult(
                    bar = segment.startBar + wholeBars,
                    beat = beatIndex + 1,
                    beatFraction = fraction,
                    beatsPerBar = segment.beatsPerBar
                )
            }
            remainingBeats -= beatsInSegment
        }
        val first = meterSegments.first()
        return BarBeatResult(bar = 1, beat = 1, beatFraction = 0.0, beatsPerBar = first.beatsPerBar)
    }

    private fun barBeatToTotalBeats(
        meterSegments: List<MeterSegment>,
        targetBar: Int,
        targetBeat: Int,
        beatFraction: Double
    ): Double {
        var totalBeats = 0.0
        for (index in meterSegments.indices) {
            val segment = meterSegments[index]
            val nextStartBar = meterSegments.getOrNull(index + 1)?.startBar
            if (nextStartBar == null || targetBar < nextStartBar) {
                require(targetBeat <= segment.beatsPerBar) {
                    "beat $targetBeat exceeds beatsPerBar ${segment.beatsPerBar} at bar $targetBar"
                }
                val barsElapsed = targetBar - segment.startBar
                totalBeats += (barsElapsed * segment.beatsPerBar) + (targetBeat - 1) + beatFraction
                return totalBeats
            }
            val barsInSegment = nextStartBar - segment.startBar
            totalBeats += barsInSegment * segment.beatsPerBar
        }
        return totalBeats
    }
}
