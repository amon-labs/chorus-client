package love.amon.chorus.network

import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Test

class HttpClientFactoryTest {
    @Serializable
    private data class HealthPayload(val status: String, val protocol: String)

    @Test
    fun ktorClientDeserializesJsonPayloadAndIgnoresUnknownKeys() = runBlocking {
        val mockEngine = MockEngine {
            respond(
                content = """{"status":"ok","protocol":"chorus.test.v1","extra_field":true}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = HttpClientFactory().create(engineOverride = mockEngine)
        try {
            val payload: HealthPayload = client.get("https://example.invalid/health").body()
            assertEquals(HealthPayload(status = "ok", protocol = "chorus.test.v1"), payload)
        } finally {
            client.close()
        }
    }

    @Test
    fun defaultFactoryBuildsOkHttpBackedClient() {
        val client = HttpClientFactory().create()
        client.close()
    }
}
