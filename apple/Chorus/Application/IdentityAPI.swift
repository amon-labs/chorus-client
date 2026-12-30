import CoreFoundation
import Foundation

nonisolated struct IdentitySession: Codable, Sendable {
    let userID: Int64
    let access: String
    let refresh: String
    let accessExpires: Date
    let refreshExpires: Date
}

nonisolated enum IdentityExchange: Sendable {
    case authenticated(IdentitySession)
    case unbound(ticket: String, expires: Date)
}

nonisolated enum IdentityFailure: Error, Equatable {
    case invalidSession
    case invalidResponse
    case unavailable
    case expiredProof
}

nonisolated struct IdentityAPI: Sendable {
    private static let version = "chorus.auth.v1"
    private static let transportSession: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 30
        return URLSession(configuration: configuration, delegate: RejectRedirects(), delegateQueue: nil)
    }()

    private let baseURL: URL
    private let load: @Sendable (URLRequest) async throws -> (Data, URLResponse)

    init(baseURL: URL) {
        self.init(baseURL: baseURL) { request in
            try await Self.transportSession.data(for: request)
        }
    }

    init(
        baseURL: URL,
        load: @escaping @Sendable (URLRequest) async throws -> (Data, URLResponse)
    ) {
        self.baseURL = baseURL
        self.load = load
    }

    func challenge() async throws -> (reference: String, nonce: String) {
        try await send(
            "auth/challenges", message: "challenge_request", expecting: "challenge",
            fields: ["purpose": "account_access", "method": "apple_oidc"]
        ) { body in
            try body.requireMessageFields("challenge", "purpose", "method", "nonce", "expires_at")
            guard body.fields["purpose"] as? String == "account_access",
                  body.fields["method"] as? String == "apple_oidc"
            else { throw IdentityFailure.invalidResponse }
            _ = try body.date("expires_at")
            return (try body.token("challenge"), try body.token("nonce"))
        }
    }

    func exchange(reference: String, token: String) async throws -> IdentityExchange {
        try await send(
            "auth/exchanges", message: "proof_exchange", expecting: "exchange_result",
            fields: [
                "challenge": reference,
                "proof": ["method": "apple_oidc", "identity_token": token],
            ]
        ) { body in
            switch body.fields["status"] as? String {
            case "authenticated":
                try body.requireMessageFields("status", "session")
                return .authenticated(try body.session())
            case "verified_but_unbound":
                try body.requireMessageFields("status", "purpose", "verified_method_ticket", "expires_at")
                guard body.fields["purpose"] as? String == "account_access" else {
                    throw IdentityFailure.invalidResponse
                }
                return .unbound(ticket: try body.token("verified_method_ticket"), expires: try body.date("expires_at"))
            default:
                throw IdentityFailure.invalidResponse
            }
        }
    }

    func create(ticket: String) async throws -> IdentitySession {
        try await send(
            "auth/users", message: "create_user", expecting: "user_created", status: 201,
            fields: ["verified_method_ticket": ticket]
        ) { body in
            try body.requireMessageFields("session")
            return try body.session()
        }
    }

    func context(_ session: IdentitySession) async throws -> Int64 {
        try await send(
            "auth/sessions/context", message: "session_context_request", expecting: "session_context",
            bearer: session.access
        ) { body in
            try body.requireMessageFields("user")
            return try body.userID()
        }
    }

    func refresh(_ session: IdentitySession) async throws -> IdentitySession {
        try await send(
            "auth/sessions/refresh", message: "refresh_session", expecting: "session_refreshed",
            fields: ["refresh_token": session.refresh]
        ) { body in
            try body.requireMessageFields("session")
            return try body.session()
        }
    }

    func revoke(_ session: IdentitySession) async throws {
        try await send(
            "auth/sessions", message: "revoke_session", expecting: "session_revoked",
            method: "DELETE", bearer: session.access
        ) { body in
            try body.requireMessageFields()
        }
    }

    private func send<Result: Sendable>(
        _ path: String,
        message: String,
        expecting responseMessage: String,
        status expectedStatus: Int = 200,
        method: String = "POST",
        fields: [String: Any] = [:],
        bearer: String? = nil,
        decode: (WireObject) throws -> Result
    ) async throws -> Result {
        let url = baseURL.appending(path: path)
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        if let bearer {
            guard WireObject.isOpaqueToken(bearer) else { throw IdentityFailure.invalidResponse }
            request.setValue("Bearer \(bearer)", forHTTPHeaderField: "Authorization")
        }
        var payload = fields
        payload["contract_version"] = Self.version
        payload["message_type"] = message
        request.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, response) = try await load(request)
        guard let response = response as? HTTPURLResponse else { throw IdentityFailure.invalidResponse }
        let status = response.statusCode
        if status == 429 || (500...599).contains(status) {
            throw IdentityFailure.unavailable
        }
        guard response.mimeType == "application/json",
              let fields = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              fields["contract_version"] as? String == Self.version
        else { throw IdentityFailure.invalidResponse }
        let body = WireObject(fields: fields)

        if status == expectedStatus, fields["message_type"] as? String == responseMessage {
            return try decode(body)
        }
        if (400...499).contains(status), fields["message_type"] as? String == "error" {
            try body.requireMessageFields("error_code")
            switch (status, message, fields["error_code"] as? String) {
            case (401, _, "session_invalid"),
                 (401, "refresh_session", "refresh_invalid_or_expired"),
                 (401, "refresh_session", "refresh_reused"):
                throw IdentityFailure.invalidSession
            case (409, "proof_exchange", "challenge_expired_or_consumed"),
                 (409, "create_user", "ticket_expired_or_consumed"):
                throw IdentityFailure.expiredProof
            default:
                break
            }
        }
        throw IdentityFailure.invalidResponse
    }
}

private nonisolated struct WireObject {
    let fields: [String: Any]

    func requireMessageFields(_ keys: String...) throws {
        try requireFields(keys + ["contract_version", "message_type"])
    }

    func requireFields(_ keys: [String]) throws {
        guard Set(fields.keys) == Set(keys) else { throw IdentityFailure.invalidResponse }
    }

    func object(_ key: String) throws -> WireObject {
        guard let value = fields[key] as? [String: Any] else { throw IdentityFailure.invalidResponse }
        return WireObject(fields: value)
    }

    static func isOpaqueToken(_ value: String) -> Bool {
        (20...256).contains(value.utf8.count) && value.utf8.allSatisfy { byte in
            switch byte {
            case 65...90, 97...122, 48...57, 45, 95: true
            default: false
            }
        }
    }

    func token(_ key: String) throws -> String {
        guard let value = fields[key] as? String, Self.isOpaqueToken(value) else {
            throw IdentityFailure.invalidResponse
        }
        return value
    }

    func date(_ key: String) throws -> Date {
        guard let value = fields[key] as? String else { throw IdentityFailure.invalidResponse }
        let style = Date.ISO8601FormatStyle(timeZoneSeparator: .colon)
        let fractionalStyle = Date.ISO8601FormatStyle(timeZoneSeparator: .colon, includingFractionalSeconds: true)
        guard let parsed = (try? fractionalStyle.parse(value)) ?? (try? style.parse(value))
        else { throw IdentityFailure.invalidResponse }
        return parsed
    }

    func identifier(_ key: String) throws -> Int64 {
        guard let number = fields[key] as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID(),
              let id = Int64(number.stringValue),
              (1...9_007_199_254_740_991).contains(id)
        else { throw IdentityFailure.invalidResponse }
        return id
    }

    func userID() throws -> Int64 {
        let user = try object("user")
        try user.requireFields(["chorus_user_id"])
        return try user.identifier("chorus_user_id")
    }

    func session() throws -> IdentitySession {
        let session = try object("session")
        try session.requireFields([
            "access_token", "access_expires_at", "refresh_token", "refresh_expires_at", "user", "session_id",
        ])
        _ = try session.identifier("session_id")
        return try IdentitySession(
            userID: session.userID(),
            access: session.token("access_token"),
            refresh: session.token("refresh_token"),
            accessExpires: session.date("access_expires_at"),
            refreshExpires: session.date("refresh_expires_at")
        )
    }
}

private nonisolated final class RejectRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
