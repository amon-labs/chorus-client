import AsyncAlgorithms
import Clocks
import Dependencies
import Observation
import SwiftUI
import Testing
@testable import Chorus

@Suite(.timeLimit(.minutes(1)))
@MainActor
struct ApplicationScopeTests {
    @Test
    func `Two scenes share the application and keep independent presentation state`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let application = withDependencies {
            $0.buildInfo = BuildInfo(version: "1.2.3", build: "42")
        } operation: {
            ApplicationScope(databases: AccountDatabase(directory: directory.url))
        }
        try await application.setAccount(.init(rawValue: "account"))
        let account = try #require(application.account)

        var first: ChorusSceneScope? = ChorusSceneScope(application: application)
        weak let releasedScene = first
        let second = ChorusSceneScope(application: application)
        first?.columnVisibility = .detailOnly

        #expect(first?.application === second.application)
        #expect(second.application.buildInfo.version == "1.2.3")
        #expect(first?.columnVisibility == .detailOnly)
        #expect(second.columnVisibility == .automatic)

        let entered = AsyncChannel<Void>()
        let resume = AsyncChannel<Int>()
        let task = Task {
            try await account.runActivity {
                await entered.send(())
                var values = resume.makeAsyncIterator()
                return await values.next()
            }
        }
        var enteredIterator = entered.makeAsyncIterator()
        _ = await enteredIterator.next()

        first = nil
        #expect(releasedScene == nil)
        #expect(second.application.account === account)
        #expect(account.activity == .running)

        await resume.send(42)
        #expect(try await task.value == 42)
        #expect(account.activity == .idle)
        try await application.setAccount(nil)
    }

    @Test
    func `Returning to an account cancels the previous lifetime and rejects its late result`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let application = ApplicationScope(databases: AccountDatabase(directory: directory.url))
        let identity = AccountScope.Identity(rawValue: "account")
        try await application.setAccount(identity)
        let previous = try #require(application.account)

        let entered = AsyncChannel<Void>()
        let release = AsyncChannel<Void>()
        let cancellation = CancellationProbe()
        var events = previous.activityCompletions().makeAsyncIterator()

        let command = Task {
            try await previous.runActivity {
                await entered.send(())
                // Cancellation terminates the sequence. The worker deliberately
                // returns a value anyway, as a non-cooperative adapter might.
                for await _ in release {}
                await cancellation.record(Task.isCancelled)
                return "stale"
            }
        }

        var enteredIterator = entered.makeAsyncIterator()
        _ = await enteredIterator.next()
        #expect(previous.activity == .running)

        try await application.setAccount(identity)
        #expect(application.account === previous)

        try await application.setAccount(.init(rawValue: "other"))
        try await application.setAccount(identity)
        release.finish()

        let replacement = try #require(application.account)
        #expect(replacement !== previous)
        #expect(replacement.identity == previous.identity)
        #expect(previous.activity == .ended)
        #expect(replacement.activity == .idle)
        await #expect(throws: CancellationError.self) { try await command.value }
        #expect(await cancellation.wasCancelled)
        #expect(await events.next() == nil)

        let result = try await replacement.runActivity { "current" }
        #expect(result == "current")
        try await application.setAccount(nil)
    }

    @Test
    func `Slow and cancelled consumers do not stall other account observers`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let application = ApplicationScope(databases: AccountDatabase(directory: directory.url))
        try await application.setAccount(.init(rawValue: "account"))
        let account = try #require(application.account)
        var slow = account.activityCompletions().makeAsyncIterator()
        var fast = account.activityCompletions().makeAsyncIterator()
        let stream = account.activityCompletions()
        let listener = Task {
            var iterator = stream.makeAsyncIterator()
            return await iterator.next()
        }
        listener.cancel()
        #expect(await listener.value == nil)
        for revision in 1...32 {
            try await account.runActivity {}
            #expect(await fast.next() == revision)
        }
        #expect(await slow.next() == account.completionRevision)
        try await application.setAccount(nil)
        #expect(await slow.next() == nil)
        #expect(await fast.next() == nil)
    }

    @Test
    func `Observation, async command results and transient events have separate lifetimes`() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let application = ApplicationScope(databases: AccountDatabase(directory: directory.url))
        try await application.setAccount(.init(rawValue: "account"))
        let account = try #require(application.account)
        let testClock = TestClock<Duration>()

        try await withDependencies {
            $0.continuousClock = testClock
        } operation: {
            @Dependency(\.continuousClock) var continuousClock
            let clock = try #require(continuousClock as? TestClock<Duration>)
            let deadline = clock.now.advanced(by: .seconds(2))
            let started = AsyncChannel<Void>()
            let (changes, change) = AsyncStream.makeStream(of: Void.self)

            withObservationTracking {
                _ = account.activity
            } onChange: {
                change.yield(())
                change.finish()
            }

            var events = account.activityCompletions().makeAsyncIterator()

            let command = Task {
                try await account.runActivity {
                    await started.send(())
                    try await clock.sleep(until: deadline)
                    return 42
                }
            }
            var changeIterator = changes.makeAsyncIterator()
            var startedIterator = started.makeAsyncIterator()
            #expect(await changeIterator.next() != nil)
            _ = await startedIterator.next()
            #expect(account.activity == .running)

            await #expect(throws: AccountScope.ActivityError.alreadyRunning) {
                try await account.runActivity { 99 }
            }
            await clock.advance(by: .seconds(1))
            #expect(account.completionRevision == 0)
            #expect(account.activity == .running)

            await clock.advance(by: .seconds(1))
            #expect(try await command.value == 42)
            #expect(account.activity == .idle)
            #expect(await events.next() == 1)

            var late = account.activityCompletions().makeAsyncIterator()
            try await application.setAccount(nil)
            #expect(await late.next() == nil)
        }
        try await application.setAccount(nil)
    }
}

private actor CancellationProbe {
    private(set) var wasCancelled = false

    func record(_ value: Bool) {
        wasCancelled = value
    }
}
