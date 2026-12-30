import Foundation
import Security

protocol SessionStorage {
    var origin: URL { get }
    func load() throws -> IdentitySession?
    func save(_ session: IdentitySession?) throws
}

/// Each deployment has its own device-only credential. Never copy a bearer between origins.
struct SessionVault: SessionStorage {
    let origin: URL

    private var query: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "love.amon.Chorus.session.v1",
            kSecAttrAccount as String: origin.absoluteString,
            kSecUseDataProtectionKeychain as String: true
        ]
    }

    func load() throws -> IdentitySession? {
        var request = query
        request[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(request as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data else { throw VaultError() }
        return try JSONDecoder().decode(IdentitySession.self, from: data)
    }

    func save(_ session: IdentitySession?) throws {
        guard let session else {
            let status = SecItemDelete(query as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else { throw VaultError() }
            return
        }
        let change = [kSecValueData as String: try JSONEncoder().encode(session)]
        let status = SecItemUpdate(query as CFDictionary, change as CFDictionary)
        if status == errSecItemNotFound {
            var item = query
            item[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            item[kSecValueData as String] = change[kSecValueData as String]
            guard SecItemAdd(item as CFDictionary, nil) == errSecSuccess else { throw VaultError() }
        } else if status != errSecSuccess {
            throw VaultError()
        }
    }
}

struct VaultError: Error {}
