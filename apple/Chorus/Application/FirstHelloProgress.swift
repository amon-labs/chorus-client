import Foundation
import Observation

/// Tracks only the local invitation. Other setup capabilities own their own facts.
@MainActor @Observable
final class FirstHelloProgress {
    private static let key = "firstHello.completed"
    private let defaults: UserDefaults
    private(set) var owner: UUID?
    private(set) var completed: Bool

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        completed = defaults.object(forKey: Self.key) as? Bool
            ?? (defaults.object(forKey: EverydayHello.timestampKey) != nil)
        defaults.set(completed, forKey: Self.key)
    }

    func activate(_ scene: UUID, signedIn: Bool) {
        if !completed && !signedIn { present(scene) }
    }

    func present(_ scene: UUID) {
        if owner == nil { owner = scene }
    }

    func dismiss(_ scene: UUID, complete: Bool) {
        guard owner == scene else { return }
        if complete {
            completed = true
            defaults.set(true, forKey: Self.key)
        }
        owner = nil
    }
}
