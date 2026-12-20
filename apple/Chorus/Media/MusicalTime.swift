import Foundation

/// Identifies one continuous mapping between media and render time.
nonisolated struct TimelineEpoch: Equatable, Sendable {
    private let id = UUID()
}

/// A render observation. This is upstream of acoustic output.
nonisolated struct RenderAnchor: Sendable {
    let epoch: TimelineEpoch
    let mediaSeconds: TimeInterval
    let hostTime: UInt64
    let playerSampleTime: Int64
}
