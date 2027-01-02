import Dependencies
import Foundation
import Observation
import OSLog
import SwiftData

@MainActor
@Observable
final class ApplicationScope {
    let playback = Playback()
    let hello = EverydayHello()
    let identity = IdentityAccess()
    let firstHello = FirstHelloProgress()

    func dismissIdentity(_ scene: UUID, complete: Bool) {
        guard firstHello.owner == scene else { return }
        firstHello.dismiss(scene, complete: complete)
        identity.cancelProof()
    }
    let buildInfo: BuildInfo
    private(set) var account: AccountScope?

    private let openDatabase: @Sendable (AccountScope.Identity) async throws -> ModelContainer
    @ObservationIgnored private var transition: Task<Void, any Error>?

    convenience init(databases: AccountDatabase = AccountDatabase()) {
        self.init(openDatabase: { try await databases.open(for: $0) })
    }

    init(openDatabase: @escaping @Sendable (AccountScope.Identity) async throws -> ModelContainer) {
        @Dependency(\.buildInfo) var buildInfo
        self.buildInfo = buildInfo
        self.openDatabase = openDatabase
    }

    /// Accepts an identity from the account authority. The latest transition wins.
    func setAccount(_ identity: AccountScope.Identity?) async throws {
        try Task.checkCancellation()
        if transition == nil, account?.identity == identity { return }
        let interval = ClientObservability.signposter.beginInterval("Account transition", id: ClientObservability.signposter.makeSignpostID())
        defer { ClientObservability.signposter.endInterval("Account transition", interval) }

        playback.endAccountPlayback()
        let previousTransition = transition
        previousTransition?.cancel()

        let oldAccount = account
        if let oldAccount {
            account = nil
            oldAccount.end()
        }

        let task = Task {
            // Await teardown even if this request has already been superseded.
            _ = await previousTransition?.result
            await oldAccount?.resources.close()
            try Task.checkCancellation()
            guard let identity else { return }

            let modelContainer = try await openDatabase(identity)
            try Task.checkCancellation()
            account = AccountScope(identity: identity, modelContainer: modelContainer)
        }
        transition = task

        defer {
            if transition == task { transition = nil }
        }
        do {
            try await withTaskCancellationHandler {
                try await task.value
            } onCancel: {
                task.cancel()
            }
            ClientObservability.record(.accountTransitionCompleted)
        } catch is CancellationError {
            ClientObservability.record(.accountTransitionCancelled)
            throw CancellationError()
        } catch {
            ClientObservability.record(.accountTransitionFailed)
            throw error
        }
    }

    /// Prepare an exact rendition authorized by the active account, then use the same
    /// playback graph as user-selected files. A replacement play intent invalidates this one.
    func playRendition(
        _ identity: RenditionIdentity,
        digest: SHA256Digest,
        title: String,
        makeAuthorizedRequest: @escaping @Sendable () async throws -> URLRequest
    ) async throws {
        guard let account, self.identity.canAuthorize else { throw CancellationError() }
        let intent = playback.beginPlayIntent()
        defer { playback.endPlayIntent(intent) }
        let file = try await account.resources.fileURL(
            for: identity, expectedDigest: digest, makeAuthorizedRequest: makeAuthorizedRequest
        )
        try Task.checkCancellation()
        guard self.account === account, self.identity.canAuthorize, playback.isCurrentPlayIntent(intent) else { throw CancellationError() }
        try playback.load(file, title: title, accountOwned: true)
        try playback.play()
    }
}
