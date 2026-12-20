package love.amon.chorus.runtime

import java.security.MessageDigest

@JvmInline
value class AccountId(val rawValue: String) {
    init {
        require(rawValue.isNotBlank()) { "AccountId must not be blank" }
    }

    /**
     * Deterministic, non-reversible storage key (SHA-256 hex of UTF-8 bytes) so per-account
     * database paths never expose raw account identifiers in file paths or diagnostics.
     */
    fun storageKey(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(rawValue.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }
}
