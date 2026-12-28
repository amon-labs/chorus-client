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
        let destination: (Logger, String) = switch record.event {
        case .hello(let decision): (application, "Everyday Hello: \(decision.rawValue)")
        case .helloSoundStarted: (application, "Everyday Hello: Gather started")
        case .applicationStarted: (application, "Application started")
        case .metricKitRegistered: (application, "MetricKit subscriber registered")
        case .metricPayloads(let count): (application, "MetricKit delivered \(count) metric payload(s)")
        case .diagnosticPayloads(let count): (application, "MetricKit delivered \(count) diagnostic payload(s)")
        case .accountStoreOpened: (application, "Account store opened")
        case .accountStoreOpenCancelled: (application, "Account store open cancelled")
        case .accountStoreOpenFailed: (application, "Account store open failed")
        case .accountTransitionCompleted: (application, "Account transition completed")
        case .accountTransitionCancelled: (application, "Account transition cancelled")
        case .accountTransitionFailed: (application, "Account transition failed")
        case .accountScopeEnded: (application, "Account scope ended")
        case .playbackResourcePrepared: (playback, "Playback resource prepared")
        case .playbackResourcePreparationFailed: (playback, "Playback resource preparation failed")
        case .playbackStarted: (playback, "Playback started; awaiting first valid render proxy anchor")
        case .playbackStartFailed: (playback, "Playback start failed")
        case .seekScheduled: (playback, "Seek scheduled")
        case .playbackEnded: (playback, "Playback render proxy reached end of scheduled media")
        case .audioSessionInterrupted: (playback, "Audio session interrupted")
        case .firstRenderOutcome(let outcome): (playback, "Playback first render proxy result: \(outcome.rawValue)")
        case .outputRecoveryCompleted(let finished): (playback, "Output recovery completed; finished: \(finished)")
        case .renditionRequestCancelledBeforePreparation: (resources, "Rendition request cancelled before preparation")
        case .renditionRequestRejectedBeforePreparation: (resources, "Rendition request rejected before preparation")
        case .renditionRequestJoinedTransfer: (resources, "Rendition request joined in-flight transfer")
        case .renditionCacheHit: (resources, "Rendition cache hit; integrity verified")
        case .renditionCacheIntegrityFailed: (resources, "Rendition cache entry failed integrity check")
        case .renditionCacheMiss: (resources, "Rendition cache miss; transfer started")
        case .renditionTransferCompleted: (resources, "Rendition network transfer completed")
        case .renditionIntegrityFailed: (resources, "Rendition integrity validation failed")
        case .renditionIntegrityVerified: (resources, "Rendition transfer integrity verified")
        case .renditionRequestCompleted: (resources, "Rendition resource request completed")
        case .renditionRequestCancelled: (resources, "Rendition resource request cancelled")
        case .renditionRequestFailed: (resources, "Rendition resource request failed")
        }
        let (logger, message) = destination
        // All message text and fields come from the closed event vocabulary.
        logger.log(level: record.event.severity.osLogType, "\(message, privacy: .public) occurred_at=\(record.occurredAt.timeIntervalSince1970, privacy: .public)")
    }
}

nonisolated enum ClientLogSeverity: Sendable {
    case debug, info, notice, error

    var osLogType: OSLogType {
        switch self {
        case .debug: .debug
        case .info: .info
        case .notice: .default
        case .error: .error
        }
    }

    var mayUseReserve: Bool { self == .notice || self == .error }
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

    case hello(HelloDecision)
    case helloSoundStarted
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

    var severity: ClientLogSeverity {
        switch self {
        case .renditionRequestJoinedTransfer:
            .debug
        case .renditionCacheIntegrityFailed:
            .notice
        case .accountStoreOpenFailed, .accountTransitionFailed, .playbackResourcePreparationFailed,
             .playbackStartFailed, .renditionRequestRejectedBeforePreparation, .renditionIntegrityFailed,
             .renditionRequestFailed:
            .error
        case .hello, .helloSoundStarted, .applicationStarted, .metricKitRegistered, .metricPayloads, .diagnosticPayloads,
             .accountStoreOpened, .accountStoreOpenCancelled, .accountTransitionCompleted,
             .accountTransitionCancelled, .accountScopeEnded, .playbackResourcePrepared, .playbackStarted,
             .seekScheduled, .playbackEnded, .audioSessionInterrupted, .firstRenderOutcome,
             .outputRecoveryCompleted, .renditionRequestCancelledBeforePreparation, .renditionCacheHit,
             .renditionCacheMiss, .renditionTransferCompleted, .renditionIntegrityVerified,
             .renditionRequestCompleted, .renditionRequestCancelled:
            .info
        }
    }
}

nonisolated struct ClientLogRecord: Sendable {
    let event: ClientLogEvent
    let occurredAt: Date
}

/// One process-owned mailbox and one consumer. The producer submits a small
/// value synchronously without awaiting, formatting, or calling the sink.
nonisolated final class ClientLogPipeline: Sendable {
    private static let capacity = 256
    private static let reservedForNoticeAndError = 32

    struct Drops: Sendable, Equatable {
        var debug: UInt64 = 0
        var info: UInt64 = 0
        var notice: UInt64 = 0
        var error: UInt64 = 0
    }

    struct Statistics: Sendable, Equatable {
        let capacity = ClientLogPipeline.capacity
        let reservedForNoticeAndError = ClientLogPipeline.reservedForNoticeAndError
        // Pending reservations include producers about to yield and exclude the in-flight sink call.
        var pending = 0
        var dropped = Drops()
        // A successful call to the sink does not attest to downstream retention.
        var sinkWritesReturned: UInt64 = 0
        var sinkFailures: UInt64 = 0
    }

    private final class Counters: Sendable {
        let pending = Atomic<Int>(0)
        let droppedDebug = Atomic<UInt64>(0)
        let droppedInfo = Atomic<UInt64>(0)
        let droppedNotice = Atomic<UInt64>(0)
        let droppedError = Atomic<UInt64>(0)
        let sinkWritesReturned = Atomic<UInt64>(0)
        let sinkFailures = Atomic<UInt64>(0)

        func reserve(limit: Int) -> Bool {
            var current = pending.load(ordering: .relaxed)
            while current < limit {
                let (exchanged, original) = pending.compareExchange(
                    expected: current, desired: current + 1, ordering: .relaxed
                )
                if exchanged { return true }
                current = original
            }
            return false
        }

        func drop(_ severity: ClientLogSeverity) {
            switch severity {
            case .debug: droppedDebug.wrappingAdd(1, ordering: .relaxed)
            case .info: droppedInfo.wrappingAdd(1, ordering: .relaxed)
            case .notice: droppedNotice.wrappingAdd(1, ordering: .relaxed)
            case .error: droppedError.wrappingAdd(1, ordering: .relaxed)
            }
        }
    }

    private let continuation: AsyncStream<ClientLogRecord>.Continuation
    private let counters = Counters()

    init(sink: @escaping @Sendable (ClientLogRecord) async throws -> Void) {
        let (stream, continuation) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingOldest(Self.capacity))
        self.continuation = continuation
        let counters = counters
        Task.detached(priority: .utility) {
            for await record in stream {
                counters.pending.wrappingSubtract(1, ordering: .relaxed)
                do {
                    try await sink(record)
                    counters.sinkWritesReturned.wrappingAdd(1, ordering: .relaxed)
                } catch {
                    counters.sinkFailures.wrappingAdd(1, ordering: .relaxed)
                }
            }
        }
    }

    deinit { continuation.finish() }

    var statistics: Statistics {
        Statistics(
            pending: counters.pending.load(ordering: .relaxed),
            dropped: Drops(
                debug: counters.droppedDebug.load(ordering: .relaxed),
                info: counters.droppedInfo.load(ordering: .relaxed),
                notice: counters.droppedNotice.load(ordering: .relaxed),
                error: counters.droppedError.load(ordering: .relaxed)
            ),
            sinkWritesReturned: counters.sinkWritesReturned.load(ordering: .relaxed),
            sinkFailures: counters.sinkFailures.load(ordering: .relaxed)
        )
    }

    func record(_ event: ClientLogEvent) {
        let record = ClientLogRecord(event: event, occurredAt: Date())
        let severity = event.severity
        let limit = severity.mayUseReserve ? Self.capacity : Self.capacity - Self.reservedForNoticeAndError
        guard counters.reserve(limit: limit) else {
            counters.drop(severity)
            return
        }
        // Reserve before yield so the consumer can account for dequeue as soon
        // as it receives a record. Roll back if the stream rejects admission.
        switch continuation.yield(record) {
        case .enqueued:
            return
        case .dropped, .terminated:
            break
        @unknown default:
            break
        }
        counters.pending.wrappingSubtract(1, ordering: .relaxed)
        counters.drop(severity)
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
