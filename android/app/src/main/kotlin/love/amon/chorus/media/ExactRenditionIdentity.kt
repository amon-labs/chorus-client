package love.amon.chorus.media

import java.security.MessageDigest
import love.amon.chorus.runtime.AccountSession

/**
 * Durable exact Rendition identity per Chorus client architecture (§5 / §9).
 *
 * Uniquely identifies an immutable Rendition byte stream across the device:
 * `relay_source_id + asset_id + asset_version + rendition_profile + rendition_version`.
 *
 * URLs, signed media locators, auth headers, expiry timestamps, and HEAD capabilities
 * MUST NOT enter this identity.
 */
data class ExactRenditionIdentity(
    val relaySourceId: String,
    val assetId: String,
    val assetVersion: String,
    val renditionProfile: String,
    val renditionVersion: String
) {
    init {
        require(relaySourceId.isNotBlank()) { "relaySourceId must not be blank" }
        require(assetId.isNotBlank()) { "assetId must not be blank" }
        require(assetVersion.isNotBlank()) { "assetVersion must not be blank" }
        require(renditionProfile.isNotBlank()) { "renditionProfile must not be blank" }
        require(renditionVersion.isNotBlank()) { "renditionVersion must not be blank" }
    }

    /**
     * Length-prefixed canonical descriptor free of URL, auth, or expiry fields.
     */
    val canonicalDescriptor: String = listOf(
        relaySourceId,
        assetId,
        assetVersion,
        renditionProfile,
        renditionVersion
    ).joinToString(separator = "|") { field -> "${field.length}:$field" }

    /**
     * Deterministic, filesystem- and SQLite-safe Media3 `customCacheKey` / download ID.
     * Shared across all accounts on the same device so identical Rendition bytes are never duplicated.
     */
    val cacheKey: String = "rendition_v1_${sha256Hex(canonicalDescriptor)}"

    private companion object {
        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (byte in digest) {
                    append(((byte.toInt() ushr 4) and 0x0F).toString(16))
                    append((byte.toInt() and 0x0F).toString(16))
                }
            }
        }
    }
}

/**
 * Explicit separation between evictable temporary playback cache and explicit offline retention.
 */
enum class MediaRetentionMode {
    TEMPORARY_CACHE,
    EXPLICIT_OFFLINE
}

/**
 * Authorization gate evaluated independently from device-level cached bytes.
 *
 * Presence of bytes in [DeviceMediaCache] NEVER implies that the current account is entitled
 * to read, play, or retain them offline.
 */
fun interface MediaResourceAuthorization {
    fun isAuthorized(accountSession: AccountSession?, identity: ExactRenditionIdentity): Boolean
}

/**
 * Default authorization policy for local fixtures and local verification.
 *
 * Deny-by-default: only authorizes renditions explicitly listed in [allowedCacheKeys] (defaulting
 * to bundled [LocalAudioFixtures]) when an active [AccountSession] is present and the rendition
 * is not revoked for that account. Unknown or remote renditions are rejected until remote Relay
 * account-scoped entitlement checks plug into [MediaResourceAuthorization].
 */
class LocalFixtureAuthorizationPolicy(
    private val allowedCacheKeys: Set<String> = LocalAudioFixtures.all.map { it.identity.cacheKey }.toSet(),
    private val revokedKeysByAccount: () -> Map<String, Set<String>> = { emptyMap() }
) : MediaResourceAuthorization {
    override fun isAuthorized(accountSession: AccountSession?, identity: ExactRenditionIdentity): Boolean {
        if (accountSession == null || !accountSession.isActive.value) {
            return false
        }
        if (identity.cacheKey !in allowedCacheKeys) {
            return false
        }
        val revokedForAccount = revokedKeysByAccount()[accountSession.accountId.rawValue].orEmpty()
        return identity.cacheKey !in revokedForAccount
    }
}
