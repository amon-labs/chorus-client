import Foundation
@testable import Chorus
import Testing

struct RenditionResourceStoreTests {
    private actor Counter {
        var value = 0
        func increment() { value += 1 }
        func read() -> Int { value }
    }

    @Test
    func `Rendition identity encodes all five components without separator aliases`() throws {
        let first = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "c", assetVersion: "1", renditionProfile: "audio", renditionVersion: "2"
        )
        let second = RenditionIdentity(
            relaySourceID: try RelaySourceID(7002), assetID: "c", assetVersion: "1", renditionProfile: "audio", renditionVersion: "2"
        )
        let third = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "c|1", assetVersion: "1", renditionProfile: "audio", renditionVersion: "2"
        )
        #expect(first != second)
        #expect(first.canonicalBytes != second.canonicalBytes)
        #expect(first != third)
        #expect(first.canonicalBytes != third.canonicalBytes)
    }

    @Test
    func `Digest parsing accepts SHA-256 and rejects malformed values`() throws {
        let digest = try SHA256Digest(hex: String(repeating: "aB", count: 32))
        #expect(digest.bytes.count == 32)
        #expect(throws: ResourceError.invalidDigest) {
            try SHA256Digest(hex: "not-a-digest")
        }
    }

    @Test
    func `Closed account resource owner rejects requests`() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        let store = RenditionResourceStore(accountDirectory: directory)
        await store.close()
        let identity = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "asset", assetVersion: "1", renditionProfile: "original", renditionVersion: "1"
        )
        await #expect(throws: ResourceError.closed) {
            try await store.fileURL(for: identity, expectedDigest: SHA256Digest(data: Data())) {
                URLRequest(url: URL(string: "https://example.invalid/media")!)
            }
        }
    }

    @Test
    func `Concurrent callers coalesce a complete digest-verified download`() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        let payload = Data("verified rendition".utf8)
        let digest = SHA256Digest(data: payload)
        let counter = Counter()
        let store = RenditionResourceStore(accountDirectory: directory) { _ in
            await counter.increment()
            try await Task.sleep(for: .milliseconds(100))
            let temporary = directory.appending(path: UUID().uuidString)
            try payload.write(to: temporary)
            return RenditionResourceStore.Download(temporaryFile: temporary, statusCode: 200, isHTTP: true)
        }
        let identity = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "asset", assetVersion: "v1", renditionProfile: "lossless", renditionVersion: "v1"
        )

        let first = Task {
            try await store.fileURL(for: identity, expectedDigest: digest) {
                URLRequest(url: URL(string: "https://relay.invalid/media")!)
            }
        }
        let second = Task {
            try await store.fileURL(for: identity, expectedDigest: digest) {
                URLRequest(url: URL(string: "https://relay.invalid/media")!)
            }
        }
        let firstURL = try await first.value
        let secondURL = try await second.value
        #expect(firstURL == secondURL)
        #expect(try Data(contentsOf: firstURL) == payload)
        #expect(await counter.read() == 1)
        await store.close()
        try? FileManager.default.removeItem(at: directory)
    }

    @Test
    func `Digest mismatch never publishes a cache file`() async throws {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        let temporary = directory.appending(path: "response")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try Data("wrong bytes".utf8).write(to: temporary)
        let store = RenditionResourceStore(accountDirectory: directory) { _ in
            RenditionResourceStore.Download(temporaryFile: temporary, statusCode: 200, isHTTP: true)
        }
        let identity = RenditionIdentity(
            relaySourceID: try RelaySourceID(7001), assetID: "asset", assetVersion: "v1", renditionProfile: "original", renditionVersion: "v1"
        )
        do {
            _ = try await store.fileURL(for: identity, expectedDigest: SHA256Digest(data: Data("expected".utf8))) {
                URLRequest(url: URL(string: "https://relay.invalid/media")!)
            }
            Issue.record("Expected digest mismatch")
        } catch ResourceError.digestMismatch { }
        let files = try FileManager.default.contentsOfDirectory(atPath: directory.appending(path: "Renditions").path)
        #expect(files.isEmpty)
        await store.close()
        try? FileManager.default.removeItem(at: directory)
    }
}
