import Combine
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

    nonisolated enum ActivityEvent: Sendable {
        case completed
    }

    let identity: Identity
    let resources: RenditionResourceStore
    private(set) var modelContainer: ModelContainer?
    private(set) var activity: ActivityState = .idle

    @ObservationIgnored private var cancelActivity: (@Sendable () -> Void)?
    private let activityEvents = PassthroughSubject<ActivityEvent, Never>()

    init(identity: Identity, modelContainer: ModelContainer) {
        self.identity = identity
        self.modelContainer = modelContainer
        resources = RenditionResourceStore(accountDirectory: URL.cachesDirectory
            .appending(path: "Chorus/Accounts", directoryHint: .isDirectory)
            .appending(path: identity.directoryName, directoryHint: .isDirectory))
    }

    /// Each subscription belongs to its consumer. Delivery is synchronous on MainActor.
    func observeActivity(_ receive: @escaping @MainActor (ActivityEvent) -> Void) -> AnyCancellable {
        activityEvents.sink(receiveValue: receive)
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
        activityEvents.send(.completed)
        // A synchronous observer can end the account.
        guard activity != .ended else { throw CancellationError() }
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
        activityEvents.send(completion: .finished)
    }
}
