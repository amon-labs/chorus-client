import Foundation
import OSLog
import Synchronization

nonisolated enum ClientObservability {
    static let signposter = OSSignposter(subsystem: "love.amon.Chorus", category: "Operations")

    private static let playback = Logger(subsystem: "love.amon.Chorus", category: "Playback")
    private static let resources = Logger(subsystem: "love.amon.Chorus", category: "Resources")
    private static let application = Logger(subsystem: "love.amon.Chorus", category: "Application")
    private static let logs = ClientLogPipeline { record in write(record) }

    static var logStatistics: ClientLogPipeline.Statistics { logs.statistics }

    static func record(_ event: ClientLogEvent) {
        logs.record(event)
    }

    private static func write(_ record: ClientLogRecord) {
        let destination: (Logger, OSLogType, String) = switch record.event {
        case .applicationStarted: (application, .info, "Application started")
        case .metricKitRegistered: (application, .info, "MetricKit subscriber registered")
        case .metricPayloads(let count): (application, .info, "MetricKit delivered \(count) metric payload(s)")
        case .diagnosticPayloads(let count): (application, .info, "MetricKit delivered \(count) diagnostic payload(s)")
        case .accountStoreOpened: (application, .info, "Account store opened")
        case .accountStoreOpenCancelled: (application, .info, "Account store open cancelled")
        case .accountStoreOpenFailed: (application, .error, "Account store open failed")
        case .accountTransitionCompleted: (application, .info, "Account transition completed")
        case .accountTransitionCancelled: (application, .info, "Account transition cancelled")
        case .accountTransitionFailed: (application, .error, "Account transition failed")
        case .accountScopeEnded: (application, .info, "Account scope ended")
        case .playbackResourcePrepared: (playback, .info, "Playback resource prepared")
        case .playbackResourcePreparationFailed: (playback, .error, "Playback resource preparation failed")
        case .playbackStarted: (playback, .info, "Playback started; awaiting first valid render proxy anchor")
        case .playbackStartFailed: (playback, .error, "Playback start failed")
        case .seekScheduled: (playback, .info, "Seek scheduled")
        case .playbackEnded: (playback, .info, "Playback render proxy reached end of scheduled media")
        case .audioSessionInterrupted: (playback, .info, "Audio session interrupted")
        case .firstRenderOutcome(let outcome): (playback, .info, "Playback first render proxy result: \(outcome.rawValue)")
        case .outputRecoveryCompleted(let finished): (playback, .info, "Output recovery completed; finished: \(finished)")
        case .renditionRequestCancelledBeforePreparation: (resources, .info, "Rendition request cancelled before preparation")
        case .renditionRequestRejectedBeforePreparation: (resources, .error, "Rendition request rejected before preparation")
        case .renditionRequestJoinedTransfer: (resources, .debug, "Rendition request joined in-flight transfer")
        case .renditionCacheHit: (resources, .info, "Rendition cache hit; integrity verified")
        case .renditionCacheIntegrityFailed: (resources, .default, "Rendition cache entry failed integrity check")
        case .renditionCacheMiss: (resources, .info, "Rendition cache miss; transfer started")
        case .renditionTransferCompleted: (resources, .info, "Rendition network transfer completed")
        case .renditionIntegrityFailed: (resources, .error, "Rendition integrity validation failed")
        case .renditionIntegrityVerified: (resources, .info, "Rendition transfer integrity verified")
        case .renditionRequestCompleted: (resources, .info, "Rendition resource request completed")
        case .renditionRequestCancelled: (resources, .info, "Rendition resource request cancelled")
        case .renditionRequestFailed: (resources, .error, "Rendition resource request failed")
        }
        let (logger, level, message) = destination
        // All message text and fields come from the closed event vocabulary.
        logger.log(level: level, "\(message, privacy: .public) occurred_at=\(record.occurredAt.timeIntervalSince1970, privacy: .public)")
    }
}

/// Closed vocabulary of ordinary diagnostics. Associated values are bounded,
/// public scalar data captured when the event occurs.
nonisolated enum ClientLogEvent: Sendable, Equatable {
    enum FirstRenderOutcome: String, Sendable {
        case superseded
        case failed
        case paused
        case seekSuperseded = "seek superseded request"
        case cancelled
        case completed = "completed before first anchor"
        case anchorObserved = "first render proxy anchor observed"
        case outputChanged = "output changed"
    }

    case applicationStarted
    case metricKitRegistered
    case metricPayloads(Int)
    case diagnosticPayloads(Int)
    case accountStoreOpened
    case accountStoreOpenCancelled
    case accountStoreOpenFailed
    case accountTransitionCompleted
    case accountTransitionCancelled
    case accountTransitionFailed
    case accountScopeEnded
    case playbackResourcePrepared
    case playbackResourcePreparationFailed
    case playbackStarted
    case playbackStartFailed
    case seekScheduled
    case playbackEnded
    case audioSessionInterrupted
    case firstRenderOutcome(FirstRenderOutcome)
    case outputRecoveryCompleted(finished: Bool)
    case renditionRequestCancelledBeforePreparation
    case renditionRequestRejectedBeforePreparation
    case renditionRequestJoinedTransfer
    case renditionCacheHit
    case renditionCacheIntegrityFailed
    case renditionCacheMiss
    case renditionTransferCompleted
    case renditionIntegrityFailed
    case renditionIntegrityVerified
    case renditionRequestCompleted
    case renditionRequestCancelled
    case renditionRequestFailed
}

nonisolated struct ClientLogRecord: Sendable {
    let event: ClientLogEvent
    let occurredAt: Date
}

/// One process-owned mailbox and one consumer. The producer submits a small
/// value synchronously without awaiting, formatting, or calling the sink.
nonisolated final class ClientLogPipeline: Sendable {
    struct Statistics: Sendable, Equatable {
        let dropped: UInt64
        let sinkFailures: UInt64
    }

    private final class Counters: Sendable {
        let dropped = Atomic<UInt64>(0)
        let sinkFailures = Atomic<UInt64>(0)
    }

    private let continuation: AsyncStream<ClientLogRecord>.Continuation
    private let counters = Counters()

    init(sink: @escaping @Sendable (ClientLogRecord) async throws -> Void) {
        let (stream, continuation) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingOldest(256))
        self.continuation = continuation
        let counters = counters
        Task.detached(priority: .utility) {
            for await record in stream {
                do {
                    try await sink(record)
                } catch {
                    counters.sinkFailures.wrappingAdd(1, ordering: .relaxed)
                }
            }
        }
    }

    deinit { continuation.finish() }

    var statistics: Statistics {
        Statistics(dropped: counters.dropped.load(ordering: .relaxed),
                   sinkFailures: counters.sinkFailures.load(ordering: .relaxed))
    }

    func record(_ event: ClientLogEvent) {
        switch continuation.yield(ClientLogRecord(event: event, occurredAt: Date())) {
        case .enqueued: break
        case .dropped, .terminated:
            counters.dropped.wrappingAdd(1, ordering: .relaxed)
        @unknown default:
            counters.dropped.wrappingAdd(1, ordering: .relaxed)
        }
    }
}

#if canImport(MetricKit)
import MetricKit

/// Receives on-device diagnostics for the process lifetime. Reports stay on device;
/// this subscriber deliberately neither persists nor uploads report payloads.
@available(iOS 13.0, macOS 12.0, *)
@MainActor
final class MetricKitLifecycle: NSObject, MXMetricManagerSubscriber {
    static let shared = MetricKitLifecycle()
    private var registered = false

    private override init() { super.init() }

    func start() {
        guard !registered else { return }
        registered = true
        MXMetricManager.shared.add(self)
        ClientObservability.record(.metricKitRegistered)
    }

    nonisolated func didReceive(_ payloads: [MXMetricPayload]) {
        // Do not log payload contents: they can contain detailed device diagnostics.
        ClientObservability.record(.metricPayloads(payloads.count))
    }

    nonisolated func didReceive(_ payloads: [MXDiagnosticPayload]) {
        // Keep diagnostic bodies on device and out of logs.
        ClientObservability.record(.diagnosticPayloads(payloads.count))
    }
}
#endif
