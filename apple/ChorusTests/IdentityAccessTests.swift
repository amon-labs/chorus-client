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
        let app = ApplicationScope()
        func make() -> IdentityAccess { IdentityAccess(defaults: defaults, api: nil, vault: nil) }
        let first = make()
        first.activate(scene, app: app)
        first.activate(UUID(), app: app)
        #expect(first.owner == scene)
        defaults.set(Date(), forKey: EverydayHello.timestampKey)
        first.dismiss(scene, complete: false)
        let resumed = make()
        resumed.activate(scene, app: app)
        #expect(resumed.owner == scene)
        resumed.dismiss(scene, complete: true)
        let returning = make()
        returning.activate(scene, app: app)
        #expect(returning.owner == nil)
        returning.present(scene)
        #expect(returning.owner == scene)
        defaults.removeObject(forKey: "firstHello.completed")
        #expect(make().completed)
    }

    @Test func restorationChecksAuthorityAndPreservesLocalAudio() async throws {
        let directory = TemporaryAccountDirectory()
        defer { directory.remove() }
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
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
        let identity = IdentityAccess(defaults: defaults, api: api, vault: vault)
        identity.activate(scene, app: app)
        await identity.waitUntilIdle()
        #expect(identity.userID == 42)
        #expect(identity.completed && identity.owner == nil)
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
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let app = ApplicationScope()
        let vault = TestVault()
        let api = IdentityAPI(baseURL: vault.origin) { _ in throw URLError(.notConnectedToInternet) }
        let identity = IdentityAccess(defaults: defaults, api: api, vault: vault)
        identity.activate(scene, app: app)
        await identity.waitUntilIdle()
        #expect(identity.needsRestore && identity.notice != nil && vault.value != nil)
        #expect(app.account == nil && identity.owner == scene)
        identity.dismiss(scene, complete: true)
        #expect(identity.completed && vault.value != nil)
    }

    @Test func cancelledProofDoesNotCreateAnAccount() async {
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let app = ApplicationScope()
        let vault = TestVault()
        vault.value = nil
        let api = IdentityAPI(baseURL: vault.origin) { request in
            let url = try #require(request.url)
            #expect(url.path == "/auth/challenges")
            let body = #"{"contract_version":"chorus.auth.v1","message_type":"challenge","purpose":"account_access","method":"apple_oidc","nonce":"n1_aaaaaaaaaaaaaaaaaaaa","challenge":"ch1_aaaaaaaaaaaaaaaaaaaa","expires_at":"2099-01-01T00:00:00Z"}"#
            return (Data(body.utf8), HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!)
        }
        let identity = IdentityAccess(defaults: defaults, api: api, vault: vault)
        identity.activate(scene, app: app)
        await identity.waitUntilIdle()
        identity.signIn(scene, app: app) { nonce in
            #expect(nonce == "n1_aaaaaaaaaaaaaaaaaaaa")
            throw CancellationError()
        }
        await identity.waitUntilIdle()
        #expect(identity.owner == scene && identity.notice == nil)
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
