import AsyncAlgorithms
import Foundation
import Observation
import SwiftUI
#if os(macOS)
import AppKit
#endif
import SwiftData
import Testing
@testable import Chorus

@Model
private final class StoredProbe {
    @Attribute(.unique) var id: String
    var value: String

    init(id: String, value: String) {
        self.id = id
        self.value = value
    }
}

@Model
private final class ConfirmedProbe {
    @Attribute(.unique) var id: String
    var title: String
    init(id: String, title: String) { self.id = id; self.title = title }
}

@Model
private final class PendingProbe {
    @Attribute(.unique) var id: String
    var title: String
    init(id: String, title: String) { self.id = id; self.title = title }
}

@ModelActor
private actor ProbeWriter {
    func savePair() throws {
        modelContext.autosaveEnabled = false
        modelContext.insert(ConfirmedProbe(id: "session", title: "Confirmed"))
        modelContext.insert(PendingProbe(id: "session", title: "Pending"))
        try modelContext.save()
    }

    func insertProbe() throws {
        modelContext.insert(StoredProbe(id: "actor", value: "committed"))
        try modelContext.save()
    }
}

@Suite(.timeLimit(.minutes(1)))
@MainActor
struct AccountDatabaseTests {
    @Test
    func `Account stores are isolated by hashed identity and reopen persisted models`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let schema = Schema([StoredProbe.self])
        let database = AccountDatabase(directory: directory.url, schema: schema)
        let firstIdentity = AccountScope.Identity(rawValue: "../first")
        let secondIdentity = AccountScope.Identity(rawValue: "second")

        let firstURL: URL
        do {
            let firstContainer = try await database.open(for: firstIdentity)
            let firstContext = ModelContext(firstContainer)
            firstContext.insert(StoredProbe(id: "one", value: "persisted"))
            try firstContext.save()
            firstURL = try #require(firstContainer.configurations.first).url
            #expect(FileManager.default.fileExists(atPath: firstURL.path))
        }

        do {
            let secondContainer = try await database.open(for: secondIdentity)
            let secondContext = ModelContext(secondContainer)
            #expect(try #require(secondContainer.configurations.first).url != firstURL)
            #expect(try secondContext.fetch(FetchDescriptor<StoredProbe>()).isEmpty)
        }

        let reopened = try await database.open(for: firstIdentity)
        #expect(try #require(reopened.configurations.first).url == firstURL)
        let reopenedContext = ModelContext(reopened)
        let values = try reopenedContext.fetch(FetchDescriptor<StoredProbe>())
        #expect(values.map(\.value) == ["persisted"])
    }

    @Test
    func `Account transition revokes old scope before publishing its replacement`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let app = ApplicationScope(databases: AccountDatabase(
            directory: directory.url, schema: Schema([StoredProbe.self])
        ))
        let firstIdentity = AccountScope.Identity(rawValue: "first")
        try await app.setAccount(firstIdentity)
        let previous = try #require(app.account)
        let firstContainer = try #require(previous.modelContainer)

        try await app.setAccount(.init(rawValue: "second"))
        #expect(previous.modelContainer == nil)
        #expect(app.account?.identity == AccountScope.Identity(rawValue: "second"))
        #expect(app.account?.modelContainer !== firstContainer)
        try await app.setAccount(nil)
    }

    @Test
    func `Background model actor atomically persists confirmed and pending state`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let schema = Schema([ConfirmedProbe.self, PendingProbe.self])
        let database = AccountDatabase(directory: directory.url, schema: schema)
        let identity = AccountScope.Identity(rawValue: "writer")
        let container = try await database.open(for: identity)
        let writer = await Task.detached { ProbeWriter(modelContainer: container) }.value
        try await writer.savePair()

        let reopened = try await database.open(for: identity)
        let context = ModelContext(reopened)
        #expect(try context.fetch(FetchDescriptor<ConfirmedProbe>()).map(\.title) == ["Confirmed"])
        #expect(try context.fetch(FetchDescriptor<PendingProbe>()).map(\.title) == ["Pending"])

        context.autosaveEnabled = false
        let confirmed = try #require(context.fetch(FetchDescriptor<ConfirmedProbe>()).first)
        let pending = try #require(context.fetch(FetchDescriptor<PendingProbe>()).first)
        confirmed.title = "Updated"
        context.delete(pending)
        context.rollback()
        // On macOS 15, a model reference may still hold modified properties after rollback.
        // Discard the transaction context and verify the authoritative persisted pair afresh.
        let fresh = ModelContext(try await database.open(for: identity))
        let persisted = try #require(fresh.fetch(FetchDescriptor<ConfirmedProbe>()).first)
        let outstanding = try #require(fresh.fetch(FetchDescriptor<PendingProbe>()).first)
        #expect(persisted.title == "Confirmed")
        #expect(outstanding.title == "Pending")

        // Both the confirmation and removal of its pending operation commit together.
        persisted.title = "Updated"
        fresh.delete(outstanding)
        try fresh.save()
        let finalContext = ModelContext(try await database.open(for: identity))
        #expect(try finalContext.fetch(FetchDescriptor<ConfirmedProbe>()).map(\.title) == ["Updated"])
        #expect(try finalContext.fetchCount(FetchDescriptor<PendingProbe>()) == 0)
    }

    @Test
    func `Failed open revokes the previous account and permits retry`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let database = AccountDatabase(directory: directory.url, schema: Schema([StoredProbe.self]))
        let application = ApplicationScope(databases: database)
        let first = AccountScope.Identity(rawValue: "first")
        let second = AccountScope.Identity(rawValue: "second")
        try await application.setAccount(first)
        let old = try #require(application.account)
        let blocked = directory.url.appending(path: second.directoryName)
        try Data().write(to: blocked)
        await #expect(throws: (any Error).self) { try await application.setAccount(second) }
        #expect(application.account == nil)
        #expect(old.modelContainer == nil)
        try FileManager.default.removeItem(at: blocked)
        try await application.setAccount(second)
        #expect(application.account?.identity == second)
        try await application.setAccount(nil)
    }

    @Test
    func `Latest accepted transition wins even when the superseded opener returns`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let database = AccountDatabase(directory: directory.url, schema: Schema([StoredProbe.self]))
        let first = AccountScope.Identity(rawValue: "first")
        let second = AccountScope.Identity(rawValue: "second")
        let entered = AsyncChannel<Void>()
        let pending = AsyncChannel<Void>()
        let application = ApplicationScope { identity in
            if identity == first {
                await entered.send(())
                // Cancellation finishes iteration. The opener deliberately returns a container anyway.
                for await _ in pending {}
                return try await Task.detached { try await database.open(for: identity) }.value
            }
            return try await database.open(for: identity)
        }
        let firstRequest = Task { try await application.setAccount(first) }
        var entries = entered.makeAsyncIterator()
        _ = await entries.next()
        try await application.setAccount(second)
        pending.finish()
        await #expect(throws: CancellationError.self) { try await firstRequest.value }
        #expect(application.account?.identity == second)
        try await application.setAccount(nil)
    }

    @Test
    func `Read-only save failure rolls back without changing a persisted store`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let schema = Schema([StoredProbe.self])
        let database = AccountDatabase(directory: directory.url, schema: schema)
        let identity = AccountScope.Identity(rawValue: "readonly")
        let original = try await database.open(for: identity)
        let config = try #require(original.configurations.first)
        original.mainContext.insert(StoredProbe(id: "one", value: "original"))
        try original.mainContext.save()
        let readOnly = ModelConfiguration("Chorus", schema: schema, url: config.url,
                                          allowsSave: false, cloudKitDatabase: .none)
        let container = try ModelContainer(for: schema, configurations: [readOnly])
        let context = ModelContext(container)
        context.autosaveEnabled = false
        let item = try #require(context.fetch(FetchDescriptor<StoredProbe>()).first)
        item.value = "rejected"
        #expect(throws: (any Error).self) { try context.save() }
        context.rollback()
        let reopened = ModelContext(try await database.open(for: identity))
        #expect(try reopened.fetch(FetchDescriptor<StoredProbe>()).map(\.value) == ["original"])
    }

    @Test
    func `Versioned account migration preserves stable domain identity`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let identity = AccountScope.Identity(rawValue: "migrated")
        let original = ApplicationScope(databases: AccountDatabase(
            directory: directory.url, schema: Schema(versionedSchema: ProbeSchemaV1.self)
        ))
        try await original.setAccount(identity)
        do {
            let container = try #require(original.account?.modelContainer)
            container.mainContext.insert(ProbeSchemaV1.Item(id: "stable", title: "saved"))
            try container.mainContext.save()
        }
        try await original.setAccount(nil)

        let updated = ApplicationScope(databases: AccountDatabase(
            directory: directory.url, schema: Schema(versionedSchema: ProbeSchemaV2.self),
            migrationPlan: ProbeMigration.self
        ))
        try await updated.setAccount(identity)
        let rows = try #require(updated.account?.modelContainer).mainContext.fetch(FetchDescriptor<ProbeSchemaV2.Item>())
        let row = try #require(rows.first)
        #expect(row.id == "stable")
        #expect(row.title == "saved")
        #expect(row.note == nil)
        try await updated.setAccount(nil)
    }

    @Test
    func `Unique stable identity upserts and bulk deletion preserves other rows`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let database = AccountDatabase(directory: directory.url, schema: Schema([StoredProbe.self]))
        let identity = AccountScope.Identity(rawValue: "batch")
        let container = try await database.open(for: identity)
        let context = ModelContext(container)
        context.insert(StoredProbe(id: "one", value: "before"))
        context.insert(StoredProbe(id: "two", value: "delete"))
        context.insert(StoredProbe(id: "three", value: "delete"))
        try context.save()
        let next = ModelContext(container)
        next.insert(StoredProbe(id: "one", value: "after"))
        try next.save()
        try next.delete(model: StoredProbe.self, where: #Predicate { $0.value == "delete" })
        try next.save()
        let reopened = ModelContext(try await database.open(for: identity))
        let rows = try reopened.fetch(FetchDescriptor<StoredProbe>())
        #expect(rows.map(\.id) == ["one"])
        #expect(rows.map(\.value) == ["after"])
    }

    #if os(macOS)
    @Test
    func `SwiftUI query observes a background model actor commit`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let database = AccountDatabase(directory: directory.url, schema: Schema([StoredProbe.self]))
        let container = try await database.open(for: .init(rawValue: "observed"))
        let (updates, continuation) = AsyncStream.makeStream(of: [String].self)
        let view = QueryProbe { continuation.yield($0) }.modelContainer(container)
        let window = NSWindow(contentViewController: NSHostingController(rootView: view))
        window.orderFront(nil)
        defer { window.close(); continuation.finish() }
        var rows = updates.makeAsyncIterator()
        #expect(await rows.next() == [])
        let writer = await Task.detached { ProbeWriter(modelContainer: container) }.value
        try await writer.insertProbe()
        #expect(await rows.next() == ["committed"])
    }
    #endif
}

#if os(macOS)
private struct QueryProbe: View {
    @Query private var rows: [StoredProbe]
    let onChange: @MainActor ([String]) -> Void

    var body: some View {
        Text("\(rows.count)")
            .onChange(of: rows.map(\.value), initial: true) { _, values in onChange(values) }
    }
}
#endif

private enum ProbeSchemaV1: VersionedSchema {
    static let versionIdentifier = Schema.Version(1, 0, 0)
    static var models: [any PersistentModel.Type] { [Item.self] }

    @Model final class Item {
        @Attribute(.unique) var id: String
        var title: String
        init(id: String, title: String) { self.id = id; self.title = title }
    }
}

private enum ProbeSchemaV2: VersionedSchema {
    static let versionIdentifier = Schema.Version(2, 0, 0)
    static var models: [any PersistentModel.Type] { [Item.self] }

    @Model final class Item {
        @Attribute(.unique) var id: String
        var title: String
        var note: String?
        init(id: String, title: String) { self.id = id; self.title = title }
    }
}

private enum ProbeMigration: SchemaMigrationPlan {
    static var schemas: [any VersionedSchema.Type] { [ProbeSchemaV1.self, ProbeSchemaV2.self] }
    static var stages: [MigrationStage] { [.lightweight(fromVersion: ProbeSchemaV1.self, toVersion: ProbeSchemaV2.self)] }
}
