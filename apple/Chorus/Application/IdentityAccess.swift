import AuthenticationServices
import Foundation
import Observation

/// One authority transition at a time across all scenes. Only the presenting
/// scene may resume an interactive proof. Tickets never survive dismissal.
@MainActor @Observable
final class IdentityAccess {
    private let now: () -> Date
    private let api: IdentityAPI?
    private let vault: (any SessionStorage)?
    private var session: IdentitySession?
    private var ticket: (value: String, expires: Date)?
    @ObservationIgnored private var operation: Task<Void, Never>?
    private var interactive = false
    @ObservationIgnored private var renewal: Task<Void, Never>?
    private var attemptedRestore = false
    private(set) var busy = false
    private(set) var needsRestore = false
    private(set) var notice: String?
    var configured: Bool { api != nil }
    var creating: Bool { ticket != nil }
    var userID: Int64? { session?.userID }

    static func endpoint(_ value: String) -> URL? {
        guard let url = URL(string: value), let host = url.host, !host.isEmpty,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else { return nil }
        if url.scheme == "https" { return url }
        #if DEBUG
        if url.scheme == "http", ["localhost", "127.0.0.1"].contains(host) { return url }
        #endif
        return nil
    }

    convenience init() {
        let value = Bundle.main.object(forInfoDictionaryKey: "ChorusBackendURL") as? String ?? ""
        let endpoint = Self.endpoint(value)
        self.init(api: endpoint.map(IdentityAPI.init(baseURL:)),
                  vault: endpoint.map(SessionVault.init(origin:)))
    }

    init(api: IdentityAPI?, vault: (any SessionStorage)?, now: @escaping () -> Date = { .now }) {
        self.now = now
        self.api = api
        self.vault = vault
    }

    var canAuthorize: Bool {
        guard let session else { return false }
        return session.accessExpires > now() && session.refreshExpires > now()
    }

    func activate(_ app: ApplicationScope) {
        guard !attemptedRestore || (needsRestore && !busy) else { return }
        attemptedRestore = true
        restore(app)
    }

    func cancelProof() {
        ticket = nil
        if !needsRestore { notice = nil }
        if interactive { operation?.cancel() }
    }

    func restore(_ app: ApplicationScope) {
        guard let api, let vault, !busy else { return }
        run {
            do {
                guard let saved = try vault.load() else {
                    self.session = nil
                    try await app.setAccount(nil)
                    self.needsRestore = false
                    return
                }
                self.needsRestore = true
                if let userID = self.userID, userID != saved.userID { throw IdentityFailure.invalidSession }
                let current: IdentitySession
                if saved.accessExpires > self.now().addingTimeInterval(15) {
                    guard try await api.context(saved) == saved.userID else { throw IdentityFailure.invalidSession }
                    current = saved
                } else {
                    guard saved.refreshExpires > self.now() else { throw IdentityFailure.invalidSession }
                    current = try await api.refresh(saved)
                    guard current.userID == saved.userID else { throw IdentityFailure.invalidSession }
                    try vault.save(current)
                }
                try await self.install(current, app: app)
            } catch {
                self.needsRestore = true
                if case IdentityFailure.invalidSession = error {
                    self.renewal?.cancel()
                    self.session = nil
                    try await app.setAccount(nil)
                    try vault.save(nil)
                    self.needsRestore = false
                } else if self.session != nil {
                    self.scheduleRenewal(app, after: 30)
                }
                throw error
            }
        }
    }

    func signIn(app: ApplicationScope, proof: @escaping @MainActor (String) async throws -> String) {
        guard !needsRestore, session == nil, let api else { return }
        run(interactive: true) {
            self.ticket = nil
            let challenge = try await api.challenge()
            try Task.checkCancellation()
            let token = try await proof(challenge.nonce)
            try Task.checkCancellation()
            let result = try await api.exchange(reference: challenge.reference, token: token)
            try Task.checkCancellation()
            switch result {
            case .authenticated(let session):
                try await self.accept(session, app: app)
            case .unbound(let ticket, let expires):
                self.ticket = (ticket, expires)
            }
        }
    }

    func create(app: ApplicationScope) {
        guard let ticket, let api else { return }
        run(interactive: true) {
            self.ticket = nil
            guard ticket.expires > self.now() else { throw IdentityFailure.expiredProof }
            let session = try await api.create(ticket: ticket.value)
            try Task.checkCancellation()
            try await self.accept(session, app: app)
        }
    }

    private func accept(_ session: IdentitySession, app: ApplicationScope) async throws {
        guard let vault else { throw VaultError() }
        interactive = false
        try vault.save(session)
        needsRestore = true
        try await install(session, app: app)
    }

    private func install(_ session: IdentitySession, app: ApplicationScope) async throws {
        guard session.accessExpires > now(), session.refreshExpires > now() else {
            throw IdentityFailure.invalidSession
        }
        guard let apiOrigin = vault?.origin.absoluteString else { throw VaultError() }
        try await app.setAccount(.init(rawValue: "\(apiOrigin)#\(session.userID)"))
        self.session = session
        needsRestore = false
        scheduleRenewal(app, after: max(1, session.accessExpires.timeIntervalSince(now()) - 10))
    }

    private func scheduleRenewal(_ app: ApplicationScope, after delay: TimeInterval) {
        renewal?.cancel()
        renewal = Task { [weak self, weak app] in
            try? await Task.sleep(for: .seconds(delay))
            guard !Task.isCancelled, let app else { return }
            self?.restore(app)
        }
    }

    func signOut(_ app: ApplicationScope) {
        guard let api, let vault else { return }
        run {
            let saved = try vault.load()
            try vault.save(nil)
            self.renewal?.cancel()
            self.session = nil
            self.needsRestore = false
            try await app.setAccount(nil)
            if let saved {
                do { try await api.revoke(saved) }
                catch { self.notice = "Signed out here. The server couldn’t confirm sign-out." }
            }
        }
    }

    func waitUntilIdle() async { await operation?.value }

    private func run(interactive: Bool = false, _ work: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        self.interactive = interactive
        notice = nil
        operation = Task {
            defer { busy = false; self.interactive = false; operation = nil }
            do {
                try Task.checkCancellation()
                try await work()
            }
            catch is CancellationError {}
            catch let error as ASAuthorizationError where error.code == .canceled {}
            catch {
                guard !Task.isCancelled else { return }
                switch error {
                case IdentityFailure.invalidSession, IdentityFailure.expiredProof:
                    notice = "Your sign-in expired. Please sign in again."
                case let error as URLError where [.notConnectedToInternet, .networkConnectionLost].contains(error.code):
                    notice = "You’re offline. Try again when you’re connected."
                case is VaultError:
                    notice = "Couldn’t access your saved sign-in. Unlock your device and try again."
                default:
                    notice = "Couldn’t sign in. Please try again."
                }
            }
        }
    }
}
