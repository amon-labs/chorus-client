package love.amon.chorus.identity

import kotlinx.serialization.json.Json
import love.amon.chorus.media.ExactRenditionIdentity
import love.amon.chorus.media.RenditionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DurableIdentityTest {
    private val json = Json

    @Test
    fun entityIdsEnforceSafeIntegerBoundsAndLosslessJsonCoding() {
        val maxUser = ChorusUserId(EntityIdBounds.MAX)
        assertEquals("9007199254740991", maxUser.decimalString)
        assertEquals(BandId(1001L), BandId.parseDecimal("1001"))
        assertEquals(RelaySourceId(7001L), RelaySourceId.parseDecimal("7001"))

        assertNull(RelaySourceId.parseDecimal("07001"))
        assertNull(RelaySourceId.parseDecimal("7K3M"))
        assertNull(RelaySourceId.parseDecimal("9007199254740992"))

        assertThrows(IllegalArgumentException::class.java) { RelaySourceId(0L) }
        assertThrows(IllegalArgumentException::class.java) { RelaySourceId(9_007_199_254_740_992L) }

        assertEquals(RelaySourceId(7001L), json.decodeFromString(RelaySourceId.serializer(), "7001"))
        assertEquals("7001", json.encodeToString(RelaySourceId.serializer(), RelaySourceId(7001L)))

        for (invalid in listOf("\"7001\"", "true", "7001.5", "0", "9007199254740992")) {
            assertThrows("Expected rejection for $invalid", IllegalArgumentException::class.java) {
                json.decodeFromString(RelaySourceId.serializer(), invalid)
            }
        }
    }

    @Test
    fun chorusCodesNormalizeAndStableLinksRejectCodePaths() {
        assertEquals("SUNSET-QUARTET", ChorusCode.parse("  sunset-quartet ").rawValue)
        assertEquals("A1B2C3", ChorusCode.parse("a1b2c3").rawValue)

        for (invalid in listOf("ab", "bad--code", "-bad", "bad-", "bad code", "has_underscore")) {
            assertThrows("Expected rejection for $invalid", IllegalArgumentException::class.java) {
                ChorusCode.parse(invalid)
            }
        }

        val bandLink = StableChorusLink.parse("/bands/1001")
        val sourceLink = StableChorusLink.parse("/sources/7001")
        assertEquals(StableChorusLink.Band(BandId(1001L)), bandLink)
        assertEquals(StableChorusLink.Source(RelaySourceId(7001L)), sourceLink)
        assertEquals("/bands/1001", bandLink.path)
        assertEquals("/sources/7001", sourceLink.path)

        for (invalid in listOf(
            "/bands/SUNSET-QUARTET",
            "/sources/7K3M",
            "/bands/01001",
            "/users/1",
            "/sources/7001/extra"
        )) {
            assertThrows("Expected rejection for $invalid", IllegalArgumentException::class.java) {
                StableChorusLink.parse(invalid)
            }
        }
    }

    @Test
    fun directoryResolutionDecodesAddressingPayloadsAndPinsSourceRoot() {
        val thumbprint = "EbYZMgDcWbkJ8bg09gQWwXlZVaGmmNcS9GDStqjI3sQ"
        val bandPayload =
            """
            {
              "contract_version": "chorus.addressing.v1",
              "kind": "code_resolution",
              "entity_type": "band",
              "code": "SUNSET-QUARTET",
              "band_id": 1001,
              "display_name": "Sunset Quartet",
              "stable_link": "/bands/1001"
            }
            """.trimIndent()
        val sourcePayload =
            """
            {
              "contract_version": "chorus.addressing.v1",
              "kind": "code_resolution",
              "entity_type": "relay_source",
              "code": "STUDIO-A",
              "relay_source_id": 7001,
              "display_name": "Studio A",
              "stable_link": "/sources/7001",
              "source_state": "active",
              "source_root_jwk_thumbprint": "$thumbprint"
            }
            """.trimIndent()

        val band = ChorusCodeResolution.decode(bandPayload, json) as ChorusCodeResolution.Band
        assertEquals(BandId(1001L), band.bandId)
        assertEquals(ChorusCode.parse("SUNSET-QUARTET"), band.code)
        assertEquals("/bands/1001", band.stableLink.path)

        val source = ChorusCodeResolution.decode(sourcePayload, json) as ChorusCodeResolution.RelaySource
        assertEquals(RelaySourceId(7001L), source.relaySourceId)
        assertEquals("/sources/7001", source.stableLink.path)
        assertEquals(thumbprint, source.sourceRootJwkThumbprint)

        val confirmed = ConfirmedSourceTarget(source.relaySourceId, source.sourceRootJwkThumbprint)
        confirmed.verifyMatches(RelaySourceId(7001L), thumbprint)
        assertThrows(IllegalArgumentException::class.java) {
            confirmed.verifyMatches(RelaySourceId(7001L), "A".repeat(43))
        }
        assertThrows(IllegalArgumentException::class.java) {
            confirmed.verifyMatches(RelaySourceId(7002L), thumbprint)
        }
    }

    @Test
    fun renditionSourceDiscriminantPreventsCollisionsAcrossRelayAndFixtureNamespaces() {
        val relay = ExactRenditionIdentity(
            source = RenditionSource.Relay(RelaySourceId(7001L)),
            assetId = "5917",
            assetVersion = "3",
            renditionProfile = "audio-original",
            renditionVersion = "1"
        )
        val fixture = ExactRenditionIdentity(
            source = RenditionSource.LocalFixture("7001"),
            assetId = "5917",
            assetVersion = "3",
            renditionProfile = "audio-original",
            renditionVersion = "1"
        )
        assertNotEquals(relay.cacheKey, fixture.cacheKey)
        assertEquals("7001:5917:3:audio-original:v1", relay.wireCacheIdentity)
        assertNull(fixture.wireCacheIdentity)
    }
}
