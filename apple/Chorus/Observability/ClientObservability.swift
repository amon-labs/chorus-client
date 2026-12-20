import Foundation
import OSLog

nonisolated enum ClientObservability {
    static let playback = Logger(subsystem: "love.amon.Chorus", category: "Playback")
    static let resources = Logger(subsystem: "love.amon.Chorus", category: "Resources")
    static let application = Logger(subsystem: "love.amon.Chorus", category: "Application")
    static let signposter = OSSignposter(subsystem: "love.amon.Chorus", category: "Operations")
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
        ClientObservability.application.info("MetricKit subscriber registered")
    }

    nonisolated func didReceive(_ payloads: [MXMetricPayload]) {
        // Do not log payload contents: they can contain detailed device diagnostics.
        ClientObservability.application.info("MetricKit delivered \(payloads.count, privacy: .public) metric payload(s)")
    }

    nonisolated func didReceive(_ payloads: [MXDiagnosticPayload]) {
        // Keep diagnostic bodies on device and out of logs.
        ClientObservability.application.info("MetricKit delivered \(payloads.count, privacy: .public) diagnostic payload(s)")
    }
}
#endif
