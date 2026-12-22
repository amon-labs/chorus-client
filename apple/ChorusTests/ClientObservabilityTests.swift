import Foundation
import Testing
@testable import Chorus

@Suite(.timeLimit(.minutes(1)))
@MainActor
struct ClientObservabilityTests {
    @Test
    func `A stalled sink reserves capacity for notice and error and drops excess records by severity`() async throws {
        let (entered, entry) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        let (release, gate) = AsyncStream.makeStream(of: Void.self)
        let (resumeSeek, seekGate) = AsyncStream.makeStream(of: Void.self)
        let (observed, delivery) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingOldest(257))
        defer { gate.finish(); seekGate.finish(); entry.finish(); delivery.finish() }
        let pipeline = ClientLogPipeline { record in
            if record.event == .applicationStarted {
                entry.yield(())
                for await _ in release {}
            }
            delivery.yield(record)
            if record.event == .seekScheduled {
                for await _ in resumeSeek {}
            }
        }

        pipeline.record(.applicationStarted)
        var entries = entered.makeAsyncIterator()
        try #require(await entries.next() != nil)

        // The consumer is suspended on the first record. No producer needs to
        // await its release, even from MainActor when the mailbox fills.
        let earliest = Date()
        pipeline.record(.renditionRequestJoinedTransfer)
        for count in 0..<300 { pipeline.record(.metricPayloads(count)) }
        for _ in 0..<32 { pipeline.record(.renditionRequestJoinedTransfer) }
        let latest = Date()
        let lowPressure = pipeline.statistics
        #expect(lowPressure.capacity == 256)
        #expect(lowPressure.reservedForNoticeAndError == 32)
        #expect(lowPressure == .init(pending: 224, dropped: .init(debug: 32, info: 77)))

        for _ in 0..<64 {
            pipeline.record(.renditionCacheIntegrityFailed)
            pipeline.record(.accountTransitionFailed)
        }
        let highDrops = ClientLogPipeline.Drops(debug: 32, info: 77, notice: 48, error: 48)
        #expect(pipeline.statistics == .init(pending: 256, dropped: highDrops))

        gate.finish()
        var iterator = observed.makeAsyncIterator()
        #expect(await iterator.next()?.event == .applicationStarted)
        #expect(await iterator.next()?.event == .renditionRequestJoinedTransfer)
        for count in 0..<223 {
            let record = try #require(await iterator.next())
            #expect(record.event == .metricPayloads(count))
            #expect(record.occurredAt >= earliest && record.occurredAt <= latest)
        }
        for _ in 0..<16 {
            #expect(await iterator.next()?.event == .renditionCacheIntegrityFailed)
            #expect(await iterator.next()?.event == .accountTransitionFailed)
        }

        pipeline.record(.seekScheduled)
        #expect(await iterator.next()?.event == .seekScheduled)
        #expect(pipeline.statistics == .init(dropped: highDrops, sinkWritesReturned: 257))
    }

    @Test
    func `Concurrent producers share the same bounded capacity and severity reserve`() async throws {
        let (entered, entry) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        let (release, gate) = AsyncStream.makeStream(of: Void.self)
        defer { gate.finish(); entry.finish() }
        let pipeline = ClientLogPipeline { record in
            if record.event == .applicationStarted {
                entry.yield(())
                for await _ in release {}
            }
        }
        pipeline.record(.applicationStarted)
        var entries = entered.makeAsyncIterator()
        try #require(await entries.next() != nil)

        await withTaskGroup(of: Void.self) { group in
            for _ in 0..<8 {
                group.addTask {
                    for _ in 0..<40 { pipeline.record(.renditionCacheHit) }
                }
            }
        }
        #expect(pipeline.statistics == .init(pending: 224, dropped: .init(info: 96)))

        await withTaskGroup(of: Void.self) { group in
            for _ in 0..<8 {
                group.addTask {
                    for _ in 0..<8 { pipeline.record(.renditionRequestFailed) }
                }
            }
        }
        #expect(pipeline.statistics == .init(pending: 256, dropped: .init(info: 96, error: 32)))
    }

    @Test
    func `A throwing sink is counted and the same consumer delivers later records`() async throws {
        struct DeliveryFailure: Error {}
        let (observed, delivery) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingOldest(2))
        let (resumeSeek, seekGate) = AsyncStream.makeStream(of: Void.self)
        defer { seekGate.finish(); delivery.finish() }
        let pipeline = ClientLogPipeline { record in
            if record.event == .accountTransitionFailed { throw DeliveryFailure() }
            delivery.yield(record)
            if record.event == .seekScheduled {
                for await _ in resumeSeek {}
            }
        }
        pipeline.record(.accountTransitionFailed)
        pipeline.record(.outputRecoveryCompleted(finished: true))
        pipeline.record(.seekScheduled)

        var iterator = observed.makeAsyncIterator()
        let recovered = try #require(await iterator.next())
        #expect(recovered.event == .outputRecoveryCompleted(finished: true))
        #expect(await iterator.next()?.event == .seekScheduled)
        let statistics = pipeline.statistics
        #expect(statistics.pending == 0)
        #expect(statistics.dropped == .init())
        #expect(statistics.sinkWritesReturned == 1)
        #expect(statistics.sinkFailures == 1)
    }
}
