import CryptoKit
import Foundation
import OSLog

nonisolated private final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) { completionHandler(nil) }
}

nonisolated private enum AuthorizedDownloadSession {
    static let value = URLSession(configuration: .ephemeral, delegate: NoRedirectDelegate(), delegateQueue: nil)
}

nonisolated struct RenditionIdentity: Hashable, Sendable {
    let relaySourceID: String
    let assetID: String
    let assetVersion: String
    let renditionProfile: String
    let renditionVersion: String

    var canonicalBytes: Data {
        // Length-prefix each UTF-8 component so embedded separators cannot alias.
        var result = Data()
        for value in [relaySourceID, assetID, assetVersion, renditionProfile, renditionVersion] {
            let bytes = Data(value.utf8)
            var length = UInt64(bytes.count).bigEndian
            withUnsafeBytes(of: &length) { result.append(contentsOf: $0) }
            result.append(bytes)
        }
        return result
    }

    static func == (lhs: Self, rhs: Self) -> Bool { lhs.canonicalBytes == rhs.canonicalBytes }

    func hash(into hasher: inout Hasher) { hasher.combine(canonicalBytes) }
}

nonisolated struct SHA256Digest: Hashable, Sendable {
    let bytes: Data

    init(bytes: Data) throws {
        guard bytes.count == 32 else { throw ResourceError.invalidDigest }
        self.bytes = bytes
    }

    init(hex: String) throws {
        guard hex.count == 64 else { throw ResourceError.invalidDigest }
        var bytes = Data()
        var cursor = hex.startIndex
        for _ in 0..<32 {
            let end = hex.index(cursor, offsetBy: 2)
            guard let byte = UInt8(hex[cursor..<end], radix: 16) else { throw ResourceError.invalidDigest }
            bytes.append(byte)
            cursor = end
        }
        try self.init(bytes: bytes)
    }

    init(data: Data) { bytes = Data(SHA256.hash(data: data)) }
}

nonisolated enum ResourceError: Error, Equatable {
    case invalidDigest
    case digestMismatch
    case httpStatus(Int)
    case nonHTTPResponse
    case closed
}

/// Complete, verified rendition files owned by one account lifetime.
actor RenditionResourceStore {
    private struct FlightKey: Hashable, Sendable {
        let identity: RenditionIdentity
        let digest: SHA256Digest
    }

    struct Download: Sendable {
        let temporaryFile: URL
        let statusCode: Int?
        let isHTTP: Bool
    }

    private struct Flight {
        let id: UUID
        let task: Task<URL, Error>
    }

    private let directory: URL
    private var flights: [FlightKey: Flight] = [:]
    private var closed = false
    private let download: @Sendable (URLRequest) async throws -> Download

    init(
        accountDirectory: URL,
        download: @escaping @Sendable (URLRequest) async throws -> Download = { request in
            let (file, response) = try await AuthorizedDownloadSession.value.download(for: request, delegate: nil)
            return Download(temporaryFile: file,
                            statusCode: (response as? HTTPURLResponse)?.statusCode,
                            isHTTP: response is HTTPURLResponse)
        }
    ) {
        directory = accountDirectory.appending(path: "Renditions", directoryHint: .isDirectory)
        self.download = download
    }

    /// Each caller must independently authorize before calling, even for a cache hit or
    /// coalesced transfer. The request factory creates a fresh authorized request; only
    /// the first caller's request is used for transport.
    func fileURL(
        for identity: RenditionIdentity,
        expectedDigest: SHA256Digest,
        makeAuthorizedRequest: @escaping @Sendable () async throws -> URLRequest
    ) async throws -> URL {
        let request: URLRequest
        do {
            guard !closed else { throw ResourceError.closed }
            try Task.checkCancellation()
            request = try await makeAuthorizedRequest()
            guard request.url?.scheme?.lowercased() == "https" else { throw URLError(.unsupportedURL) }
            guard !closed else { throw ResourceError.closed }
            try Task.checkCancellation()
        } catch is CancellationError {
            ClientObservability.resources.info("Rendition request cancelled before preparation")
            throw CancellationError()
        } catch {
            ClientObservability.resources.error("Rendition request rejected before preparation")
            throw error
        }

        let key = FlightKey(identity: identity, digest: expectedDigest)
        let flight: Flight
        if let existing = flights[key] {
            flight = existing
            ClientObservability.resources.debug("Rendition request joined in-flight transfer")
        } else {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let destination = fileURL(identity: identity, digest: expectedDigest)
            let download = self.download
            let id = UUID()
            let task = Task.detached(priority: .userInitiated) {
                let interval = ClientObservability.signposter.beginInterval("Rendition resource operation", id: ClientObservability.signposter.makeSignpostID())
                defer { ClientObservability.signposter.endInterval("Rendition resource operation", interval) }
                if FileManager.default.fileExists(atPath: destination.path) {
                    let validation = ClientObservability.signposter.beginInterval("Rendition cache integrity validation", id: ClientObservability.signposter.makeSignpostID())
                    if Self.matchesDigest(at: destination, expected: expectedDigest) {
                        ClientObservability.signposter.endInterval("Rendition cache integrity validation", validation)
                        ClientObservability.resources.info("Rendition cache hit; integrity verified")
                        return destination
                    }
                    ClientObservability.signposter.endInterval("Rendition cache integrity validation", validation)
                    ClientObservability.resources.notice("Rendition cache entry failed integrity check")
                    try Task.checkCancellation()
                    try FileManager.default.removeItem(at: destination)
                }
                ClientObservability.resources.info("Rendition cache miss; transfer started")
                let result: Download
                do {
                    let transfer = ClientObservability.signposter.beginInterval("Rendition network transfer", id: ClientObservability.signposter.makeSignpostID())
                    defer { ClientObservability.signposter.endInterval("Rendition network transfer", transfer) }
                    result = try await download(request)
                }
                ClientObservability.resources.info("Rendition network transfer completed")
                guard result.isHTTP else { throw ResourceError.nonHTTPResponse }
                guard result.statusCode == 200 else { throw ResourceError.httpStatus(result.statusCode ?? -1) }
                let valid: Bool
                do {
                    let validation = ClientObservability.signposter.beginInterval("Rendition integrity validation", id: ClientObservability.signposter.makeSignpostID())
                    defer { ClientObservability.signposter.endInterval("Rendition integrity validation", validation) }
                    var hasher = SHA256()
                    let handle = try FileHandle(forReadingFrom: result.temporaryFile)
                    defer { try? handle.close() }
                    while let chunk = try handle.read(upToCount: 1024 * 1024), !chunk.isEmpty {
                        try Task.checkCancellation()
                        hasher.update(data: chunk)
                    }
                    valid = Data(hasher.finalize()) == expectedDigest.bytes
                }
                guard valid else {
                    ClientObservability.resources.error("Rendition integrity validation failed")
                    throw ResourceError.digestMismatch
                }
                ClientObservability.resources.info("Rendition transfer integrity verified")
                try Task.checkCancellation()
                // Temporary download and destination share the account directory's volume.
                let staged = destination.deletingLastPathComponent().appending(path: UUID().uuidString + ".partial")
                defer { try? FileManager.default.removeItem(at: staged) }
                try FileManager.default.copyItem(at: result.temporaryFile, to: staged)
                try Task.checkCancellation()
                do { try FileManager.default.moveItem(at: staged, to: destination) }
                catch {
                    if Self.matchesDigest(at: destination, expected: expectedDigest) { return destination }
                    throw error
                }
                return destination
            }
            flight = Flight(id: id, task: task)
            flights[key] = flight
        }

        do {
            let result = try await flight.task.value
            if flights[key]?.id == flight.id { flights[key] = nil }
            guard !closed else { throw ResourceError.closed }
            try Task.checkCancellation()
            ClientObservability.resources.info("Rendition resource request completed")
            return result
        } catch {
            if flights[key]?.id == flight.id { flights[key] = nil }
            if error is CancellationError || Task.isCancelled {
                ClientObservability.resources.info("Rendition resource request cancelled")
            } else {
                ClientObservability.resources.error("Rendition resource request failed")
            }
            throw error
        }
    }

    func close() {
        guard !closed else { return }
        closed = true
        flights.values.forEach { $0.task.cancel() }
        flights.removeAll()
    }

    private func fileURL(identity: RenditionIdentity, digest: SHA256Digest) -> URL {
        directory.appending(path: Self.filename(identity: identity, digest: digest))
    }

    private static func matchesDigest(at file: URL, expected: SHA256Digest) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: file) else { return false }
        defer { try? handle.close() }
        var hasher = SHA256()
        do {
            while let chunk = try handle.read(upToCount: 1024 * 1024), !chunk.isEmpty {
                try Task.checkCancellation()
                hasher.update(data: chunk)
            }
            return Data(hasher.finalize()) == expected.bytes
        } catch { return false }
    }

    private static func filename(identity: RenditionIdentity, digest: SHA256Digest) -> String {
        let identityHash = SHA256.hash(data: identity.canonicalBytes).map { String(format: "%02x", $0) }.joined()
        let digestHex = digest.bytes.map { String(format: "%02x", $0) }.joined()
        return "\(identityHash)-\(digestHex).media"
    }
}
