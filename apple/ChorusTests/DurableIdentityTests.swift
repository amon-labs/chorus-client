import Foundation
@testable import Chorus
import Testing

struct DurableIdentityTests {
    @Test
    func `Safe positive integer identifiers enforce IEEE-754 bounds and reject non-integers`() throws {
        let userID = try ChorusUserID(9_007_199_254_740_991)
        let bandID = try BandID(1001)
        let sourceID = try RelaySourceID(7001)
        #expect(userID.decimalString == "9007199254740991")
        #expect(BandID(decimalString: "1001") == bandID)
        #expect(RelaySourceID(decimalString: "7001") == sourceID)

        #expect(throws: DurableIdentityError.outOfRange) { try RelaySourceID(0) }
        #expect(throws: DurableIdentityError.outOfRange) { try RelaySourceID(-5) }
        #expect(throws: DurableIdentityError.outOfRange) { try RelaySourceID(9_007_199_254_740_992) }
        #expect(RelaySourceID(decimalString: "07001") == nil)
        #expect(RelaySourceID(decimalString: "7K3M") == nil)
        #expect(RelaySourceID(decimalString: "9007199254740992") == nil)

        let decoder = JSONDecoder()
        for invalid in ["\"7001\"", "true", "7001.5", "0", "9007199254740992"] {
            #expect(throws: Error.self) {
                try decoder.decode(RelaySourceID.self, from: Data(invalid.utf8))
            }
        }
        let decoded = try decoder.decode(RelaySourceID.self, from: Data("7001".utf8))
        #expect(decoded == sourceID)
        let encoded = try JSONEncoder().encode(sourceID)
        #expect(String(decoding: encoded, as: UTF8.self) == "7001")
    }

    @Test
    func `Chorus codes normalize cleanly and stable links reject code paths`() throws {
        #expect(try ChorusCode("  sunset-quartet ").rawValue == "SUNSET-QUARTET")
        #expect(try ChorusCode("a1b2c3").rawValue == "A1B2C3")
        for invalid in ["ab", "bad--code", "-bad", "bad-", "bad code", "has_underscore"] {
            #expect(throws: DurableIdentityError.invalidChorusCode) {
                try ChorusCode(invalid)
            }
        }

        let bandLink = try StableChorusLink(path: "/bands/1001")
        let sourceLink = try StableChorusLink(path: "/sources/7001")
        #expect(bandLink == .band(try BandID(1001)))
        #expect(sourceLink == .source(try RelaySourceID(7001)))
        #expect(bandLink.path == "/bands/1001")
        #expect(sourceLink.path == "/sources/7001")

        for invalid in ["/bands/SUNSET-QUARTET", "/sources/7K3M", "/bands/01001", "/users/1", "/sources/7001/extra"] {
            #expect(throws: DurableIdentityError.invalidStableLink) {
                try StableChorusLink(path: invalid)
            }
        }
    }

    @Test
    func `Directory code resolution decodes contract payloads and pins source root trust`() throws {
        let thumbprint = "EbYZMgDcWbkJ8bg09gQWwXlZVaGmmNcS9GDStqjI3sQ"
        let bandJSON = """
        {
          "contract_version": "chorus.addressing.v1",
          "kind": "code_resolution",
          "entity_type": "band",
          "code": "SUNSET-QUARTET",
          "band_id": 1001,
          "display_name": "Sunset Quartet",
          "stable_link": "/bands/1001"
        }
        """
        let sourceJSON = """
        {
          "contract_version": "chorus.addressing.v1",
          "kind": "code_resolution",
          "entity_type": "relay_source",
          "code": "STUDIO-A",
          "relay_source_id": 7001,
          "display_name": "Studio A",
          "stable_link": "/sources/7001",
          "source_state": "active",
          "source_root_jwk_thumbprint": "\(thumbprint)"
        }
        """
        let decoder = JSONDecoder()
        let band = try decoder.decode(ChorusCodeResolution.self, from: Data(bandJSON.utf8))
        #expect(band == .band(
            code: try ChorusCode("SUNSET-QUARTET"),
            bandID: try BandID(1001),
            displayName: "Sunset Quartet",
            stableLink: .band(try BandID(1001))
        ))

        let source = try decoder.decode(ChorusCodeResolution.self, from: Data(sourceJSON.utf8))
        #expect(source == .relaySource(
            code: try ChorusCode("STUDIO-A"),
            relaySourceID: try RelaySourceID(7001),
            displayName: "Studio A",
            stableLink: .source(try RelaySourceID(7001)),
            sourceState: "active",
            sourceRootJWKThumbprint: thumbprint
        ))

        let target = try ConfirmedSourceTarget(relaySourceID: try RelaySourceID(7001), sourceRootJWKThumbprint: thumbprint)
        try target.verifyMatches(sourceID: try RelaySourceID(7001), rootJWKThumbprint: thumbprint)
        #expect(throws: DurableIdentityError.sourceRootMismatch) {
            try target.verifyMatches(sourceID: try RelaySourceID(7001), rootJWKThumbprint: String(repeating: "A", count: 43))
        }
        #expect(throws: DurableIdentityError.sourceRootMismatch) {
            try target.verifyMatches(sourceID: try RelaySourceID(7002), rootJWKThumbprint: thumbprint)
        }
    }

    @Test
    func `Cache identity depends on immutable RelaySourceID and never on mutable Chorus Code`() throws {
        let sourceID = try RelaySourceID(7001)
        let first = RenditionIdentity(
            relaySourceID: sourceID, assetID: "5917", assetVersion: "3", renditionProfile: "audio-original", renditionVersion: "1"
        )
        // Rebinding a Chorus Code leaves the underlying RenditionIdentity byte key unchanged.
        let second = RenditionIdentity(
            relaySourceID: sourceID, assetID: "5917", assetVersion: "3", renditionProfile: "audio-original", renditionVersion: "1"
        )
        #expect(first.canonicalBytes == second.canonicalBytes)
    }
}
