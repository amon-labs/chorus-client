import Foundation
import Testing
@testable import Chorus

@Suite(.timeLimit(.minutes(1)))
@MainActor
struct ClientObservabilityTests {
    @Test
    func `A stalled sink leaves the caller free and retains the oldest 256 queued records`() async throws {
        let (entered, entry) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        let (release, gate) = AsyncStream.makeStream(of: Void.self)
        let (observed, delivery) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingOldest(257))
        defer { gate.finish(); delivery.finish() }
        let pipeline = ClientLogPipeline { record in
            if record.event == .applicationStarted {
                entry.yield(())
                for await _ in release {}
            }
            delivery.yield(record)
        }

        pipeline.record(.applicationStarted)
        var entries = entered.makeAsyncIterator()
        try #require(await entries.next() != nil)

        // The consumer is suspended on the first record. No producer needs to
        // await its release, even from MainActor when the mailbox fills.
        let earliest = Date()
        for count in 0..<300 { pipeline.record(.metricPayloads(count)) }
        let latest = Date()
        #expect(pipeline.statistics == .init(dropped: 44, sinkFailures: 0))

        gate.finish()
        var iterator = observed.makeAsyncIterator()
        #expect(await iterator.next()?.event == .applicationStarted)
        for count in 0..<256 {
            let record = try #require(await iterator.next())
            #expect(record.event == .metricPayloads(count))
            #expect(record.occurredAt >= earliest && record.occurredAt <= latest)
        }

        pipeline.record(.seekScheduled)
        #expect(await iterator.next()?.event == .seekScheduled)
        #expect(pipeline.statistics == .init(dropped: 44, sinkFailures: 0))
    }

    @Test
    func `A throwing sink is counted and the same consumer delivers later records`() async throws {
        struct DeliveryFailure: Error {}
        let (observed, delivery) = AsyncStream.makeStream(of: ClientLogRecord.self, bufferingPolicy: .bufferingNewest(1))
        defer { delivery.finish() }
        let pipeline = ClientLogPipeline { record in
            if record.event == .accountTransitionFailed { throw DeliveryFailure() }
            delivery.yield(record)
        }
        pipeline.record(.accountTransitionFailed)
        pipeline.record(.outputRecoveryCompleted(finished: true))

        var iterator = observed.makeAsyncIterator()
        let recovered = try #require(await iterator.next())
        #expect(recovered.event == .outputRecoveryCompleted(finished: true))
        #expect(pipeline.statistics == .init(dropped: 0, sinkFailures: 1))
    }
}
