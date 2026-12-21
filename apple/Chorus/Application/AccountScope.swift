import CryptoKit
import Foundation
import Observation
import OSLog
import SwiftData

/// One lifetime of an account. Returning to the same identity creates a new scope.
@MainActor
@Observable
final class AccountScope {
    nonisolated struct Identity: Hashable, Sendable {
        let bytes: Data

        init(rawValue: String) {
            bytes = Data(rawValue.utf8)
        }

        var directoryName: String {
            SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        }
    }

    nonisolated enum ActivityState: Equatable, Sendable {
        case idle
        case running
        case ended
    }

    nonisolated enum ActivityError: Error {
        case alreadyRunning
    }

    let identity: Identity
    let resources: RenditionResourceStore
    private(set) var modelContainer: ModelContainer?
    private(set) var activity: ActivityState = .idle

    @ObservationIgnored private var cancelActivity: (@Sendable () -> Void)?

    init(identity: Identity, modelContainer: ModelContainer) {
        self.identity = identity
        self.modelContainer = modelContainer
        resources = RenditionResourceStore(accountDirectory: URL.cachesDirectory
            .appending(path: "Chorus/Accounts", directoryHint: .isDirectory)
            .appending(path: identity.directoryName, directoryHint: .isDirectory))
    }

    private(set) var completionRevision = 0
    @ObservationIgnored private var observers: [UUID: AsyncStream<Int>.Continuation] = [:]

    /// A wake-up hint only. Re-read current state on this scope before applying a change.
    func activityCompletions() -> AsyncStream<Int> {
        let (stream, continuation) = AsyncStream.makeStream(of: Int.self, bufferingPolicy: .bufferingNewest(1))
        guard activity != .ended else {
            continuation.finish()
            return stream
        }
        let id = UUID()
        observers[id] = continuation
        continuation.onTermination = { [weak self] _ in
            Task { @MainActor in self?.observers[id] = nil }
        }
        return stream
    }

    /// Runs one account-bound activity. The operation prepares a result; scope validity
    /// is checked before that result or its completion event can leave the scope.
    func runActivity<Output: Sendable>(
        _ operation: @escaping @Sendable () async throws -> Output
    ) async throws -> Output {
        try Task.checkCancellation()
        guard activity != .ended else { throw CancellationError() }
        guard cancelActivity == nil else { throw ActivityError.alreadyRunning }

        let task = Task {
            try Task.checkCancellation()
            return try await operation()
        }
        cancelActivity = { task.cancel() }
        activity = .running

        let result = await withTaskCancellationHandler {
            await task.result
        } onCancel: {
            task.cancel()
        }

        // The account may have ended while the operation was suspended, even
        // if the underlying operation returns successfully after cancellation.
        guard activity != .ended else { throw CancellationError() }

        cancelActivity = nil
        activity = .idle
        try Task.checkCancellation()
        guard !task.isCancelled else { throw CancellationError() }

        let output = try result.get()
        completionRevision += 1
        for observer in observers.values {
            observer.yield(completionRevision)
        }
        return output
    }

    /// Revokes scope access before the application releases this account's store.
    func end() {
        guard modelContainer != nil else { return }
        ClientObservability.application.info("Account scope ended")
        modelContainer = nil
        activity = .ended
        cancelActivity?()
        cancelActivity = nil
        for observer in observers.values { observer.finish() }
        observers.removeAll()
    }
}
