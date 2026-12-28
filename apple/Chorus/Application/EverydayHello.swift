import Foundation
import Observation

nonisolated enum HelloDecision: String, Sendable {
    case first, returning, recent, invalidTime, continuing, targeted, duplicate
}

/// One encounter spans all active windows. Only the last departure starts absence.
@MainActor
@Observable
final class EverydayHello {
    static let soundKey = "hello.sound"
    static let timestampKey = "hello.lastSeen"

    private let defaults: UserDefaults
    private let threshold: TimeInterval
    private var active: Set<UUID> = []
    private var pendingTarget = false
    private(set) var owner: UUID?
    let sound = GreetingSound()
    var soundEnabled: Bool { defaults.object(forKey: Self.soundKey) as? Bool ?? true }

    init(defaults: UserDefaults = .standard, threshold: TimeInterval = 30 * 60) {
        self.defaults = defaults
        self.threshold = threshold
    }

    @discardableResult
    func enter(_ scene: UUID, continuing: Bool, now: Date = .now) -> HelloDecision {
        let firstWindow = active.isEmpty
        guard active.insert(scene).inserted, firstWindow else { return .duplicate }
        let previous = defaults.object(forKey: Self.timestampKey)
        // Checkpoint even a suppressed entry in case the process dies before departure.
        checkpoint(now)
        let decision: HelloDecision
        if pendingTarget {
            decision = .targeted
        } else if continuing {
            decision = .continuing
        } else if !now.timeIntervalSince1970.isFinite || now.timeIntervalSince1970 <= 0 {
            decision = .invalidTime
        } else if previous == nil {
            decision = .first
        } else if let date = previous as? Date, date.timeIntervalSince1970 > 0,
                  date.timeIntervalSince1970.isFinite, date <= now {
            decision = now.timeIntervalSince(date) >= threshold ? .returning : .recent
        } else {
            decision = .invalidTime
        }
        pendingTarget = false
        ClientObservability.record(.hello(decision))
        if decision == .first || decision == .returning { owner = scene }
        return decision
    }

    func leave(_ scene: UUID, now: Date = .now) {
        guard active.remove(scene) != nil else { return }
        if owner == scene { dismiss() }
        if active.isEmpty { checkpoint(now) }
    }

    func targetedEntry() {
        pendingTarget = active.isEmpty
        dismiss()
        if !pendingTarget { ClientObservability.record(.hello(.targeted)) }
    }

    func dismiss() {
        owner = nil
        sound.stop()
    }

    private func checkpoint(_ date: Date) {
        if date.timeIntervalSince1970.isFinite, date.timeIntervalSince1970 > 0 {
            defaults.set(date, forKey: Self.timestampKey)
        }
    }
}
