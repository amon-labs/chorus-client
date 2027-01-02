package love.amon.chorus.media

import love.amon.chorus.musictime.MeterSegment
import love.amon.chorus.musictime.MusicalTimeline
import love.amon.chorus.musictime.SectionMarker
import love.amon.chorus.musictime.TempoSegment

/**
 * Playable media input bound to an [ExactRenditionIdentity] and optional [MusicalTimeline].
 */
data class PlayableMediaItem(
    val mediaId: String,
    val title: String,
    val subtitle: String,
    val uri: String,
    val identity: ExactRenditionIdentity,
    val durationMs: Long,
    val musicalTimeline: MusicalTimeline? = null
)

/**
 * Deterministic local WAV fixtures bundled in `assets/fixtures/` for playback, cache, and
 * Music Time verification.
 *
 * These are local verification fixtures only — they do not represent remote Relay catalog
 * sync or remote entitlement evidence.
 */
object LocalAudioFixtures {
    const val FIXTURE_SOURCE_ID = "local.fixture.source"

    val rehearsalPulse120 = PlayableMediaItem(
        mediaId = "fixture-pulse-120",
        title = "Rehearsal Pulse (120 BPM · 4/4)",
        subtitle = "Local Legal Fixture · C–G–Am–F",
        uri = "asset:///fixtures/rehearsal_pulse_120bpm_4_4.wav",
        identity = ExactRenditionIdentity(
            source = RenditionSource.LocalFixture(FIXTURE_SOURCE_ID),
            assetId = "rehearsal-pulse-120",
            assetVersion = "1",
            renditionProfile = "pcm16-16khz-mono",
            renditionVersion = "1"
        ),
        durationMs = 8_000L,
        musicalTimeline = MusicalTimeline(
            recordingId = "fixture-pulse-120",
            tempoSegments = listOf(TempoSegment(startPositionMs = 0L, bpm = 120.0)),
            meterSegments = listOf(MeterSegment(startBar = 1, beatsPerBar = 4, beatUnit = 4)),
            sectionMarkers = listOf(
                SectionMarker(name = "Intro", startBar = 1),
                SectionMarker(name = "Chorus", startBar = 3)
            )
        )
    )

    val rehearsalWaltz96 = PlayableMediaItem(
        mediaId = "fixture-waltz-96",
        title = "Rehearsal Waltz (96 BPM · 3/4)",
        subtitle = "Local Legal Fixture · G–D–Em–C",
        uri = "asset:///fixtures/rehearsal_waltz_96bpm_3_4.wav",
        identity = ExactRenditionIdentity(
            source = RenditionSource.LocalFixture(FIXTURE_SOURCE_ID),
            assetId = "rehearsal-waltz-96",
            assetVersion = "1",
            renditionProfile = "pcm16-16khz-mono",
            renditionVersion = "1"
        ),
        durationMs = 7_500L,
        musicalTimeline = MusicalTimeline(
            recordingId = "fixture-waltz-96",
            tempoSegments = listOf(TempoSegment(startPositionMs = 0L, bpm = 96.0)),
            meterSegments = listOf(MeterSegment(startBar = 1, beatsPerBar = 3, beatUnit = 4)),
            sectionMarkers = listOf(
                SectionMarker(name = "Verse", startBar = 1),
                SectionMarker(name = "Bridge", startBar = 3)
            )
        )
    )

    val all: List<PlayableMediaItem> = listOf(rehearsalPulse120, rehearsalWaltz96)
}

/**
 * Shared read-only/registerable lookup from `mediaId` to [PlayableMediaItem] metadata
 * (including [ExactRenditionIdentity] and [MusicalTimeline]).
 *
 * Used by both [ChorusMediaLibraryService] (to resolve and authorize incoming media IDs without
 * blind `localConfiguration` URI pass-through) and [PlaybackCoordinator] (to project Media3
 * [androidx.media3.common.Player] queue items directly without duplicating queue state).
 */
class PlayableMediaCatalog(initialItems: List<PlayableMediaItem> = LocalAudioFixtures.all) {
    private val itemsById = java.util.concurrent.ConcurrentHashMap<String, PlayableMediaItem>().apply {
        initialItems.forEach { put(it.mediaId, it) }
    }

    fun register(items: Iterable<PlayableMediaItem>) {
        items.forEach { itemsById[it.mediaId] = it }
    }

    fun findByMediaId(mediaId: String): PlayableMediaItem? = itemsById[mediaId]

    fun allItems(): List<PlayableMediaItem> = itemsById.values.toList()
}
