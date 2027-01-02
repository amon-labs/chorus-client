package love.amon.chorus.identity

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object EntityIdBounds {
    const val MIN: Long = 1L
    const val MAX: Long = 9_007_199_254_740_991L

    private val DECIMAL_REGEX = Regex("^[1-9][0-9]{0,15}$")

    fun requireInRange(value: Long): Long {
        require(value in MIN..MAX) { "Entity identifier must be within $MIN..$MAX" }
        return value
    }

    fun parseDecimal(value: String): Long? {
        if (!DECIMAL_REGEX.matches(value)) return null
        val parsed = value.toLongOrNull() ?: return null
        return parsed.takeIf { it in MIN..MAX }
    }

    fun decodeLosslessSafeLong(decoder: Decoder): Long {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement()
            val primitive = element as? JsonPrimitive
                ?: throw IllegalArgumentException("Expected a JSON integer entity identifier")
            require(!primitive.isString) { "Entity identifier must be a JSON integer, not a string" }
            val raw = primitive.content
            require(raw != "true" && raw != "false") { "Entity identifier must be a JSON integer, not a boolean" }
            require(DECIMAL_REGEX.matches(raw)) { "Entity identifier must be a canonical positive integer" }
            val parsed = raw.toLongOrNull()
                ?: throw IllegalArgumentException("Entity identifier is out of safe integer range")
            return requireInRange(parsed)
        }
        return requireInRange(decoder.decodeLong())
    }
}

private object ChorusUserIdSerializer : KSerializer<ChorusUserId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("ChorusUserId", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: ChorusUserId) = encoder.encodeLong(value.value)
    override fun deserialize(decoder: Decoder): ChorusUserId =
        ChorusUserId(EntityIdBounds.decodeLosslessSafeLong(decoder))
}

private object BandIdSerializer : KSerializer<BandId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("BandId", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: BandId) = encoder.encodeLong(value.value)
    override fun deserialize(decoder: Decoder): BandId = BandId(EntityIdBounds.decodeLosslessSafeLong(decoder))
}

private object RelaySourceIdSerializer : KSerializer<RelaySourceId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("RelaySourceId", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: RelaySourceId) = encoder.encodeLong(value.value)
    override fun deserialize(decoder: Decoder): RelaySourceId =
        RelaySourceId(EntityIdBounds.decodeLosslessSafeLong(decoder))
}

/**
 * Immutable platform user identifier.
 */
@Serializable(with = ChorusUserIdSerializer::class)
data class ChorusUserId(val value: Long) {
    init {
        EntityIdBounds.requireInRange(value)
    }

    val decimalString: String get() = value.toString()

    companion object {
        fun parseDecimal(raw: String): ChorusUserId? = EntityIdBounds.parseDecimal(raw)?.let(::ChorusUserId)
    }
}

/**
 * Immutable band identifier.
 */
@Serializable(with = BandIdSerializer::class)
data class BandId(val value: Long) {
    init {
        EntityIdBounds.requireInRange(value)
    }

    val decimalString: String get() = value.toString()

    companion object {
        fun parseDecimal(raw: String): BandId? = EntityIdBounds.parseDecimal(raw)?.let(::BandId)
    }
}

/**
 * Immutable Relay source identifier, independent of mutable Chorus Codes.
 */
@Serializable(with = RelaySourceIdSerializer::class)
data class RelaySourceId(val value: Long) {
    init {
        EntityIdBounds.requireInRange(value)
    }

    val decimalString: String get() = value.toString()

    companion object {
        fun parseDecimal(raw: String): RelaySourceId? = EntityIdBounds.parseDecimal(raw)?.let(::RelaySourceId)
    }
}

/**
 * Mutable public directory address shared across bands and Relay sources.
 */
data class ChorusCode private constructor(val rawValue: String) {
    override fun toString(): String = rawValue

    companion object {
        private val CANONICAL_REGEX = Regex("^[A-Z0-9]+(-[A-Z0-9]+)*$")

        fun parse(input: String): ChorusCode {
            val normalized = input.trim().uppercase()
            require(normalized.length in 3..32 && CANONICAL_REGEX.matches(normalized)) {
                "Invalid canonical Chorus Code"
            }
            return ChorusCode(normalized)
        }

        fun fromCanonical(raw: String): ChorusCode {
            require(raw.length in 3..32 && CANONICAL_REGEX.matches(raw)) {
                "Expected canonical uppercase Chorus Code"
            }
            return ChorusCode(raw)
        }
    }
}

/**
 * Stable canonical links always embed immutable numeric entity identifiers, never Chorus Codes.
 */
sealed interface StableChorusLink {
    val path: String

    data class Band(val id: BandId) : StableChorusLink {
        override val path: String get() = "/bands/${id.decimalString}"
    }

    data class Source(val id: RelaySourceId) : StableChorusLink {
        override val path: String get() = "/sources/${id.decimalString}"
    }

    companion object {
        fun parse(path: String): StableChorusLink {
            val segments = path.split('/')
            require(segments.size == 3 && segments[0].isEmpty()) { "Invalid stable link path" }
            return when (segments[1]) {
                "bands" -> Band(
                    BandId.parseDecimal(segments[2]) ?: throw IllegalArgumentException("Invalid band link id")
                )

                "sources" -> Source(
                    RelaySourceId.parseDecimal(segments[2]) ?: throw IllegalArgumentException("Invalid source link id")
                )

                else -> throw IllegalArgumentException("Unsupported stable link path")
            }
        }
    }
}

/**
 * Decoded `chorus.addressing.v1` directory resolution payload.
 */
sealed interface ChorusCodeResolution {
    val code: ChorusCode
    val displayName: String
    val stableLink: StableChorusLink

    data class Band(
        override val code: ChorusCode,
        val bandId: BandId,
        override val displayName: String,
        override val stableLink: StableChorusLink.Band
    ) : ChorusCodeResolution

    data class RelaySource(
        override val code: ChorusCode,
        val relaySourceId: RelaySourceId,
        override val displayName: String,
        override val stableLink: StableChorusLink.Source,
        val sourceState: String,
        val sourceRootJwkThumbprint: String
    ) : ChorusCodeResolution

    companion object {
        private val THUMBPRINT_REGEX = Regex("^[A-Za-z0-9_-]{43}$")

        fun isValidThumbprint(value: String): Boolean = THUMBPRINT_REGEX.matches(value)

        fun decode(jsonText: String, json: Json = Json): ChorusCodeResolution {
            val obj = json.parseToJsonElement(jsonText).jsonObject
            return fromJsonObject(obj)
        }

        private fun requireString(obj: JsonObject, key: String): String {
            val primitive = obj[key]?.jsonPrimitive ?: throw IllegalArgumentException("Missing field '$key'")
            require(primitive.isString) { "Field '$key' must be a string" }
            return primitive.contentOrNull ?: throw IllegalArgumentException("Missing string field '$key'")
        }

        private fun requireSafeLong(obj: JsonObject, key: String): Long {
            val primitive = obj[key]?.jsonPrimitive ?: throw IllegalArgumentException("Missing field '$key'")
            require(!primitive.isString) { "Field '$key' must be a JSON integer, not a string" }
            val raw = primitive.content
            require(raw != "true" && raw != "false") { "Field '$key' must be a JSON integer, not a boolean" }
            return EntityIdBounds.parseDecimal(raw)
                ?: throw IllegalArgumentException("Field '$key' is out of safe integer range")
        }

        fun fromJsonObject(obj: JsonObject): ChorusCodeResolution {
            require(requireString(obj, "contract_version") == "chorus.addressing.v1") {
                "Unexpected addressing contract version"
            }
            require(requireString(obj, "kind") == "code_resolution") {
                "Unexpected addressing payload kind"
            }
            val entityType = requireString(obj, "entity_type")
            val code = ChorusCode.fromCanonical(requireString(obj, "code"))
            val displayName = requireString(obj, "display_name")
            val parsedLink = StableChorusLink.parse(requireString(obj, "stable_link"))

            return when (entityType) {
                "band" -> {
                    val bandId = BandId(requireSafeLong(obj, "band_id"))
                    require(parsedLink is StableChorusLink.Band && parsedLink.id == bandId) {
                        "Band stable link does not match band_id"
                    }
                    Band(code = code, bandId = bandId, displayName = displayName, stableLink = parsedLink)
                }

                "relay_source" -> {
                    val sourceId = RelaySourceId(requireSafeLong(obj, "relay_source_id"))
                    require(parsedLink is StableChorusLink.Source && parsedLink.id == sourceId) {
                        "Source stable link does not match relay_source_id"
                    }
                    val sourceState = requireString(obj, "source_state")
                    val thumbprint = requireString(obj, "source_root_jwk_thumbprint")
                    require(isValidThumbprint(thumbprint)) { "Invalid source_root_jwk_thumbprint" }
                    RelaySource(
                        code = code,
                        relaySourceId = sourceId,
                        displayName = displayName,
                        stableLink = parsedLink,
                        sourceState = sourceState,
                        sourceRootJwkThumbprint = thumbprint
                    )
                }

                else -> throw IllegalArgumentException("Unsupported entity_type '$entityType'")
            }
        }
    }
}

/**
 * Pins a resolved Relay source identity to its verified root JWK thumbprint across confirmation.
 */
data class ConfirmedSourceTarget(val relaySourceId: RelaySourceId, val sourceRootJwkThumbprint: String) {
    init {
        require(ChorusCodeResolution.isValidThumbprint(sourceRootJwkThumbprint)) {
            "Invalid sourceRootJwkThumbprint"
        }
    }

    fun verifyMatches(sourceId: RelaySourceId, rootJwkThumbprint: String) {
        require(relaySourceId == sourceId && sourceRootJwkThumbprint == rootJwkThumbprint) {
            "Resolved source root does not match confirmed target"
        }
    }
}
