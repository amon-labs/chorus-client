import Foundation
import Testing
@testable import Chorus

@MainActor
struct IdentityAccessTests {
    private let suite = UUID().uuidString
    private let scene = UUID()

    @Test func interruptionAndExplicitSkipHaveDifferentLifetimes() {
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        func make() -> FirstHelloProgress { FirstHelloProgress(defaults: defaults) }
        let first = make()
        first.activate(scene, signedIn: false)
        first.activate(UUID(), signedIn: false)
        #expect(first.owner == scene)
        defaults.set(Date(), forKey: EverydayHello.timestampKey)
        first.dismiss(scene, complete: false)
        let resumed = make()
        resumed.activate(scene, signedIn: true)
        #expect(resumed.owner == nil && !resumed.completed)
        resumed.activate(scene, signedIn: false)
        #expect(resumed.owner == scene)
        resumed.dismiss(scene, complete: true)
        let returning = make()
        returning.activate(scene, signedIn: false)
        #expect(returning.owner == nil)
        returning.present(scene)
        #expect(returning.owner == scene)
        defaults.removeObject(forKey: "firstHello.completed")
        #expect(make().completed)
    }

    @Test func restorationChecksAuthorityAndPreservesLocalAudio() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let app = ApplicationScope(databases: AccountDatabase(directory: directory.url))
        let audio = try #require(Bundle.main.url(forResource: "Gather", withExtension: "wav"))
        try app.playback.load(audio)
        defer { app.playback.stop() }
        let epoch = app.playback.epoch
        let vault = TestVault()
        let api = IdentityAPI(baseURL: vault.origin) { request in
            let url = try #require(request.url)
            let body = url.path.hasSuffix("context")
                ? #"{"contract_version":"chorus.auth.v1","message_type":"session_context","user":{"chorus_user_id":42}}"#
                : #"{"contract_version":"chorus.auth.v1","message_type":"session_revoked"}"#
            return (Data(body.utf8), HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!)
        }
        let identity = IdentityAccess(api: api, vault: vault)
        identity.activate(app)
        #expect(!identity.needsRestore)
        await identity.waitUntilIdle()
        #expect(identity.userID == 42)
        #expect(identity.canAuthorize)
        let account = try #require(app.account)
        identity.signOut(app)
        await identity.waitUntilIdle()
        #expect(vault.value == nil && app.account == nil && account.activity == .ended)
        #expect(app.playback.epoch == epoch)
        try app.playback.load(audio, accountOwned: true)
        app.playback.endAccountPlayback()
        #expect(app.playback.state == .empty)
    }

    @Test func offlineRestoreRetainsCredentialsWithoutOpeningAnAccount() async {
        let app = ApplicationScope()
        let vault = TestVault()
        let api = IdentityAPI(baseURL: vault.origin) { _ in throw URLError(.notConnectedToInternet) }
        let identity = IdentityAccess(api: api, vault: vault)
        identity.activate(app)
        #expect(!identity.needsRestore)
        await identity.waitUntilIdle()
        #expect(identity.needsRestore && identity.notice != nil && vault.value != nil)
        #expect(app.account == nil && !identity.canAuthorize)
        identity.cancelProof()
        #expect(vault.value != nil)
    }

    @Test func cancelledProofDoesNotCreateAnAccount() async {
        let app = ApplicationScope()
        let vault = TestVault()
        vault.value = nil
        let api = IdentityAPI(baseURL: vault.origin) { request in
            let url = try #require(request.url)
            #expect(url.path == "/auth/challenges")
            let body = #"{"contract_version":"chorus.auth.v1","message_type":"challenge","purpose":"account_access","method":"apple_oidc","nonce":"n1_aaaaaaaaaaaaaaaaaaaa","challenge":"ch1_aaaaaaaaaaaaaaaaaaaa","expires_at":"2099-01-01T00:00:00Z"}"#
            return (Data(body.utf8), HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!)
        }
        let identity = IdentityAccess(api: api, vault: vault)
        identity.activate(app)
        #expect(!identity.needsRestore)
        await identity.waitUntilIdle()
        identity.signIn(app: app) { nonce in
            #expect(nonce == "n1_aaaaaaaaaaaaaaaaaaaa")
            throw CancellationError()
        }
        await identity.waitUntilIdle()
        #expect(identity.notice == nil)
        #expect(!identity.creating && app.account == nil && vault.value == nil)
    }
}

@MainActor private final class TestVault: SessionStorage {
    let origin = URL(string: "https://identity.example")!
    var value: IdentitySession? = .init(userID: 42, access: String(repeating: "a", count: 32),
                                        refresh: String(repeating: "b", count: 32),
                                        accessExpires: .now.addingTimeInterval(600),
                                        refreshExpires: .now.addingTimeInterval(3600))
    func load() -> IdentitySession? { value }
    func save(_ session: IdentitySession?) { value = session }
}

private actor RenewalResponses {
    var count = 0

    func respond(_ request: URLRequest) throws -> (Data, URLResponse) {
        count += 1
        let body: String
        switch count {
        case 1:
            body = #"{"contract_version":"chorus.auth.v1","message_type":"session_context","user":{"chorus_user_id":42}}"#
        case 2: throw URLError(.notConnectedToInternet)
        case 3: throw CancellationError()
        case 4:
            #expect(request.url?.path == "/auth/sessions/refresh")
            body = #"{"contract_version":"chorus.auth.v1","message_type":"session_refreshed","session":{"user":{"chorus_user_id":42},"session_id":2,"access_token":"ca1_aaaaaaaaaaaaaaaaaaaa","refresh_token":"cr1_bbbbbbbbbbbbbbbbbbbb","access_expires_at":"2098-01-01T00:00:00Z","refresh_expires_at":"2099-01-01T00:00:00Z"}}"#
        default:
            body = #"{"contract_version":"chorus.auth.v1","message_type":"error","error_code":"session_invalid"}"#
        }
        return (Data(body.utf8), HTTPURLResponse(url: request.url!, statusCode: count > 4 ? 401 : 200,
            httpVersion: nil, headerFields: ["Content-Type": "application/json"])!)
    }
}

extension IdentityAccessTests {
    @Test func renewalPreservesLocalScopeUntilExplicitRejection() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let app = ApplicationScope(databases: AccountDatabase(directory: directory.url))
        let vault = TestVault()
        let responses = RenewalResponses()
        let api = IdentityAPI(baseURL: vault.origin) { try await responses.respond($0) }
        let expiry = try #require(vault.value?.accessExpires)
        var instant = expiry.addingTimeInterval(-60)
        let identity = IdentityAccess(api: api, vault: vault, now: { instant })
        func restore() async {
            identity.restore(app)
            await identity.waitUntilIdle()
        }
        await restore()
        let original = try #require(app.account)
        let audio = try #require(Bundle.main.url(forResource: "Gather", withExtension: "wav"))
        try app.playback.load(audio)
        defer { app.playback.stop() }
        let epoch = app.playback.epoch
        instant = expiry.addingTimeInterval(-10)
        await restore()
        #expect(identity.canAuthorize && identity.needsRestore && identity.notice != nil)
        #expect(app.account === original && identity.userID == 42)
        instant = expiry
        #expect(!identity.canAuthorize)
        await restore()
        #expect(identity.notice == nil && !identity.canAuthorize && app.account === original)
        await restore()
        #expect(identity.canAuthorize && !identity.needsRestore && app.account === original)
        #expect(vault.value?.refresh == "cr1_bbbbbbbbbbbbbbbbbbbb")
        await restore()
        #expect(!identity.canAuthorize && app.account == nil && original.activity == .ended)
        #expect(identity.userID == nil && vault.value == nil && app.playback.epoch == epoch)
    }
}
