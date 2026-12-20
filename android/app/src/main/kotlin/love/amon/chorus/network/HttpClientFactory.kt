package love.amon.chorus.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import love.amon.chorus.runtime.RuntimeLogger
import love.amon.chorus.runtime.TimberRuntimeLogger
import okhttp3.OkHttpClient

/**
 * Shared transport factory for Ktor Client + OkHttp + kotlinx.serialization.
 *
 * Consumers (Backend API, Relay Source API) create independent HttpClient instances that may
 * reuse the underlying OkHttp connection pool without sharing auth tokens, DPoP proofs,
 * timeouts, or retry policies.
 */
class HttpClientFactory(
    private val baseOkHttpClient: OkHttpClient = defaultOkHttpClient(),
    val json: Json = defaultJson()
) {
    fun create(engineOverride: HttpClientEngine? = null, configure: HttpClientConfig<*>.() -> Unit = {}): HttpClient {
        val commonConfig: HttpClientConfig<*>.() -> Unit = {
            expectSuccess = false
            install(ContentNegotiation) {
                json(json)
            }
            configure()
        }

        return if (engineOverride != null) {
            HttpClient(engineOverride, commonConfig)
        } else {
            HttpClient(OkHttp) {
                engine {
                    preconfigured = baseOkHttpClient.newBuilder().build()
                }
                commonConfig()
            }
        }
    }

    /**
     * Creates an independent [OkHttpClient] for Media3 [androidx.media3.datasource.okhttp.OkHttpDataSource]
     * that reuses [baseOkHttpClient]'s connection pool without sharing Backend/Relay auth,
     * DPoP proofs, or retry policies.
     */
    fun createMediaOkHttpClient(configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient =
        baseOkHttpClient.newBuilder().apply(configure).build()

    companion object {
        fun defaultJson(): Json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

        fun defaultOkHttpClient(logger: RuntimeLogger = TimberRuntimeLogger): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .eventListenerFactory(SanitizedNetworkEventListener.factory(logger = logger))
            .build()
    }
}
