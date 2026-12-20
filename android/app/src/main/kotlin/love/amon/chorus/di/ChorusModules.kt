package love.amon.chorus.di

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import love.amon.chorus.data.AccountDatabase
import love.amon.chorus.data.AccountDatabaseFactory
import love.amon.chorus.data.BundledAccountDatabaseFactory
import love.amon.chorus.data.DevicePreferences
import love.amon.chorus.media.DeviceMediaCache
import love.amon.chorus.media.PlayableMediaCatalog
import love.amon.chorus.media.PlaybackCoordinator
import love.amon.chorus.media.PlaybackDiagnosticsListener
import love.amon.chorus.network.HttpClientFactory
import love.amon.chorus.runtime.AccountId
import love.amon.chorus.runtime.ApplicationRuntime
import love.amon.chorus.runtime.BuildInfo
import org.koin.core.Koin
import org.koin.core.annotation.KoinApplication
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.koin.core.annotation.Single
import org.koin.core.qualifier.named

/**
 * Marker archetype for Koin Account-scoped bindings.
 *
 * Koin scope lifecycle is explicitly driven by [ApplicationRuntime] and [love.amon.chorus.runtime.AccountSession];
 * DI scope never replaces coroutine cancellation or database closing.
 */
object AccountScopeArchetype

data class AccountScopeBinding(val accountId: AccountId, val sessionInstanceId: Long, val database: AccountDatabase)

@KoinApplication(modules = [ChorusFoundationModule::class])
object ChorusKoinApp

@Module
class ChorusFoundationModule {
    @Single
    fun provideBuildInfo(): BuildInfo = BuildInfo.fromBuildConfig()

    @Single
    fun provideHttpClientFactory(): HttpClientFactory = HttpClientFactory()

    @Single
    fun provideAccountDatabaseFactory(@Provided context: Context): AccountDatabaseFactory =
        BundledAccountDatabaseFactory(storageRoot = File(context.filesDir, "chorus"))

    @Single
    fun provideDevicePreferences(@Provided context: Context): DevicePreferences = DevicePreferences.create(
        file = File(context.filesDir, "datastore/device_preferences.preferences_pb"),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    )

    @Single
    fun provideApplicationRuntime(
        buildInfo: BuildInfo,
        databaseFactory: AccountDatabaseFactory,
        @Provided koin: Koin
    ): ApplicationRuntime = ApplicationRuntime(
        buildInfo = buildInfo,
        databaseFactory = databaseFactory,
        accountDiScopeFactory = { accountId, instanceId, database ->
            val scope = koin.createScope(
                scopeId = "account-$instanceId",
                qualifier = named<AccountScopeArchetype>()
            )
            scope.declare(AccountScopeBinding(accountId, instanceId, database))
            AutoCloseable { scope.close() }
        }
    )

    @Single
    fun providePlayableMediaCatalog(): PlayableMediaCatalog = PlayableMediaCatalog()

    @Single
    fun provideDeviceMediaCache(
        @Provided context: Context,
        httpClientFactory: HttpClientFactory,
        runtime: ApplicationRuntime
    ): DeviceMediaCache = DeviceMediaCache(
        context = context,
        storageRoot = File(context.filesDir, "chorus/media_cache"),
        httpClientFactory = httpClientFactory,
        runtime = runtime
    )

    @Single
    fun providePlaybackDiagnosticsListener(): PlaybackDiagnosticsListener = PlaybackDiagnosticsListener()

    @Single
    fun providePlaybackCoordinator(
        @Provided context: Context,
        runtime: ApplicationRuntime,
        mediaCache: DeviceMediaCache,
        diagnosticsListener: PlaybackDiagnosticsListener,
        mediaCatalog: PlayableMediaCatalog
    ): PlaybackCoordinator = PlaybackCoordinator(
        context = context,
        runtime = runtime,
        mediaCache = mediaCache,
        diagnostics = diagnosticsListener,
        mediaCatalog = mediaCatalog
    )

    @Scope(AccountScopeArchetype::class)
    @Scoped
    fun provideScopedAccountDatabase(@Provided binding: AccountScopeBinding): AccountDatabase = binding.database
}
