import Foundation
import OSLog
import SwiftData

/// Opens the local-only SwiftData store for one verified account identity.
nonisolated struct AccountDatabase: Sendable {
    private let directory: URL
    private let schema: Schema
    private let migrationPlan: (any SchemaMigrationPlan.Type)?

    init(
        directory: URL = URL.applicationSupportDirectory
            .appending(path: "Chorus/Accounts", directoryHint: .isDirectory),
        schema: Schema = Schema([]),
        migrationPlan: (any SchemaMigrationPlan.Type)? = nil
    ) {
        self.directory = directory
        self.schema = schema
        self.migrationPlan = migrationPlan
    }

    @concurrent
    func open(for identity: AccountScope.Identity) async throws -> ModelContainer {
        let interval = ClientObservability.signposter.beginInterval("Account store open", id: ClientObservability.signposter.makeSignpostID())
        defer { ClientObservability.signposter.endInterval("Account store open", interval) }
        do {
            try Task.checkCancellation()
            let accountDirectory = directory.appending(path: identity.directoryName, directoryHint: .isDirectory)
            try FileManager.default.createDirectory(at: accountDirectory, withIntermediateDirectories: true)
            let url = accountDirectory.appending(path: "chorus.store", directoryHint: .notDirectory)
            let configuration = ModelConfiguration(
                "Chorus", schema: schema, url: url, allowsSave: true, cloudKitDatabase: .none
            )
            let container = try ModelContainer(for: schema, migrationPlan: migrationPlan, configurations: [configuration])
            try Task.checkCancellation()
            ClientObservability.application.info("Account store opened")
            return container
        } catch is CancellationError {
            ClientObservability.application.info("Account store open cancelled")
            throw CancellationError()
        } catch {
            ClientObservability.application.error("Account store open failed")
            throw error
        }
    }
}
