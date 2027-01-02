import Foundation
import Testing
@testable import Chorus

@Suite(.timeLimit(.minutes(1)))
@MainActor
struct IdentityAPITests {
    @Test
    func `Apple sign-in uses a proof and a separate account creation ticket`() async throws {
        let challenge = try await api(
            request: "challenge_request", path: "/api/auth/challenges",
            fields: ["method": "apple_oidc", "purpose": "account_access"],
            response: #"{"message_type":"challenge","challenge":"ch1_aaaaaaaaaaaaaaaaaaaa","purpose":"account_access","method":"apple_oidc","nonce":"n1_bbbbbbbbbbbbbbbbbbbb","expires_at":"2026-09-12T00:05:00.250Z"}"#
        ).challenge()
        #expect(challenge.reference == "ch1_aaaaaaaaaaaaaaaaaaaa")
        #expect(challenge.nonce == "n1_bbbbbbbbbbbbbbbbbbbb")

        let proof = "synthetic.identity.token"
        let exchangeFields: [String: Any] = [
            "challenge": challenge.reference,
            "proof": ["method": "apple_oidc", "identity_token": proof],
        ]
        let exchange = try await api(
            request: "proof_exchange", path: "/api/auth/exchanges", fields: exchangeFields,
            response: #"{"message_type":"exchange_result","status":"verified_but_unbound","purpose":"account_access","verified_method_ticket":"vt1_cccccccccccccccccccc","expires_at":"2026-09-12T00:05:00.250Z"}"#
        ).exchange(reference: challenge.reference, token: proof)
        guard case .unbound(let ticket, let expires) = exchange else {
            Issue.record("Expected a verified ticket")
            return
        }
        #expect(ticket == "vt1_cccccccccccccccccccc")
        #expect(expires.timeIntervalSince1970 == 1_789_171_500.250)

        let created = try await api(
            request: "create_user", path: "/api/auth/users", fields: ["verified_method_ticket": ticket],
            response: #"{"message_type":"user_created","session":\#(Self.sessionBody)}"#, status: 201
        ).create(ticket: ticket)
        #expect(created.userID == 10001)

        let existing = try await api(
            request: "proof_exchange", path: "/api/auth/exchanges", fields: exchangeFields,
            response: #"{"message_type":"exchange_result","status":"authenticated","session":\#(Self.sessionBody)}"#
        ).exchange(reference: challenge.reference, token: proof)
        guard case .authenticated(let session) = existing else {
            Issue.record("Expected an authenticated session")
            return
        }
        #expect(session.userID == created.userID)
        #expect(session.access == Self.session.access)
    }

    @Test
    func `Session context, rotation and revoke use the correct bearers`() async throws {
        let session = Self.session
        let userID = try await api(
            request: "session_context_request", path: "/api/auth/sessions/context", bearer: session.access,
            response: #"{"message_type":"session_context","user":{"chorus_user_id":10001}}"#
        ).context(session)
        #expect(userID == session.userID)

        let nextToken = "cr1_eeeeeeeeeeeeeeeeeeee"
        let rotatedBody = Self.sessionBody.replacingOccurrences(of: session.refresh, with: nextToken)
        let refreshed = try await api(
            request: "refresh_session", path: "/api/auth/sessions/refresh",
            fields: ["refresh_token": session.refresh],
            response: #"{"message_type":"session_refreshed","session":\#(rotatedBody)}"#
        ).refresh(session)
        #expect(refreshed.refresh == nextToken)
        #expect(refreshed.userID == session.userID)

        try await api(
            request: "revoke_session", path: "/api/auth/sessions", method: "DELETE", bearer: session.access,
            response: #"{"message_type":"session_revoked"}"#
        ).revoke(session)
    }

    @Test(arguments: [
        #"{"message_type":"session_context","user":{"chorus_user_id":0}}"#,
        #"{"message_type":"session_context","user":{"chorus_user_id":9007199254740992}}"#,
        #"{"message_type":"session_context","user":{"chorus_user_id":true}}"#,
        #"{"message_type":"session_context","user":{"chorus_user_id":10001.5}}"#,
        #"{"message_type":"session_context","user":{"chorus_user_id":"10001"}}"#,
        #"{"message_type":"session_revoked","user":{"chorus_user_id":10001}}"#,
    ])
    func `Context rejects invalid identities and message types`(body: String) async {
        let api = api(
            request: "session_context_request", path: "/api/auth/sessions/context",
            bearer: Self.session.access, response: body
        )
        await #expect(throws: IdentityFailure.invalidResponse) { try await api.context(Self.session) }
    }

    @Test
    func `An unbound exchange cannot smuggle a session`() async {
        let api = api(
            request: "proof_exchange", path: "/api/auth/exchanges",
            fields: [
                "challenge": "ch1_aaaaaaaaaaaaaaaaaaaa",
                "proof": ["method": "apple_oidc", "identity_token": "synthetic.identity.token"],
            ],
            response: #"{"message_type":"exchange_result","status":"verified_but_unbound","purpose":"account_access","verified_method_ticket":"vt1_cccccccccccccccccccc","expires_at":"2026-09-12T00:05:00Z","session":\#(Self.sessionBody)}"#
        )
        await #expect(throws: IdentityFailure.invalidResponse) {
            try await api.exchange(reference: "ch1_aaaaaaaaaaaaaaaaaaaa", token: "synthetic.identity.token")
        }
    }

    @Test
    func `Only the auth contract can invalidate a stored session`() async {
        let session = Self.session
        let invalid = api(
            request: "session_context_request", path: "/api/auth/sessions/context", bearer: session.access,
            response: #"{"message_type":"error","error_code":"session_invalid"}"#, status: 401
        )
        await #expect(throws: IdentityFailure.invalidSession) { try await invalid.context(session) }

        let reused = api(
            request: "refresh_session", path: "/api/auth/sessions/refresh", fields: ["refresh_token": session.refresh],
            response: #"{"message_type":"error","error_code":"refresh_reused"}"#, status: 401
        )
        await #expect(throws: IdentityFailure.invalidSession) { try await reused.refresh(session) }

        let unknownVersion = api(
            request: "session_context_request", path: "/api/auth/sessions/context", bearer: session.access,
            response: #"{"message_type":"error","error_code":"session_invalid"}"#, status: 401,
            version: "chorus.auth.v2"
        )
        await #expect(throws: IdentityFailure.invalidResponse) { try await unknownVersion.context(session) }

        let unavailable = api(
            request: "session_context_request", path: "/api/auth/sessions/context", bearer: session.access,
            response: #"{"message_type":"error","error_code":"session_invalid"}"#, status: 503
        )
        await #expect(throws: IdentityFailure.unavailable) { try await unavailable.context(session) }
    }

    @Test
    func `An expired proof ticket requires a new proof`() async {
        let ticket = "vt1_cccccccccccccccccccc"
        let api = api(
            request: "create_user", path: "/api/auth/users", fields: ["verified_method_ticket": ticket],
            response: #"{"message_type":"error","error_code":"ticket_expired_or_consumed"}"#, status: 409
        )
        await #expect(throws: IdentityFailure.expiredProof) { try await api.create(ticket: ticket) }
    }

    @Test
    func `Transport errors reach the caller`() async throws {
        let baseURL = try #require(URL(string: "https://identity.example"))
        let api = IdentityAPI(baseURL: baseURL) { _ in
            throw URLError(.notConnectedToInternet)
        }
        let error = await #expect(throws: URLError.self) { try await api.challenge() }
        #expect(error?.code == .notConnectedToInternet)
    }

    @Test(.enabled(if: ProcessInfo.processInfo.environment["CHORUS_IDENTITY_TEST_URL"] != nil))
    func `The configured backend issues an Apple account challenge`() async throws {
        let address = try #require(ProcessInfo.processInfo.environment["CHORUS_IDENTITY_TEST_URL"])
        let baseURL = try #require(URL(string: address))
        let challenge = try await IdentityAPI(baseURL: baseURL).challenge()
        #expect(!challenge.reference.isEmpty)
        #expect(!challenge.nonce.isEmpty)
    }

    private static let sessionBody = #"{"access_token":"ca1_dddddddddddddddddddd","access_expires_at":"2026-09-12T00:15:00Z","refresh_token":"cr1_gggggggggggggggggggg","refresh_expires_at":"2026-10-12T00:00:00.250Z","user":{"chorus_user_id":10001},"session_id":70001}"#

    private static let session = IdentitySession(
        userID: 10001,
        access: "ca1_dddddddddddddddddddd",
        refresh: "cr1_gggggggggggggggggggg",
        accessExpires: .distantFuture,
        refreshExpires: .distantFuture
    )

    private func api(
        request message: String,
        path: String,
        method: String = "POST",
        bearer: String? = nil,
        fields: [String: Any] = [:],
        response: String,
        status: Int = 200,
        version: String = "chorus.auth.v1"
    ) -> IdentityAPI {
        let baseURL = URL(string: "https://identity.example/api")!
        let expectedPayload = try! JSONSerialization.data(
            withJSONObject: fields.merging(["contract_version": "chorus.auth.v1", "message_type": message]) { field, _ in field }
        )
        let responseData = Data(("{\"contract_version\":\"\(version)\"," + String(response.dropFirst())).utf8)
        return IdentityAPI(baseURL: baseURL) { request in
            let url = try #require(request.url)
            #expect(url.scheme == "https")
            #expect(url.host == "identity.example")
            #expect(url.path == path)
            #expect(request.httpMethod == method)
            #expect(request.cachePolicy == .reloadIgnoringLocalCacheData)
            #expect(request.value(forHTTPHeaderField: "Content-Type") == "application/json")
            #expect(request.value(forHTTPHeaderField: "Cache-Control") == "no-store")
            #expect(request.value(forHTTPHeaderField: "Authorization") == bearer.map { "Bearer \($0)" })
            let body = try JSONSerialization.jsonObject(with: #require(request.httpBody)) as? NSDictionary
            let expectedFields = try JSONSerialization.jsonObject(with: expectedPayload) as? NSDictionary
            #expect(body == expectedFields)
            let httpResponse = try #require(HTTPURLResponse(
                url: url, statusCode: status, httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json; charset=utf-8"]
            ))
            return (responseData, httpResponse)
        }
    }
}
