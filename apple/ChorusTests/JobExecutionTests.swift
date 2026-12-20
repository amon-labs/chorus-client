import Jobs
import Logging
import Testing

struct JobExecutionTests {
    @Test(.timeLimit(.minutes(1)))
    func `An in-memory worker executes a registered job`() async throws {
        let service = JobService(.memory, logger: .init(label: "ChorusTests.Jobs"))
        let job = JobName<Int>("chorus.tests.echo")
        let (results, result) = AsyncStream.makeStream(of: Int.self)
        service.registerJob(name: job) { value, _ in
            result.yield(value)
        }

        try await withThrowingTaskGroup(of: Void.self) { tasks in
            tasks.addTask { try await service.run() }
            defer { tasks.cancelAll() }

            try await service.push(job, parameters: 42)
            var values = results.makeAsyncIterator()
            #expect(await values.next() == 42)
        }
    }
}
