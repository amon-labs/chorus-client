package love.amon.chorus.musictime

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTimeTest {
    @Test
    fun constantTempoAndMeterRoundTripMapping() {
        val timeline = MusicalTimeline(
            recordingId = "pulse-120",
            tempoSegments = listOf(TempoSegment(startPositionMs = 0L, bpm = 120.0)),
            meterSegments = listOf(MeterSegment(startBar = 1, beatsPerBar = 4)),
            sectionMarkers = listOf(
                SectionMarker("Intro", startBar = 1),
                SectionMarker("Chorus", startBar = 3)
            )
        )

        // 120 BPM = 500ms per beat, 2000ms per 4/4 bar
        val start = MusicTimeMapper.mediaPositionToCoordinate(timeline, 0L)
        assertEquals(1, start.bar)
        assertEquals(1, start.beat)
        assertEquals("Intro", start.sectionName)

        val bar2Beat3 = MusicTimeMapper.mediaPositionToCoordinate(timeline, 3_000L)
        assertEquals(2, bar2Beat3.bar)
        assertEquals(3, bar2Beat3.beat)
        assertEquals("Intro", bar2Beat3.sectionName)

        val bar3Beat1 = MusicTimeMapper.mediaPositionToCoordinate(timeline, 4_000L)
        assertEquals(3, bar3Beat1.bar)
        assertEquals(1, bar3Beat1.beat)
        assertEquals("Chorus", bar3Beat1.sectionName)

        assertEquals(4_000L, MusicTimeMapper.coordinateToMediaPositionMs(timeline, bar = 3, beat = 1))
        assertEquals(
            3_250L,
            MusicTimeMapper.coordinateToMediaPositionMs(timeline, bar = 2, beat = 3, beatFraction = 0.5)
        )
    }

    @Test
    fun multiSegmentTempoAndMeterMappingIsDeterministic() {
        // Bars 1-2: 4/4 @ 120 BPM => 8 beats = 4000ms
        // Bar 3+: 3/4 @ 60 BPM => 1000ms per beat, 3000ms per bar
        val timeline = MusicalTimeline(
            recordingId = "multi-segment",
            tempoSegments = listOf(
                TempoSegment(startPositionMs = 0L, bpm = 120.0),
                TempoSegment(startPositionMs = 4_000L, bpm = 60.0)
            ),
            meterSegments = listOf(
                MeterSegment(startBar = 1, beatsPerBar = 4),
                MeterSegment(startBar = 3, beatsPerBar = 3)
            )
        )

        val bar3Beat2 = MusicTimeMapper.mediaPositionToCoordinate(timeline, 5_000L)
        assertEquals(3, bar3Beat2.bar)
        assertEquals(2, bar3Beat2.beat)
        assertEquals(60.0, bar3Beat2.bpm, 0.001)
        assertEquals(3, bar3Beat2.beatsPerBar)

        val bar4Beat1 = MusicTimeMapper.mediaPositionToCoordinate(timeline, 7_000L)
        assertEquals(4, bar4Beat1.bar)
        assertEquals(1, bar4Beat1.beat)
        assertEquals(7_000L, MusicTimeMapper.coordinateToMediaPositionMs(timeline, bar = 4, beat = 1))
    }

    @Test
    fun requestedConfirmedAndEstimatedPositionsRemainDistinctAndSpeedDoesNotMutateTimeline() {
        var nowNanos = 10_000_000_000L
        val tracker = MusicTimeTracker(monotonicNanosClock = { nowNanos })
        val timeline = MusicalTimeline(
            recordingId = "pulse-120",
            tempoSegments = listOf(TempoSegment(startPositionMs = 0L, bpm = 120.0)),
            meterSegments = listOf(MeterSegment(startBar = 1, beatsPerBar = 4))
        )

        tracker.syncFromEngine(
            confirmedPositionMs = 1_000L,
            isPlaying = true,
            playbackSpeed = 1.5f,
            durationMs = 8_000L,
            timeline = timeline
        )

        // Advance host monotonic clock by 1000ms -> estimated UI position advances by 1500ms at 1.5x
        nowNanos += 1_000_000_000L
        val snapshot = tracker.snapshot.value
        assertEquals(1_000L, snapshot.confirmedPositionMs)
        assertNull(snapshot.requestedPositionMs)
        assertEquals(2_500L, snapshot.estimateUiPositionMs(nowNanos))
        // Original timeline tempo remains 120 BPM (unmutated by playback speed)
        assertEquals(120.0, timeline.tempoSegments.first().bpm, 0.001)
        assertEquals(120.0, snapshot.estimateUiCoordinate(nowNanos)?.bpm ?: 0.0, 0.001)

        // Record pending seek request without changing confirmedPositionMs
        tracker.recordSeekRequest(5_000L)
        assertEquals(5_000L, tracker.snapshot.value.requestedPositionMs)
        assertEquals(1_000L, tracker.snapshot.value.confirmedPositionMs)

        // While paused, estimated UI position stays at confirmedPositionMs
        tracker.syncFromEngine(
            confirmedPositionMs = 5_000L,
            isPlaying = false,
            playbackSpeed = 1.5f,
            durationMs = 8_000L,
            clearPendingRequest = true
        )
        nowNanos += 2_000_000_000L
        assertNull(tracker.snapshot.value.requestedPositionMs)
        assertEquals(5_000L, tracker.snapshot.value.estimateUiPositionMs(nowNanos))
    }

    @Test
    fun discontinuityInvalidatesEpochBoundTasksAndClearsStaleRequests() {
        var nowNanos = 1_000_000_000L
        val tracker = MusicTimeTracker(monotonicNanosClock = { nowNanos })
        var invalidatedCount = 0
        var executedCount = 0

        val taskEpoch0 = tracker.bindToCurrentEpoch(onInvalidated = { invalidatedCount++ })
        assertTrue(taskEpoch0.isCurrent())
        assertTrue(taskEpoch0.runIfCurrent { executedCount++ })
        assertEquals(1, executedCount)

        tracker.recordSeekRequest(4_000L)
        val nextEpoch = tracker.invalidateEpoch(
            reason = EpochInvalidationReason.SEEK,
            confirmedPositionMs = 4_000L,
            isPlaying = true,
            playbackSpeed = 1.0f,
            durationMs = 8_000L
        )

        assertEquals(1L, nextEpoch)
        assertEquals(1, invalidatedCount)
        assertFalse(taskEpoch0.isCurrent())
        assertFalse(taskEpoch0.runIfCurrent { executedCount++ })
        assertEquals(1, executedCount)
        assertNull(tracker.snapshot.value.requestedPositionMs)
        assertEquals(EpochInvalidationReason.SEEK, tracker.snapshot.value.lastInvalidationReason)
    }

    @Test
    fun mapperPreservesMonotonicityAndRoundTripAcrossGeneratedTimelines() {
        val random = Random(seed = 20261219L)
        repeat(200) { index ->
            val segmentCount = random.nextInt(1, 5)
            val tempoSegments = mutableListOf<TempoSegment>()
            var positionMs = 0L
            repeat(segmentCount) { segIdx ->
                val bpm = random.nextInt(40, 221).toDouble()
                tempoSegments += TempoSegment(startPositionMs = positionMs, bpm = bpm)
                if (segIdx < segmentCount - 1) {
                    positionMs += random.nextLong(2_000L, 12_000L)
                }
            }
            val meterSegments = mutableListOf(MeterSegment(startBar = 1, beatsPerBar = random.nextInt(2, 8)))
            if (random.nextBoolean()) {
                meterSegments += MeterSegment(startBar = random.nextInt(2, 10), beatsPerBar = random.nextInt(2, 8))
            }

            val timeline = MusicalTimeline(
                recordingId = "generated-$index",
                tempoSegments = tempoSegments,
                meterSegments = meterSegments
            )

            val samplePositions = List(8) { random.nextLong(0L, 30_000L) }.sorted()
            var previousCoord: MusicalCoordinate? = null
            for (sampleMs in samplePositions) {
                val coord = MusicTimeMapper.mediaPositionToCoordinate(timeline, sampleMs)
                if (previousCoord != null) {
                    val isNonDecreasing = coord.bar > previousCoord.bar ||
                        (coord.bar == previousCoord.bar && coord.beat > previousCoord.beat) ||
                        (
                            coord.bar == previousCoord.bar &&
                                coord.beat == previousCoord.beat &&
                                coord.beatFraction >= previousCoord.beatFraction - 1e-6
                            )
                    assertTrue(
                        "Coordinate regressed on timeline $index at ${sampleMs}ms: $previousCoord -> $coord",
                        isNonDecreasing
                    )
                }
                val roundTripMs = MusicTimeMapper.coordinateToMediaPositionMs(
                    timeline = timeline,
                    bar = coord.bar,
                    beat = coord.beat,
                    beatFraction = coord.beatFraction
                )
                assertTrue(
                    "Round-trip drift too large on timeline $index: input=${sampleMs}ms output=${roundTripMs}ms",
                    abs(roundTripMs - sampleMs) <= 2L
                )
                previousCoord = coord
            }
        }
    }
}
