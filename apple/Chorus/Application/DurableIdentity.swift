import Foundation

nonisolated enum DurableIdentityError: Error, Equatable, Sendable {
    case outOfRange
    case invalidDecimalString
    case invalidChorusCode
    case invalidStableLink
    case invalidThumbprint
    case sourceRootMismatch
}

nonisolated private enum EntityIDBounds {
    static let minimum: Int64 = 1
    static let maximum: Int64 = 9_007_199_254_740_991

    static func validate(_ rawValue: Int64) throws -> Int64 {
        guard (minimum...maximum).contains(rawValue) else {
            throw DurableIdentityError.outOfRange
        }
        return rawValue
    }

    static func parseDecimal(_ text: String) throws -> Int64 {
        guard (1...16).contains(text.utf8.count) else {
            throw DurableIdentityError.invalidDecimalString
        }
        let bytes = Array(text.utf8)
        guard let first = bytes.first, (49...57).contains(first) else {
            throw DurableIdentityError.invalidDecimalString
        }
        for byte in bytes.dropFirst() where !(48...57).contains(byte) {
            throw DurableIdentityError.invalidDecimalString
        }
        guard let parsed = Int64(text) else {
            throw DurableIdentityError.invalidDecimalString
        }
        return try validate(parsed)
    }

    static func decodeLosslessSafeInt(from decoder: Decoder) throws -> Int64 {
        let container = try decoder.singleValueContainer()
        // Reject booleans and non-integer JSON values strictly.
        if (try? container.decode(Bool.self)) != nil {
            throw DecodingError.typeMismatch(
                Int64.self,
                DecodingError.Context(codingPath: decoder.codingPath, debugDescription: "Expected a safe positive JSON integer, not a boolean.")
            )
        }
        let value = try container.decode(Int64.self)
        guard (minimum...maximum).contains(value) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "Entity identifier must be within 1...\(maximum)."
            )
        }
        return value
    }

    static func encodeSafeInt(_ value: Int64, to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(value)
    }
}

/// Immutable platform user identifier.
nonisolated struct ChorusUserID: Hashable, Sendable, Codable, CustomStringConvertible {
    let rawValue: Int64

    init(_ rawValue: Int64) throws {
        self.rawValue = try EntityIDBounds.validate(rawValue)
    }

    init?(decimalString: String) {
        guard let parsed = try? EntityIDBounds.parseDecimal(decimalString) else { return nil }
        self.rawValue = parsed
    }

    var decimalString: String { String(rawValue) }
    var description: String { decimalString }

    init(from decoder: Decoder) throws {
        self.rawValue = try EntityIDBounds.decodeLosslessSafeInt(from: decoder)
    }

    func encode(to encoder: Encoder) throws {
        try EntityIDBounds.encodeSafeInt(rawValue, to: encoder)
    }
}

/// Immutable band identifier.
nonisolated struct BandID: Hashable, Sendable, Codable, CustomStringConvertible {
    let rawValue: Int64

    init(_ rawValue: Int64) throws {
        self.rawValue = try EntityIDBounds.validate(rawValue)
    }

    init?(decimalString: String) {
        guard let parsed = try? EntityIDBounds.parseDecimal(decimalString) else { return nil }
        self.rawValue = parsed
    }

    var decimalString: String { String(rawValue) }
    var description: String { decimalString }

    init(from decoder: Decoder) throws {
        self.rawValue = try EntityIDBounds.decodeLosslessSafeInt(from: decoder)
    }

    func encode(to encoder: Encoder) throws {
        try EntityIDBounds.encodeSafeInt(rawValue, to: encoder)
    }
}

/// Immutable Relay source identifier, independent of mutable Chorus Codes.
nonisolated struct RelaySourceID: Hashable, Sendable, Codable, CustomStringConvertible {
    let rawValue: Int64

    init(_ rawValue: Int64) throws {
        self.rawValue = try EntityIDBounds.validate(rawValue)
    }

    init?(decimalString: String) {
        guard let parsed = try? EntityIDBounds.parseDecimal(decimalString) else { return nil }
        self.rawValue = parsed
    }

    var decimalString: String { String(rawValue) }
    var description: String { decimalString }

    init(from decoder: Decoder) throws {
        self.rawValue = try EntityIDBounds.decodeLosslessSafeInt(from: decoder)
    }

    func encode(to encoder: Encoder) throws {
        try EntityIDBounds.encodeSafeInt(rawValue, to: encoder)
    }
}

/// Mutable public directory address shared across bands and Relay sources.
nonisolated struct ChorusCode: Hashable, Sendable, Codable, CustomStringConvertible {
    let rawValue: String

    init(_ input: String) throws {
        let normalized = input.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        guard Self.isCanonical(normalized) else {
            throw DurableIdentityError.invalidChorusCode
        }
        self.rawValue = normalized
    }

    var description: String { rawValue }

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let raw = try container.decode(String.self)
        guard Self.isCanonical(raw) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "Invalid canonical Chorus Code."
            )
        }
        self.rawValue = raw
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        try container.encode(rawValue)
    }

    private static func isCanonical(_ value: String) -> Bool {
        guard (3...32).contains(value.utf8.count) else { return false }
        var previousWasHyphen = true
        for byte in value.utf8 {
            let isUpperAlnum = (65...90).contains(byte) || (48...57).contains(byte)
            if isUpperAlnum {
                previousWasHyphen = false
            } else if byte == 45 && !previousWasHyphen {
                previousWasHyphen = true
            } else {
                return false
            }
        }
        return !previousWasHyphen
    }
}

/// Stable canonical links use immutable numeric entity identifiers, never Chorus Codes.
nonisolated enum StableChorusLink: Hashable, Sendable, CustomStringConvertible {
    case band(BandID)
    case source(RelaySourceID)

    init(path: String) throws {
        let segments = path.split(separator: "/", omittingEmptySubsequences: false)
        guard segments.count == 3, segments[0].isEmpty else {
            throw DurableIdentityError.invalidStableLink
        }
        let kind = String(segments[1])
        let identifier = String(segments[2])
        switch kind {
        case "bands":
            guard let id = BandID(decimalString: identifier) else {
                throw DurableIdentityError.invalidStableLink
            }
            self = .band(id)
        case "sources":
            guard let id = RelaySourceID(decimalString: identifier) else {
                throw DurableIdentityError.invalidStableLink
            }
            self = .source(id)
        default:
            throw DurableIdentityError.invalidStableLink
        }
    }

    var path: String {
        switch self {
        case .band(let id): "/bands/\(id.decimalString)"
        case .source(let id): "/sources/\(id.decimalString)"
        }
    }

    var description: String { path }
}

/// Decoded `chorus.addressing.v1` resolution returned by the directory lookup endpoint.
nonisolated enum ChorusCodeResolution: Equatable, Sendable, Decodable {
    case band(code: ChorusCode, bandID: BandID, displayName: String, stableLink: StableChorusLink)
    case relaySource(
        code: ChorusCode,
        relaySourceID: RelaySourceID,
        displayName: String,
        stableLink: StableChorusLink,
        sourceState: String,
        sourceRootJWKThumbprint: String
    )

    private enum CodingKeys: String, CodingKey {
        case contractVersion = "contract_version"
        case kind
        case entityType = "entity_type"
        case code
        case bandID = "band_id"
        case relaySourceID = "relay_source_id"
        case displayName = "display_name"
        case stableLink = "stable_link"
        case sourceState = "source_state"
        case sourceRootJWKThumbprint = "source_root_jwk_thumbprint"
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let contractVersion = try container.decode(String.self, forKey: .contractVersion)
        let kind = try container.decode(String.self, forKey: .kind)
        guard contractVersion == "chorus.addressing.v1", kind == "code_resolution" else {
            throw DecodingError.dataCorruptedError(
                forKey: .contractVersion,
                in: container,
                debugDescription: "Expected chorus.addressing.v1 code_resolution payload."
            )
        }
        let entityType = try container.decode(String.self, forKey: .entityType)
        let code = try container.decode(ChorusCode.self, forKey: .code)
        let displayName = try container.decode(String.self, forKey: .displayName)
        let linkString = try container.decode(String.self, forKey: .stableLink)
        let link = try StableChorusLink(path: linkString)

        switch entityType {
        case "band":
            let bandID = try container.decode(BandID.self, forKey: .bandID)
            guard link == .band(bandID) else {
                throw DecodingError.dataCorruptedError(
                    forKey: .stableLink,
                    in: container,
                    debugDescription: "Stable link does not match resolved band identifier."
                )
            }
            self = .band(code: code, bandID: bandID, displayName: displayName, stableLink: link)
        case "relay_source":
            let sourceID = try container.decode(RelaySourceID.self, forKey: .relaySourceID)
            let sourceState = try container.decode(String.self, forKey: .sourceState)
            let thumbprint = try container.decode(String.self, forKey: .sourceRootJWKThumbprint)
            guard link == .source(sourceID), Self.isValidThumbprint(thumbprint) else {
                throw DecodingError.dataCorruptedError(
                    forKey: .stableLink,
                    in: container,
                    debugDescription: "Stable link or root thumbprint is invalid for resolved Relay source."
                )
            }
            self = .relaySource(
                code: code,
                relaySourceID: sourceID,
                displayName: displayName,
                stableLink: link,
                sourceState: sourceState,
                sourceRootJWKThumbprint: thumbprint
            )
        default:
            throw DecodingError.dataCorruptedError(
                forKey: .entityType,
                in: container,
                debugDescription: "Unsupported directory entity type."
            )
        }
    }

    static func isValidThumbprint(_ value: String) -> Bool {
        guard value.utf8.count == 43 else { return false }
        return value.utf8.allSatisfy { byte in
            (65...90).contains(byte) || (97...122).contains(byte) || (48...57).contains(byte) || byte == 45 || byte == 95
        }
    }
}

/// Pins a resolved Relay source identity to its verified root JWK thumbprint across confirmation.
nonisolated struct ConfirmedSourceTarget: Hashable, Sendable {
    let relaySourceID: RelaySourceID
    let sourceRootJWKThumbprint: String

    init(relaySourceID: RelaySourceID, sourceRootJWKThumbprint: String) throws {
        guard ChorusCodeResolution.isValidThumbprint(sourceRootJWKThumbprint) else {
            throw DurableIdentityError.invalidThumbprint
        }
        self.relaySourceID = relaySourceID
        self.sourceRootJWKThumbprint = sourceRootJWKThumbprint
    }

    func verifyMatches(sourceID: RelaySourceID, rootJWKThumbprint: String) throws {
        guard relaySourceID == sourceID, sourceRootJWKThumbprint == rootJWKThumbprint else {
            throw DurableIdentityError.sourceRootMismatch
        }
    }
}
